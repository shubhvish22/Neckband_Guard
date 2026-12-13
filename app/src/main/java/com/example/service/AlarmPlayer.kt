package com.example.service

import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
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
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AlarmPlayer(context: Context) {

  private val appContext = context.applicationContext
  private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private var mediaPlayer: MediaPlayer? = null
  private var textToSpeech: TextToSpeech? = null
  private var ttsJob: Job? = null
  private var previewJob: Job? = null

  private var savedAlarmVolume: Int? = null
  @Volatile private var isPlaying: Boolean = false

  private val alarmAttributes: AudioAttributes =
    AudioAttributes.Builder()
      .setUsage(AudioAttributes.USAGE_ALARM)
      .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
      .build()

  fun startAlarm(
    settings: AppSettings,
    deviceName: String,
    isPreview: Boolean = false,
    onPreviewFinished: (() -> Unit)? = null,
  ) {
    stop()
    isPlaying = true
    applyVolumeOverrideIfEnabled(settings)

    if (settings.vibrationEnabled) {
      startVibration()
    }

    when (settings.alarmToneMode) {
      AlarmToneMode.DEFAULT_ALARM -> startMediaLoop(resolveDefaultAlarmUri())
      AlarmToneMode.CUSTOM_AUDIO -> {
        val customUri =
          settings.customAudioUri
            ?.let { raw -> runCatching { Uri.parse(raw) }.getOrNull() }
            ?.takeIf { uri -> uri.scheme == ContentResolver.SCHEME_CONTENT }
        if (customUri != null) {
          val started = startMediaLoop(customUri)
          if (!started) {
            startMediaLoop(resolveDefaultAlarmUri())
          }
        } else {
          startMediaLoop(resolveDefaultAlarmUri())
        }
      }
      AlarmToneMode.VOICE_ALERT -> startVoiceAlertLoop(deviceName)
    }

    if (isPreview) {
      previewJob =
        scope.launch {
          delay(4500L)
          stop()
          onPreviewFinished?.invoke()
        }
    }
  }

  fun stop() {
    isPlaying = false
    previewJob?.cancel()
    previewJob = null
    ttsJob?.cancel()
    ttsJob = null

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

    runCatching { textToSpeech?.stop() }
    stopVibration()
    restoreAlarmVolume()
  }

  fun release() {
    stop()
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

  private fun resolveDefaultAlarmUri(): Uri {
    return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
      ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
      ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
  }

  private fun startMediaLoop(uri: Uri): Boolean {
    var createdPlayer: MediaPlayer? = null
    return try {
      createdPlayer =
        MediaPlayer().apply {
          setAudioAttributes(alarmAttributes)
          setDataSource(appContext, uri)
          isLooping = true
          setOnErrorListener { mp, _, _ ->
            runCatching { mp.reset() }
            runCatching { mp.release() }
            if (mediaPlayer === mp) {
              mediaPlayer = null
            }
            if (isPlaying) {
              val fallback = resolveDefaultAlarmUri()
              if (fallback != uri) {
                startMediaLoop(fallback)
              }
            }
            true
          }
          prepare()
          start()
        }
      mediaPlayer = createdPlayer
      true
    } catch (_: Exception) {
      runCatching { createdPlayer?.reset() }
      runCatching { createdPlayer?.release() }
      false
    }
  }

  private fun startVoiceAlertLoop(deviceName: String) {
    val cleanDevice = deviceName.ifBlank { "Bluetooth device" }.take(64)
    val message = "Alert! $cleanDevice just connected while your phone was locked."

    val existingTts = textToSpeech
    if (existingTts != null) {
      speakRepeatedly(existingTts, message)
      return
    }

    var ttsRef: TextToSpeech? = null
    ttsRef =
      TextToSpeech(appContext) { status ->
        if (!isPlaying) {
          runCatching { ttsRef?.shutdown() }
          if (textToSpeech === ttsRef) textToSpeech = null
          return@TextToSpeech
        }
        if (status == TextToSpeech.SUCCESS) {
          ttsRef?.let { engine ->
            engine.language = Locale.getDefault()
            engine.setAudioAttributes(alarmAttributes)
            speakRepeatedly(engine, message)
          }
        } else {
          runCatching { ttsRef?.shutdown() }
          if (textToSpeech === ttsRef) textToSpeech = null
          startMediaLoop(resolveDefaultAlarmUri())
        }
      }
    textToSpeech = ttsRef
  }

  private fun speakRepeatedly(engine: TextToSpeech, message: String) {
    ttsJob?.cancel()
    ttsJob =
      scope.launch {
        engine.setOnUtteranceProgressListener(
          object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) = Unit

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = Unit
          }
        )
        val params =
          Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
          }
        while (isActive && isPlaying) {
          if (!engine.isSpeaking) {
            engine.speak(message, TextToSpeech.QUEUE_FLUSH, params, "bt_guard_voice_alert")
          }
          delay(1200L)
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
