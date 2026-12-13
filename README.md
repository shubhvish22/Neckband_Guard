# Bluetooth Guard

**Bluetooth Guard** is a privacy-first Android utility that detects accidental Bluetooth connections—such as magnetic neckband earbuds snapping apart in a pocket or backpack—and alerts you before your battery drains or audio blasts unexpectedly.

Created by **Shubh Vishwakarma** ([`@shubhvish22`](https://github.com/shubhvish22)).

---

## Key Features

- **Accidental Connection Guard**: Triggers a high-priority alarm when a watched Bluetooth device connects while your phone is locked, screen-off, or covered in a pocket (proximity sensor).
- **Zero-Motion Sleep & Idle Watchdog**: Detects if you fall asleep with your phone unlocked and screen on (without audio playing) and sounds an alarm after your configured idle timeout—without relying on motion sensors.
- **Accidental Touch & Pocket Filtering**: Ignores single brief taps, multi-finger palm brushes (`>= 3` pointers), and touches while the proximity sensor is covered. Recognizes deliberate drags, long presses, double-taps, app switches, unlocks, and active playback so real usage never triggers false alarms and intentionally using your phone auto-stops an active alarm.
- **Granular Device Rules**: Monitor all paired devices or only specific MAC addresses, rename devices with custom aliases, ignore trusted speakers/watches, and configure grace delays (`0–15s`) and profile deduplication cooldowns.
- **Smart Auto-Suppression**: Automatically suppresses alerts during active phone/VoIP calls, active media playback, Quiet Hours, or temporary Snooze windows.
- **Flexible Alarm & Controls**: Choose between the system alarm tone, a spoken Voice Alert (TTS), or a custom audio file, with optional alarm volume override, strong vibration, notification Stop/Snooze actions, and a Quick Settings tile (`BT Guard`).

---

## Architecture, Battery & Security

- **Event-Driven `connectedDevice` Foreground Service**: Driven strictly by system broadcasts (`ACTION_ACL_CONNECTED`, `ACTION_ACL_DISCONNECTED`, `ACTION_STATE_CHANGED`, screen/lock broadcasts), `AudioPlaybackCallback`, `AudioManager.OnModeChangedListener`, and single-shot sleep timers—zero background polling loops.
- **Strict Resource & WakeLock Lifecycle**: Zero `WakeLock` held during standby monitoring; an active alarm acquires a timeout-bounded `WakeLock` (`60s`) released cleanly in `try/finally` and `onDestroy()`.
- **Non-Blocking Compose UI**: Built with Kotlin, Jetpack Compose, and Material 3 (`@Immutable` UI state, localized `derivedStateOf` countdowns, async `Dispatchers.IO` DataStore persistence).
- **On-Device Privacy & Play Hardening**:
  - **Zero `INTERNET` permission** — no analytics, ads, trackers, or cloud uploads.
  - Internal `BluetoothGuardService` and `BootReceiver` marked `android:exported="false"`.
  - `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, and `content://`-scoped custom audio URI validation.
  - Release builds enable **R8 minification**, **resource shrinking**, and stripped debug logging.

---

## Permissions

| Permission | Purpose | Required |
| --- | --- | --- |
| `BLUETOOTH_CONNECT` | Read paired/connected Bluetooth devices and connection events (Android 12+). | Yes |
| `POST_NOTIFICATIONS` | Show persistent Guard status and high-priority alarm notifications (Android 13+). | Yes |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Run the reliable event-driven Bluetooth monitor in the background. | Yes |
| `RECEIVE_BOOT_COMPLETED` | Automatically re-arm Guard after device reboot if previously enabled. | Yes |
| `VIBRATE` / `WAKE_LOCK` | Play alarm audio and vibration reliably while the screen is off. | Yes |
| `PACKAGE_USAGE_STATS` *(Usage Access)* | Optional on-device check to detect screen activity inside other apps for the Sleep/Idle Watchdog. | Optional |

---

## Build, Test & CI/CD

### GitHub Actions Automated Builds
Every push to `main` (or manual dispatch via **Actions → Android CI & Release Build → Run workflow**) automatically:
1. Runs unit and Robolectric tests (`:app:testDebugUnitTest`).
2. Builds an installable debug `.apk` (`:app:assembleDebug`).
3. Publishes the `.apk` under **Artifacts** and **GitHub Releases**.

#### Signed Google Play `.aab` Builds
To also build and attach a signed release `.aab` from GitHub Actions, configure these repository secrets under **Settings → Secrets and variables → Actions**:
- `KEYSTORE_BASE64`: Base64-encoded upload keystore (`.jks`) with key alias `upload`
- `STORE_PASSWORD`: Upload keystore password
- `KEY_PASSWORD`: Key password for the `upload` alias

### Local Development
```bash
# Run unit & Robolectric tests
./gradlew :app:testDebugUnitTest

# Build debug APK
./gradlew :app:assembleDebug

# Build minified release APK/AAB (requires release signing env vars)
./gradlew :app:bundleRelease
```

---

## Tech Stack
- **Language**: Kotlin
- **UI**: Jetpack Compose, Material 3, Navigation Compose
- **Persistence**: Jetpack DataStore (Preferences)
- **Concurrency**: Kotlin Coroutines & Flow
- **Testing**: JUnit 4, Robolectric, Coroutines Test
- **Min / Target SDK**: API 26 (Android 8.0) / API 36
