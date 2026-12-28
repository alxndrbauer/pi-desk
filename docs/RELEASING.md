# Releasing Pi-Desk

This guide covers signing keys, distribution channels (GitHub Releases, Homebrew, F-Droid / IzzyOnDroid), and tagging a release without breaking updates for existing users.

## 1. One-Time Signing Setup (Before `v0.1.0`)

### Android Release Keystore
Android rejects app updates if the signing certificate changes. Generate one keystore and back it up in a password manager before publishing the first APK:

```bash
keytool -genkeypair -v \
  -storetype PKCS12 \
  -keystore pidesk-release.jks \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -alias pidesk
```

Add these secrets to the `release` GitHub Environment (Settings, Environments, `release`):
- `ANDROID_KEYSTORE_BASE64`: `base64 -i pidesk-release.jks | tr -d '\n'`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`: `pidesk`
- `ANDROID_KEY_PASSWORD`

### macOS Developer ID and Notarization (Optional)
Without an Apple Developer ID certificate, `release.yml` falls back to ad-hoc signing (`codesign --sign -`). macOS users can clear Gatekeeper with:

```bash
xattr -dr com.apple.quarantine /Applications/Pi-Desk.app
```

If you have an Apple Developer ID Application certificate, export it as `.p12` and add these secrets to the `release` Environment:
- `MACOS_CERT_P12_BASE64`
- `MACOS_CERT_PASSWORD`
- `MACOS_SIGN_IDENTITY` (for example `Developer ID Application: Your Name (TEAMID)`)
- `APPLE_ID`, `APPLE_APP_PASSWORD`, `APPLE_TEAM_ID`

## 2. Cutting a Release

1. Update the version in `Cargo.toml`, `apps/android/app/build.gradle.kts` (`pideskVersion` and `pideskVersionCode`), `UpdateChecker.swift`, and add release notes under `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` and `de-DE/changelogs/<versionCode>.txt`.
2. Make sure `CI` is green on `main` (including `cargo clippy -- -D warnings`, Rust tests, Android unit tests, `lintGithubDebug`, and macOS Swift build).
3. Create and push an annotated tag:

```bash
git tag -a v0.1.0 -m "Pi-Desk v0.1.0"
git push origin v0.1.0
```

`release.yml` builds and attaches:
- `Pi-Desk-macos-arm64.zip` (with `--release` Rust FFI)
- `Pi-Desk-android-release.apk` (`github` flavor)
- `Pi-Desk-android-fdroid-release.apk` (`fdroid` flavor without update checker)
- `pidesk-agent-linux-x86_64.tar.gz` and `pidesk-agent-linux-aarch64.tar.gz`
- `install-pidesk-agent.sh` and `SHA256SUMS.txt`
- SLSA Build Provenance Attestations (`gh attestation verify`)

## 3. Distribution Channels

### Android (Obtainium, IzzyOnDroid, F-Droid)
- Obtainium can track `https://github.com/alxndrbauer/pi-desk` directly using `Pi-Desk-android-release.apk`.
- `dependenciesInfo` stripping (`includeInApk = false`) and `fastlane/metadata/android/` are already in place for IzzyOnDroid and F-Droid. The `fdroid` product flavor compiles out `UpdateChecker` (`ENABLE_UPDATE_CHECK = false`) to comply with F-Droid's no-self-updater policy.

### macOS (Homebrew Tap and In-App Update Notice)
- The app includes an opt-in update notice checking `releases/latest` (users can dismiss or disable it).
- `alxndrbauer/homebrew-tap` hosts `Casks/pi-desk.rb` and `Casks/pi-desk@beta.rb`, both pointing to `Pi-Desk-macos-arm64.zip` and its SHA-256 from `SHA256SUMS.txt`. When `HOMEBREW_TAP_TOKEN` is set in repository secrets, `release.yml` bumps the matching cask automatically.
