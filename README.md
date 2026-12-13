# Bluetooth Guard

**Bluetooth Guard** is a free, open-source, privacy-first Android app that alerts you if your magnetic neckband earbuds or wireless headphones connect by mistake—such as inside a pocket, bag, or after you fall asleep with your phone screen left on.

Created by **Shubh Vishwakarma** ([`@shubhvish22`](https://github.com/shubhvish22)) · Licensed under the [MIT License](LICENSE).

---

## Screenshots

| Home Protection | Devices | Settings |
| :---: | :---: | :---: |
| <img src="docs/screenshots/home.jpg" alt="Bluetooth Guard Home Screen" width="250" /> | <img src="docs/screenshots/devices.jpg" alt="Bluetooth Guard Devices Screen" width="250" /> | <img src="docs/screenshots/settings.jpg" alt="Bluetooth Guard Settings Screen" width="250" /> |

---

## Key Features

- **Accidental Connection Guard**: Rings a loud alarm if a watched Bluetooth device connects while your phone is locked, screen-off, or inside a pocket/bag (using the proximity sensor).
- **Zero-Motion Sleep & Idle Watchdog**: Detects if you fall asleep with the screen left on and no sound playing, alerting you after your configured wait time—without using motion sensors.
- **Smart Accidental Touch & Bump Filtering**: Ignores quick accidental taps, multi-finger palm brushes (`>= 3` pointers), and pocket touches. Real drags, holds, double-taps, app switching, unlocking, media playback, and phone calls never trigger false alarms and automatically silence a ringing alarm.
- **Simple Device Controls**: Choose whether to watch **Only Selected** headphones or **All Devices**, mark trusted devices (like a smartwatch or car stereo) so they never ring, and set wait times (`0–30s`) and repeat-signal protection.
- **Quiet Hours & Call Safety**: Automatically stays silent during phone/video calls, active audio playback, Bedtime Quiet Hours, or temporary Snooze/Pause windows.
- **Flexible Alarm & Shortcut Tile**: Choose an Alarm Ringtone, Spoken Voice alert (TTS), or your own saved audio file, with optional extra-loud volume boost, strong vibration, notification controls, and a Quick Settings tile (`BT Guard`).

---

## Architecture, Battery & Security

- **Event-Driven `connectedDevice` Foreground Service**: Driven by OS broadcasts (`ACTION_ACL_CONNECTED`, `ACTION_ACL_DISCONNECTED`, `ACTION_STATE_CHANGED`, screen/lock broadcasts), `AudioPlaybackCallback`, `AudioManager.OnModeChangedListener`, and single-shot sleep timers—zero background polling loops.
- **Strict Resource & WakeLock Lifecycle**: Holds zero `WakeLock` during standby monitoring; active alarms acquire a bounded `60s` `WakeLock` released cleanly in `try/finally` and `onDestroy()`.
- **Smooth Compose UI**: Kotlin, Jetpack Compose, and Material 3 with non-blocking `Dispatchers.IO` DataStore persistence, `@Immutable` UI state, localized `derivedStateOf` countdowns, and stable list keys.
- **Public-Repo & Play Store Hardening**:
  - **Zero `INTERNET` permission** — no analytics, ads, trackers, or cloud sync.
  - Internal `BluetoothGuardService` and `BootReceiver` set `android:exported="false"`.
  - `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, and `content://`-scoped custom audio URI validation.
  - Release builds enforce `isMinifyEnabled = true`, `isShrinkResources = true`, `isDebuggable = false`, and stripped debug logs via R8 (`proguard-rules.pro`).

See [PRIVACY.md](PRIVACY.md) and [SECURITY.md](SECURITY.md) for full details.

---

## Permissions

| Permission | Purpose | Required |
| --- | --- | --- |
| `BLUETOOTH_CONNECT` | List paired Bluetooth accessories and detect connections (Android 12+). | Yes |
| `POST_NOTIFICATIONS` | Show protection status and alarm stop/snooze notifications (Android 13+). | Yes |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Keep connection protection reliable in the background. | Yes |
| `RECEIVE_BOOT_COMPLETED` | Restore protection automatically after a phone reboot if turned on. | Yes |
| `VIBRATE` / `WAKE_LOCK` | Play alarm sound and vibration reliably while locked. | Yes |
| `PACKAGE_USAGE_STATS` *(Optional)* | Optional on-device check to detect screen activity inside other apps for the Sleep Timer. | Optional |

---

## Build, Test & CI/CD

### GitHub Actions Automated Builds
Every push to `main`/`master`, pull request, or manual run via **Actions → Android CI & Release Build → Run workflow** automatically:
1. Builds an installable debug `.apk` (`:app:assembleDebug`).
2. Runs unit and Robolectric tests (`:app:testDebugUnitTest`).
3. Runs Android Lint (`:app:lintDebug`) and verifies release R8 shrinking (`:app:minifyReleaseWithR8`).
4. Publishes the `.apk` (and `.aab` if signing secrets are configured) under **Artifacts** and **GitHub Releases** on branch/tag pushes.

#### Signed Google Play `.aab` Builds
To attach a signed release `.aab` from GitHub Actions, add these secrets under **Settings → Secrets and variables → Actions**:
- `KEYSTORE_BASE64`: Base64-encoded upload keystore (`.jks`) with key alias `upload`
- `STORE_PASSWORD`: Upload keystore password
- `KEY_PASSWORD`: Key password for the `upload` alias

### Local Development
```bash
# Run unit & Robolectric tests
./gradlew :app:testDebugUnitTest

# Run Android Lint & verify release R8 minification
./gradlew :app:lintDebug :app:minifyReleaseWithR8

# Build debug APK
./gradlew :app:assembleDebug

# Build signed release AAB (requires release signing env vars)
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
