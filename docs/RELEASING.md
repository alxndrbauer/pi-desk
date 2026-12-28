# Releasing Pi-Desk

This guide documents how to prepare signing keys, distribution channels (GitHub Releases, Homebrew, F-Droid / IzzyOnDroid), and cut a verified release without breaking updates for existing users.

## 1. One-Time Signing Setup (Before `v0.1.0`)

### Android Release Keystore (Critical)
Android refuses to update an installed app if the signing certificate changes. Generate **one** keystore and back it up in a password manager before publishing the first APK:

```bash
keytool -genkeypair -v \
  -keystore pidesk-release.jks \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -alias pidesk
```

Encode it and add these secrets to the **`release`** GitHub Environment (*Settings → Environments → release*):
- `ANDROID_KEYSTORE_BASE64`: `base64 -i pidesk-release.jks | tr -d '\n'`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`: `pidesk`
- `ANDROID_KEY_PASSWORD`

### macOS Developer ID & Notarization (Optional)
Without an Apple Developer ID certificate (\$99/year), `release.yml` falls back to ad-hoc signing (`codesign --sign -`). Users on macOS can run:

```bash
xattr -dr com.apple.quarantine /Applications/Pi-Desk.app
```

If you have an Apple Developer ID Application certificate, export it as `.p12` and add these secrets to the **`release`** Environment:
- `MACOS_CERT_P12_BASE64`
- `MACOS_CERT_PASSWORD`
- `MACOS_SIGN_IDENTITY` (e.g. `Developer ID Application: Your Name (TEAMID)`)
- `APPLE_ID`, `APPLE_APP_PASSWORD`, `APPLE_TEAM_ID`

## 2. Cutting a Release

1. Update the version in `Cargo.toml` (e.g. `0.1.0`) and add release notes under `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` and `de-DE/changelogs/<versionCode>.txt`.
2. Ensure `CI` is green on `main`.
3. Create and push an annotated tag:

```bash
git tag -a v0.1.0 -m "Pi-Desk v0.1.0"
git push origin v0.1.0
```

`release.yml` will automatically:
- Build & sign `Pi-Desk-macos-arm64.zip` (with `--release` Rust FFI)
- Build & sign `Pi-Desk-android-release.apk` (`github` flavor)
- Build `pidesk-agent-linux-x86_64.tar.gz` and `pidesk-agent-linux-aarch64.tar.gz`
- Attach `install-pidesk-agent.sh` and `SHA256SUMS.txt`
- Generate SLSA Build Provenance Attestations (`gh attestation verify`)

## 3. Distribution Channels

### Android: Obtainium, IzzyOnDroid & F-Droid
- **Obtainium**: Point directly to `https://github.com/alxndrbauer/pi-desk` (asset: `Pi-Desk-android-release.apk`).
- **IzzyOnDroid / F-Droid**: Both `dependenciesInfo` stripping (`includeInApk = false`) and `fastlane/metadata/android/` are already configured. The `fdroid` product flavor compiles out `UpdateChecker` (`ENABLE_UPDATE_CHECK = false`) to satisfy F-Droid's anti-self-updater policy.

### macOS: Homebrew Tap & In-App Update Notice
- The app ships with an opt-in, privacy-friendly update notice checking `releases/latest` (user can dismiss or disable it).
- For Homebrew distribution, create a `alxndrbauer/homebrew-tap` repo with `Casks/pidesk.rb` pointing to `Pi-Desk-macos-arm64.zip` and its SHA-256 from `SHA256SUMS.txt`.
