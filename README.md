# Bluetooth Guard

**Bluetooth Guard** detects accidental Bluetooth connections—such as when magnetic neckband earbuds pull apart in a pocket or bag—and sounds a loud alarm while your phone is locked or idle.

Created by **Shubh Vishwakarma**.

## Download & CI/CD Builds

Every push to `main` (or manual run via **Actions -> Android CI & Release Build -> Run workflow**) automatically runs unit tests, builds an installable debug `.apk`, and publishes it under **Releases** on GitHub.

### Signed Google Play `.aab` Builds

To also build and attach a signed release `.aab` from GitHub Actions, add these three secrets under **Settings -> Secrets and variables -> Actions**:

- `KEYSTORE_BASE64`: Base64-encoded upload keystore (`.jks`) with key alias `upload`
- `STORE_PASSWORD`: Upload keystore password
- `KEY_PASSWORD`: Key password for the `upload` alias
