package com.example.service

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AlarmPlayer(private val context: Context) {

  private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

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
        val customUri = settings.customAudioUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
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

    runCatching {
      mediaPlayer?.let { player ->
        if (player.isPlaying) {
          player.stop()
        }
        player.reset()
        player.release()
      }
    }
    mediaPlayer = null

    runCatching { textToSpeech?.stop() }
    stopVibration()
    restoreAlarmVolume()
  }

  fun release() {
    stop()
    runCatching {
      textToSpeech?.shutdown()
      textToSpeech = null
    }
  }

  private fun applyVolumeOverrideIfEnabled(settings: AppSettings) {
    if (!settings.volumeOverrideEnabled) return
    runCatching {
      val current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
      val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
      if (max > 0) {
        savedAlarmVolume = current
        val target = ((max * settings.volumeOverridePercent) / 100f).roundToInt().coerceIn(1, max)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
      }
    }
  }

  private fun restoreAlarmVolume() {
    val previous = savedAlarmVolume ?: return
    savedAlarmVolume = null
    runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, previous, 0) }
  }

  private fun resolveDefaultAlarmUri(): Uri {
    return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
      ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
      ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
  }

  private fun startMediaLoop(uri: Uri): Boolean {
    return runCatching {
      val player =
        MediaPlayer().apply {
          setAudioAttributes(alarmAttributes)
          setDataSource(context, uri)
          isLooping = true
          prepare()
          start()
        }
      mediaPlayer = player
      true
    }.getOrElse { false }
  }

  private fun startVoiceAlertLoop(deviceName: String) {
    val cleanDevice = deviceName.ifBlank { "Bluetooth device" }
    val message = "Alert! $cleanDevice just connected while your phone was locked."

    val existingTts = textToSpeech
    if (existingTts != null) {
      speakRepeatedly(existingTts, message)
      return
    }

    var ttsRef: TextToSpeech? = null
    ttsRef =
      TextToSpeech(context.applicationContext) { status ->
        if (!isPlaying) return@TextToSpeech
        if (status == TextToSpeech.SUCCESS) {
          ttsRef?.let { engine ->
            engine.language = Locale.getDefault()
            engine.setAudioAttributes(alarmAttributes)
            speakRepeatedly(engine, message)
          }
        } else {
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
      val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
      manager?.defaultVibrator
    } else {
      context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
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
