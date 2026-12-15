package com.example.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.dataStore: DataStore<Preferences> by
  preferencesDataStore(name = "bluetooth_guard_settings")

class SettingsRepository(private val context: Context) {

  private val appContext = context.applicationContext

  private object Keys {
    val IS_GUARD_ARMED = booleanPreferencesKey("is_guard_armed")
    val SNOOZE_UNTIL_MILLIS = longPreferencesKey("snooze_until_millis")
    val SNOOZE_DURATION_MINUTES = intPreferencesKey("snooze_duration_minutes")
    val WATCH_MODE = stringPreferencesKey("watch_mode")
    val WATCHED_ADDRESSES = stringSetPreferencesKey("watched_addresses")
    val IGNORED_ADDRESSES = stringSetPreferencesKey("ignored_addresses")
    val DEVICE_ALIASES = stringSetPreferencesKey("device_aliases")
    val ALERT_WHEN_UNLOCKED = booleanPreferencesKey("alert_when_unlocked")
    val POCKET_DETECTION_ENABLED = booleanPreferencesKey("pocket_detection_enabled")
    val IDLE_SCREEN_TIMEOUT_SECONDS = intPreferencesKey("idle_screen_timeout_seconds")
    val GRACE_DELAY_SECONDS = intPreferencesKey("grace_delay_seconds")
    val DEDUP_COOLDOWN_SECONDS = intPreferencesKey("dedup_cooldown_seconds")
    val CALL_SUPPRESSION_ENABLED = booleanPreferencesKey("call_suppression_enabled")
    val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
    val QUIET_HOURS_START_MINUTES = intPreferencesKey("quiet_hours_start_minutes")
    val QUIET_HOURS_END_MINUTES = intPreferencesKey("quiet_hours_end_minutes")
    val ALARM_TONE_MODE = stringPreferencesKey("alarm_tone_mode")
    val CUSTOM_AUDIO_URI = stringPreferencesKey("custom_audio_uri")
    val CUSTOM_AUDIO_TITLE = stringPreferencesKey("custom_audio_title")
    val VOLUME_OVERRIDE_ENABLED = booleanPreferencesKey("volume_override_enabled")
    val VOLUME_OVERRIDE_PERCENT = intPreferencesKey("volume_override_percent")
    val VIBRATION_ENABLED = booleanPreferencesKey("vibration_enabled")
    val LAST_ALARM_DEVICE_NAME = stringPreferencesKey("last_alarm_device_name")
    val LAST_ALARM_DEVICE_ADDRESS = stringPreferencesKey("last_alarm_device_address")
    val LAST_ALARM_TIMESTAMP_MILLIS = longPreferencesKey("last_alarm_timestamp_millis")
  }

  val settingsFlow: Flow<AppSettings> =
    appContext.dataStore.data
      .catch { exception ->
        if (exception is IOException) {
          emit(emptyPreferences())
        } else {
          throw exception
        }
      }
      .map { prefs ->
        val rawCustomUri = prefs[Keys.CUSTOM_AUDIO_URI]
        val safeCustomUri =
          rawCustomUri?.takeIf { uriStr ->
            runCatching { Uri.parse(uriStr).scheme == ContentResolver.SCHEME_CONTENT }
              .getOrDefault(false)
          }

        AppSettings(
          isGuardArmed = prefs[Keys.IS_GUARD_ARMED] ?: false,
          snoozeUntilMillis = prefs[Keys.SNOOZE_UNTIL_MILLIS] ?: 0L,
          snoozeDurationMinutes = (prefs[Keys.SNOOZE_DURATION_MINUTES] ?: 60).coerceIn(1, 1440),
          watchMode =
            prefs[Keys.WATCH_MODE]?.let { runCatching { WatchMode.valueOf(it) }.getOrNull() }
              ?: WatchMode.SPECIFIC_DEVICES,
          watchedAddresses = (prefs[Keys.WATCHED_ADDRESSES] ?: emptySet()).toSet(),
          ignoredAddresses = (prefs[Keys.IGNORED_ADDRESSES] ?: emptySet()).toSet(),
          deviceAliases = decodeAliasSet(prefs[Keys.DEVICE_ALIASES] ?: emptySet()),
          alertWhenUnlocked = prefs[Keys.ALERT_WHEN_UNLOCKED] ?: false,
          pocketDetectionEnabled = prefs[Keys.POCKET_DETECTION_ENABLED] ?: true,
          idleScreenTimeoutSeconds =
            (prefs[Keys.IDLE_SCREEN_TIMEOUT_SECONDS] ?: 30).coerceIn(0, 300),
          graceDelaySeconds = (prefs[Keys.GRACE_DELAY_SECONDS] ?: 5).coerceIn(0, 30),
          dedupCooldownSeconds = (prefs[Keys.DEDUP_COOLDOWN_SECONDS] ?: 5).coerceIn(0, 60),
          callSuppressionEnabled = prefs[Keys.CALL_SUPPRESSION_ENABLED] ?: true,
          quietHoursEnabled = prefs[Keys.QUIET_HOURS_ENABLED] ?: false,
          quietHoursStartMinutes =
            (prefs[Keys.QUIET_HOURS_START_MINUTES] ?: (23 * 60)).coerceIn(0, 1439),
          quietHoursEndMinutes =
            (prefs[Keys.QUIET_HOURS_END_MINUTES] ?: (7 * 60)).coerceIn(0, 1439),
          alarmToneMode =
            prefs[Keys.ALARM_TONE_MODE]?.let {
              runCatching { AlarmToneMode.valueOf(it) }.getOrNull()
            } ?: AlarmToneMode.DEFAULT_ALARM,
          customAudioUri = safeCustomUri,
          customAudioTitle = if (safeCustomUri != null) prefs[Keys.CUSTOM_AUDIO_TITLE] else null,
          volumeOverrideEnabled = prefs[Keys.VOLUME_OVERRIDE_ENABLED] ?: true,
          volumeOverridePercent = (prefs[Keys.VOLUME_OVERRIDE_PERCENT] ?: 90).coerceIn(10, 100),
          vibrationEnabled = prefs[Keys.VIBRATION_ENABLED] ?: true,
          lastAlarmDeviceName = prefs[Keys.LAST_ALARM_DEVICE_NAME],
          lastAlarmDeviceAddress = prefs[Keys.LAST_ALARM_DEVICE_ADDRESS],
          lastAlarmTimestampMillis = prefs[Keys.LAST_ALARM_TIMESTAMP_MILLIS] ?: 0L,
        )
      }
      .flowOn(Dispatchers.IO)

  suspend fun getCurrentSettings(): AppSettings =
    withContext(Dispatchers.IO) { settingsFlow.first() }

  suspend fun setGuardArmed(armed: Boolean) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs ->
        prefs[Keys.IS_GUARD_ARMED] = armed
        if (!armed) {
          prefs[Keys.SNOOZE_UNTIL_MILLIS] = 0L
        }
      }
    }

  suspend fun startSnooze(durationMinutes: Int) =
    withContext(Dispatchers.IO) {
      val clamped = durationMinutes.coerceIn(1, 1440)
      val until = System.currentTimeMillis() + clamped * 60_000L
      appContext.dataStore.edit { prefs ->
        prefs[Keys.IS_GUARD_ARMED] = true
        prefs[Keys.SNOOZE_DURATION_MINUTES] = clamped
        prefs[Keys.SNOOZE_UNTIL_MILLIS] = until
      }
    }

  suspend fun setSnoozeDurationMinutes(durationMinutes: Int) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs ->
        prefs[Keys.SNOOZE_DURATION_MINUTES] = durationMinutes.coerceIn(1, 1440)
      }
    }

  suspend fun clearSnooze() =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.SNOOZE_UNTIL_MILLIS] = 0L }
    }

  suspend fun setWatchMode(mode: WatchMode) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.WATCH_MODE] = mode.name }
    }

  suspend fun markDeviceWatched(address: String, name: String) =
    withContext(Dispatchers.IO) {
      val normalized = address.trim().uppercase()
      if (normalized.isEmpty()) return@withContext
      appContext.dataStore.edit { prefs ->
        val watched = (prefs[Keys.WATCHED_ADDRESSES] ?: emptySet()).toMutableSet()
        val ignored = (prefs[Keys.IGNORED_ADDRESSES] ?: emptySet()).toMutableSet()
        watched.add(normalized)
        ignored.remove(normalized)
        prefs[Keys.WATCHED_ADDRESSES] = watched
        prefs[Keys.IGNORED_ADDRESSES] = ignored
        prefs[Keys.DEVICE_ALIASES] =
          mergeAlias(prefs[Keys.DEVICE_ALIASES] ?: emptySet(), normalized, name)
      }
    }

  suspend fun markDeviceIgnored(address: String, name: String) =
    withContext(Dispatchers.IO) {
      val normalized = address.trim().uppercase()
      if (normalized.isEmpty()) return@withContext
      appContext.dataStore.edit { prefs ->
        val watched = (prefs[Keys.WATCHED_ADDRESSES] ?: emptySet()).toMutableSet()
        val ignored = (prefs[Keys.IGNORED_ADDRESSES] ?: emptySet()).toMutableSet()
        ignored.add(normalized)
        watched.remove(normalized)
        prefs[Keys.WATCHED_ADDRESSES] = watched
        prefs[Keys.IGNORED_ADDRESSES] = ignored
        prefs[Keys.DEVICE_ALIASES] =
          mergeAlias(prefs[Keys.DEVICE_ALIASES] ?: emptySet(), normalized, name)
      }
    }

  suspend fun markDeviceNeutral(address: String, name: String) =
    withContext(Dispatchers.IO) {
      val normalized = address.trim().uppercase()
      if (normalized.isEmpty()) return@withContext
      appContext.dataStore.edit { prefs ->
        val watched = (prefs[Keys.WATCHED_ADDRESSES] ?: emptySet()).toMutableSet()
        val ignored = (prefs[Keys.IGNORED_ADDRESSES] ?: emptySet()).toMutableSet()
        watched.remove(normalized)
        ignored.remove(normalized)
        prefs[Keys.WATCHED_ADDRESSES] = watched
        prefs[Keys.IGNORED_ADDRESSES] = ignored
        prefs[Keys.DEVICE_ALIASES] =
          mergeAlias(prefs[Keys.DEVICE_ALIASES] ?: emptySet(), normalized, name)
      }
    }

  suspend fun cacheDeviceAliases(devices: Map<String, String>) =
    withContext(Dispatchers.IO) {
      if (devices.isEmpty()) return@withContext
      val currentAliases = getCurrentSettings().deviceAliases
      val hasChanges =
        devices.any { (addr, name) ->
          val normalized = addr.trim().uppercase()
          if (normalized.isEmpty()) {
            false
          } else {
            val cleanName = name.replace("|", " ").trim().take(80).ifEmpty { normalized }
            currentAliases[normalized] != cleanName
          }
        }
      if (!hasChanges) return@withContext

      appContext.dataStore.edit { prefs ->
        var set = prefs[Keys.DEVICE_ALIASES] ?: emptySet()
        devices.forEach { (addr, name) ->
          val normalized = addr.trim().uppercase()
          if (normalized.isNotEmpty()) {
            set = mergeAlias(set, normalized, name)
          }
        }
        prefs[Keys.DEVICE_ALIASES] = set
      }
    }

  suspend fun setAlertWhenUnlocked(enabled: Boolean) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.ALERT_WHEN_UNLOCKED] = enabled }
    }

  suspend fun setPocketDetectionEnabled(enabled: Boolean) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.POCKET_DETECTION_ENABLED] = enabled }
    }

  suspend fun setIdleScreenTimeoutSeconds(seconds: Int) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs ->
        prefs[Keys.IDLE_SCREEN_TIMEOUT_SECONDS] = seconds.coerceIn(0, 300)
      }
    }

  suspend fun setGraceDelaySeconds(seconds: Int) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.GRACE_DELAY_SECONDS] = seconds.coerceIn(0, 30) }
    }

  suspend fun setDedupCooldownSeconds(seconds: Int) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs ->
        prefs[Keys.DEDUP_COOLDOWN_SECONDS] = seconds.coerceIn(0, 60)
      }
    }

  suspend fun setCallSuppressionEnabled(enabled: Boolean) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.CALL_SUPPRESSION_ENABLED] = enabled }
    }

  suspend fun setQuietHours(enabled: Boolean, startMinutes: Int, endMinutes: Int) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs ->
        prefs[Keys.QUIET_HOURS_ENABLED] = enabled
        prefs[Keys.QUIET_HOURS_START_MINUTES] = startMinutes.coerceIn(0, 1439)
        prefs[Keys.QUIET_HOURS_END_MINUTES] = endMinutes.coerceIn(0, 1439)
      }
    }

  suspend fun setAlarmToneMode(mode: AlarmToneMode) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.ALARM_TONE_MODE] = mode.name }
    }

  suspend fun setCustomAudio(uri: String?, title: String?) =
    withContext(Dispatchers.IO) {
      val safeUri =
        uri?.takeIf { raw ->
          runCatching { Uri.parse(raw).scheme == ContentResolver.SCHEME_CONTENT }
            .getOrDefault(false)
        }
      appContext.dataStore.edit { prefs ->
        if (safeUri == null) {
          prefs.remove(Keys.CUSTOM_AUDIO_URI)
          prefs.remove(Keys.CUSTOM_AUDIO_TITLE)
        } else {
          prefs[Keys.CUSTOM_AUDIO_URI] = safeUri
          prefs[Keys.CUSTOM_AUDIO_TITLE] = (title ?: "Custom Audio").take(80)
          prefs[Keys.ALARM_TONE_MODE] = AlarmToneMode.CUSTOM_AUDIO.name
        }
      }
    }

  suspend fun setVolumeOverride(enabled: Boolean, percent: Int) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs ->
        prefs[Keys.VOLUME_OVERRIDE_ENABLED] = enabled
        prefs[Keys.VOLUME_OVERRIDE_PERCENT] = percent.coerceIn(10, 100)
      }
    }

  suspend fun setVibrationEnabled(enabled: Boolean) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs -> prefs[Keys.VIBRATION_ENABLED] = enabled }
    }

  suspend fun recordAlarmEvent(deviceName: String, deviceAddress: String, timestampMillis: Long) =
    withContext(Dispatchers.IO) {
      appContext.dataStore.edit { prefs ->
        prefs[Keys.LAST_ALARM_DEVICE_NAME] = deviceName.take(80)
        prefs[Keys.LAST_ALARM_DEVICE_ADDRESS] = deviceAddress.trim().uppercase()
        prefs[Keys.LAST_ALARM_TIMESTAMP_MILLIS] = timestampMillis
      }
    }

  private fun mergeAlias(existing: Set<String>, address: String, name: String): Set<String> {
    val cleanName = name.replace("|", " ").trim().take(80).ifEmpty { address }
    val filtered = existing.filterNot { it.startsWith("$address|") }.toMutableSet()
    filtered.add("$address|$cleanName")
    return filtered
  }

  private fun decodeAliasSet(encoded: Set<String>): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    encoded.forEach { entry ->
      val idx = entry.indexOf('|')
      if (idx > 0) {
        map[entry.substring(0, idx)] = entry.substring(idx + 1)
      }
    }
    return map.toMap()
  }
}
