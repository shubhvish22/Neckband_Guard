# Security Policy

## Reporting a Vulnerability

If you discover a security or privacy issue in **Bluetooth Guard**, please report it responsibly by opening a private security advisory on GitHub (**Security → Advisories → Report a vulnerability**) or contacting the maintainer before disclosing details publicly.

## Security Architecture

- **Zero Network Footprint**: The app does not declare `INTERNET` and sets `android:usesCleartextTraffic="false"`.
- **Isolated Internal Components**: `BluetoothGuardService` and `BootReceiver` set `android:exported="false"`, enforce explicit intent action allowlists, and validate/clamp all extras.
- **Local Data Protection**: `android:allowBackup="false"` and explicit `backup_rules.xml` / `data_extraction_rules.xml` exclusions keep Jetpack DataStore preferences local to the device.
- **Content URI Confinement**: Custom alarm audio files are restricted strictly to `content://` URIs via Android's Storage Access Framework (`OpenDocument`).
- **Release Hardening**: Release builds enable `isMinifyEnabled = true`, `isShrinkResources = true`, `isDebuggable = false`, and strip verbose/debug logs via R8 and `BuildConfig.DEBUG` checks.
