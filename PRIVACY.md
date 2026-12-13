# Privacy Policy — Bluetooth Guard

**Effective Date:** December 13, 2026  
**Developer:** Shubh Vishwakarma (`@shubhvish22`)

Bluetooth Guard is designed to protect your privacy completely. **Your data never leaves your phone.**

## 1. No Internet Access or Data Collection
- Bluetooth Guard does **not** request the `INTERNET` permission.
- The app contains **no** analytics SDKs, crash telemetry trackers, advertising libraries, or user accounts.
- No personal data, Bluetooth MAC addresses, device names, or usage timestamps are transmitted off your device.

## 2. Local Storage Only
- Your selected Bluetooth devices, custom device labels, quiet hours, snooze timer, and alarm preferences are stored strictly locally in private app storage (`Jetpack DataStore`).
- Android cloud/ADB backup (`android:allowBackup="false"`) and DataStore backup transfers are explicitly disabled so device records stay on your phone.

## 3. Permissions Used
- **Nearby Devices (`BLUETOOTH_CONNECT`)**: Used solely to read your paired Bluetooth accessories and detect accidental connections.
- **Notifications (`POST_NOTIFICATIONS`)**: Used solely to show the active protection notification and ring/stop/snooze alarm controls.
- **Usage Access (`PACKAGE_USAGE_STATS` — Optional)**: If you choose to enable this optional permission, Bluetooth Guard reads recent in-memory screen activity timestamps strictly on-device to tell whether you are actively scrolling or switching apps without using motion sensors. No app history is saved or shared.

## 4. Contact
If you have any questions about privacy, please open an issue on the [GitHub repository](https://github.com/shubhvish22/Neckband_Guard).
