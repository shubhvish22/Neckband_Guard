package com.example.service

import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.data.AlarmToneMode
import com.example.data.AppSettings
import com.example.guard.AlarmTriggerReason
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class AlarmPlayer(context: Context) {

  private val appContext = context.applicationContext
  private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private var mediaPlayer: MediaPlayer? = null
  private var textToSpeech: TextToSpeech? = null
  @Volatile private var isTtsReady: Boolean = false
  @Volatile private var isTtsActiveInternal: Boolean = false
  @Volatile private var lastTtsEndedMillis: Long = 0L

  private var alarmLoopJob: Job? = null
  private var previewJob: Job? = null
  private var audioFocusRequest: AudioFocusRequest? = null

  private var savedAlarmVolume: Int? = null
  @Volatile private var isPlaying: Boolean = false

  private val alarmAttributes: AudioAttributes =
    AudioAttributes.Builder()
      .setUsage(AudioAttributes.USAGE_ALARM)
      .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
      .build()

  private val speechAlarmAttributes: AudioAttributes =
    AudioAttributes.Builder()
      .setUsage(AudioAttributes.USAGE_ALARM)
      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
      .build()

  fun isTtsSpeakingOrRecent(nowMillis: Long = System.currentTimeMillis()): Boolean {
    return isTtsActiveInternal || (lastTtsEndedMillis > 0L && (nowMillis - lastTtsEndedMillis) < 1_500L)
  }

  fun startAlarm(
    settings: AppSettings,
    deviceName: String,
    triggerReason: AlarmTriggerReason = AlarmTriggerReason.PHONE_LOCKED,
    isPreview: Boolean = false,
    onPreviewFinished: (() -> Unit)? = null,
  ) {
    stop()
    isPlaying = true
    requestAlarmAudioFocus()
    applyVolumeOverrideIfEnabled(settings)

    if (settings.vibrationEnabled) {
      startVibration()
    }

    val spokenMessage = triggerReason.spokenMessage(deviceName, isPreview = isPreview)

    when (settings.alarmToneMode) {
      AlarmToneMode.DEFAULT_ALARM -> {
        startDefaultAlarmOrBeepFallback(isPreview, onPreviewFinished)
      }
      AlarmToneMode.CUSTOM_AUDIO -> {
        val customUri =
          settings.customAudioUri
            ?.let { raw -> runCatching { Uri.parse(raw) }.getOrNull() }
            ?.takeIf { uri -> uri.scheme == ContentResolver.SCHEME_CONTENT }
        val started =
          if (customUri != null) {
            startMediaLoop(customUri, loop = true)
          } else {
            false
          }
        if (!started) {
          startDefaultAlarmOrBeepFallback(isPreview, onPreviewFinished)
        } else if (isPreview) {
          scheduleTimedPreviewStop(8_000L, onPreviewFinished)
        }
      }
      AlarmToneMode.VOICE_ALERT -> {
        isTtsActiveInternal = true
        startVoiceAlertLoop(
          message = spokenMessage,
          includeAlarmRingFirst = false,
          isPreview = isPreview,
          onPreviewFinished = onPreviewFinished,
        )
      }
      AlarmToneMode.RING_AND_VOICE -> {
        isTtsActiveInternal = true
        startVoiceAlertLoop(
          message = spokenMessage,
          includeAlarmRingFirst = true,
          isPreview = isPreview,
          onPreviewFinished = onPreviewFinished,
        )
      }
    }
  }

  fun stop() {
    isPlaying = false
    isTtsActiveInternal = false
    previewJob?.cancel()
    previewJob = null
    alarmLoopJob?.cancel()
    alarmLoopJob = null

    stopMediaPlayerOnly()

    runCatching { textToSpeech?.stop() }
    stopVibration()
    restoreAlarmVolume()
    abandonAlarmAudioFocus()
  }

  fun release() {
    stop()
    isTtsReady = false
    val tts = textToSpeech
    textToSpeech = null
    if (tts != null) {
      try {
        tts.setOnUtteranceProgressListener(null)
        tts.stop()
        tts.shutdown()
      } catch (_: Exception) {
      }
    }
    scope.cancel()
  }

  private fun scheduleTimedPreviewStop(durationMillis: Long, onPreviewFinished: (() -> Unit)?) {
    previewJob?.cancel()
    previewJob =
      scope.launch {
        delay(durationMillis)
        stop()
        onPreviewFinished?.invoke()
      }
  }

  private fun stopMediaPlayerOnly() {
    val player = mediaPlayer
    mediaPlayer = null
    if (player != null) {
      try {
        if (player.isPlaying) {
          player.stop()
        }
      } catch (_: IllegalStateException) {
      } finally {
        runCatching { player.reset() }
        runCatching { player.release() }
      }
    }
  }

  private fun requestAlarmAudioFocus() {
    runCatching {
      val req =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
          .setAudioAttributes(alarmAttributes)
          .setAcceptsDelayedFocusGain(false)
          .build()
      audioFocusRequest = req
      audioManager.requestAudioFocus(req)
    }
  }

  private fun abandonAlarmAudioFocus() {
    val req = audioFocusRequest ?: return
    audioFocusRequest = null
    runCatching { audioManager.abandonAudioFocusRequest(req) }
  }

  private fun applyVolumeOverrideIfEnabled(settings: AppSettings) {
    if (!settings.volumeOverrideEnabled) return
    try {
      val current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
      val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
      if (max > 0) {
        savedAlarmVolume = current
        val target = ((max * settings.volumeOverridePercent) / 100f).roundToInt().coerceIn(1, max)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
      }
    } catch (_: SecurityException) {
    } catch (_: Exception) {
    }
  }

  private fun restoreAlarmVolume() {
    val previous = savedAlarmVolume ?: return
    savedAlarmVolume = null
    try {
      audioManager.setStreamVolume(AudioManager.STREAM_ALARM, previous, 0)
    } catch (_: SecurityException) {
    } catch (_: Exception) {
    }
  }

  private fun resolveDefaultAlarmUri(): Uri? {
    return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
      ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
      ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
      ?: android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI
  }

  private fun startDefaultAlarmOrBeepFallback(
    isPreview: Boolean,
    onPreviewFinished: (() -> Unit)?,
  ) {
    val defaultUri = resolveDefaultAlarmUri()
    val started = defaultUri != null && startMediaLoop(defaultUri, loop = true)
    if (!started) {
      startFallbackBeepLoop(isPreview, onPreviewFinished)
    } else if (isPreview) {
      scheduleTimedPreviewStop(8_000L, onPreviewFinished)
    }
  }

  private fun startFallbackBeepLoop(
    isPreview: Boolean,
    onPreviewFinished: (() -> Unit)?,
  ) {
    alarmLoopJob?.cancel()
    if (isPreview) {
      scheduleTimedPreviewStop(6_000L, onPreviewFinished)
    }
    alarmLoopJob =
      scope.launch {
        while (isActive && isPlaying) {
          playShortWakeBeep()
          if (!isActive || !isPlaying) break
          delay(450L)
        }
      }
  }

  private fun startMediaLoop(uri: Uri, loop: Boolean = true): Boolean {
    stopMediaPlayerOnly()
    var createdPlayer: MediaPlayer? = null
    return try {
      createdPlayer =
        MediaPlayer().apply {
          setAudioAttributes(alarmAttributes)
          setDataSource(appContext, uri)
          isLooping = loop
          setOnPreparedListener { mp ->
            if (isPlaying && mediaPlayer === mp) {
              runCatching {
                mp.setVolume(1.0f, 1.0f)
                mp.start()
              }
            }
          }
          setOnErrorListener { mp, _, _ ->
            runCatching { mp.reset() }
            runCatching { mp.release() }
            if (mediaPlayer === mp) {
              mediaPlayer = null
            }
            if (isPlaying) {
              val fallback = resolveDefaultAlarmUri()
              if (fallback != null && fallback != uri) {
                startMediaLoop(fallback, loop = loop)
              } else {
                startFallbackBeepLoop(isPreview = false, onPreviewFinished = null)
              }
            }
            true
          }
          prepareAsync()
        }
      mediaPlayer = createdPlayer
      true
    } catch (_: Exception) {
      runCatching { createdPlayer?.reset() }
      runCatching { createdPlayer?.release() }
      false
    }
  }

  private fun startVoiceAlertLoop(
    message: String,
    includeAlarmRingFirst: Boolean,
    isPreview: Boolean,
    onPreviewFinished: (() -> Unit)?,
  ) {
    alarmLoopJob?.cancel()
    alarmLoopJob =
      scope.launch {
        val engine = awaitTtsEngine()
        if (!isPlaying) return@launch
        if (engine == null) {
          isTtsActiveInternal = false
          val uri = resolveDefaultAlarmUri()
          if (uri == null || !startMediaLoop(uri, loop = true)) {
            startFallbackBeepLoop(isPreview, onPreviewFinished)
            return@launch
          }
          if (isPreview) {
            delay(6_000L)
            stop()
            onPreviewFinished?.invoke()
          }
          return@launch
        }

        val params =
          Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
          }

        if (isPreview) {
          previewJob?.cancel()
          previewJob =
            launch {
              delay(18_000L)
              stop()
              onPreviewFinished?.invoke()
            }
        }

        while (isActive && isPlaying) {
          if (includeAlarmRingFirst) {
            val ringUri = resolveDefaultAlarmUri()
            if (ringUri != null && startMediaLoop(ringUri, loop = true)) {
              delay(2_200L)
              stopMediaPlayerOnly()
            } else {
              playShortWakeBeep()
            }
            if (!isActive || !isPlaying) break
            delay(250L)
          } else {
            // Short attention beep wakes Bluetooth / speaker amplifier so the first spoken word is never clipped.
            playShortWakeBeep()
          }

          if (!isActive || !isPlaying) break

          val spoke = speakSingleUtteranceAndWait(engine, message, params)
          if (!spoke && isPlaying) {
            isTtsActiveInternal = false
            val uri = resolveDefaultAlarmUri()
            if (uri == null || !startMediaLoop(uri, loop = true)) {
              startFallbackBeepLoop(isPreview, onPreviewFinished)
              return@launch
            }
            if (isPreview) {
              delay(5_000L)
              stop()
              onPreviewFinished?.invoke()
            }
            return@launch
          }

          if (isPreview) {
            delay(300L)
            stop()
            onPreviewFinished?.invoke()
            return@launch
          }

          delay(1_100L)
        }
      }
  }

  private suspend fun awaitTtsEngine(): TextToSpeech? {
    val existing = textToSpeech
    if (existing != null && isTtsReady) {
      return existing
    }

    if (existing != null) {
      isTtsReady = false
      textToSpeech = null
      runCatching {
        existing.setOnUtteranceProgressListener(null)
        existing.stop()
        existing.shutdown()
      }
    }

    val readyDeferred = CompletableDeferred<Boolean>()
    var createdRef: TextToSpeech? = null
    createdRef =
      runCatching {
        TextToSpeech(appContext) { status ->
          readyDeferred.complete(status == TextToSpeech.SUCCESS)
        }
      }.getOrNull()

    if (createdRef == null) return null
    textToSpeech = createdRef

    val ok = withTimeoutOrNull(4_500L) { readyDeferred.await() } ?: false
    if (!ok || !isPlaying) {
      isTtsReady = false
      if (textToSpeech === createdRef) textToSpeech = null
      runCatching { createdRef.shutdown() }
      return null
    }

    isTtsReady = true
    runCatching {
      createdRef.language = Locale.getDefault()
      createdRef.setAudioAttributes(speechAlarmAttributes)
      createdRef.setSpeechRate(0.95f)
      createdRef.setPitch(1.0f)
    }
    return createdRef
  }

  private suspend fun speakSingleUtteranceAndWait(
    engine: TextToSpeech,
    message: String,
    params: Bundle,
  ): Boolean {
    val utteranceId = "bt_guard_voice_${System.currentTimeMillis()}"
    val completed = CompletableDeferred<Boolean>()

    engine.setOnUtteranceProgressListener(
      object : UtteranceProgressListener() {
        override fun onStart(id: String?) {
          if (id == utteranceId) {
            isTtsActiveInternal = true
          }
        }

        override fun onDone(id: String?) {
          if (id == utteranceId) {
            lastTtsEndedMillis = System.currentTimeMillis()
            isTtsActiveInternal = false
            completed.complete(true)
          }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(id: String?) {
          if (id == utteranceId) {
            lastTtsEndedMillis = System.currentTimeMillis()
            isTtsActiveInternal = false
            completed.complete(false)
          }
        }

        override fun onError(id: String?, errorCode: Int) {
          if (id == utteranceId) {
            lastTtsEndedMillis = System.currentTimeMillis()
            isTtsActiveInternal = false
            completed.complete(false)
          }
        }

        override fun onStop(id: String?, interrupted: Boolean) {
          if (id == utteranceId) {
            lastTtsEndedMillis = System.currentTimeMillis()
            isTtsActiveInternal = false
            completed.complete(!interrupted)
          }
        }
      }
    )

    isTtsActiveInternal = true
    val result =
      runCatching {
        engine.setAudioAttributes(speechAlarmAttributes)
        engine.speak(message, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
      }.getOrDefault(TextToSpeech.ERROR)

    if (result != TextToSpeech.SUCCESS) {
      lastTtsEndedMillis = System.currentTimeMillis()
      isTtsActiveInternal = false
      return false
    }

    val outcome = withTimeoutOrNull(14_000L) { completed.await() } ?: true
    lastTtsEndedMillis = System.currentTimeMillis()
    isTtsActiveInternal = false
    return outcome
  }

  private suspend fun playShortWakeBeep() {
    kotlinx.coroutines.withContext(Dispatchers.Default) {
      var toneGen: ToneGenerator? = null
      try {
        toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 90)
        toneGen.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
        delay(320L)
      } catch (_: Exception) {
      } finally {
        runCatching { toneGen?.release() }
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun getVibrator(): Vibrator? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
      manager?.defaultVibrator
    } else {
      appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
  }

  private fun startVibration() {
    runCatching {
      val vibrator = getVibrator() ?: return
      if (!vibrator.hasVibrator()) return
      val pattern = longArrayOf(0L, 550L, 250L, 550L, 350L)
      val effect = VibrationEffect.createWaveform(pattern, 0)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        vibrator.vibrate(
          effect,
          android.os.VibrationAttributes.Builder()
            .setUsage(android.os.VibrationAttributes.USAGE_ALARM)
            .build(),
        )
      } else {
        @Suppress("DEPRECATION")
        vibrator.vibrate(effect, alarmAttributes)
      }
    }
  }

  private fun stopVibration() {
    runCatching { getVibrator()?.cancel() }
  }
}
