# Changelog

All notable changes to Pi-Desk are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project uses [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-beta.2] - 2026-12-28

### Added
- Homebrew Tap (`alxndrbauer/homebrew-tap`) with `pi-desk` and `pi-desk@beta` casks plus automatic release updates
- Dedicated F-Droid / IzzyOnDroid release APK (`Pi-Desk-android-fdroid-release.apk`) without the GitHub update check
- Fastlane 512px store icons and 7 phone screenshots (`de-DE` and `en-US`)
- Dev/Prod app separation for macOS (`./scripts/build-macos-app.sh --dev`) and Android (`dev.pidesk.app.debug` / `Pi-Desk Dev`)
- Private key file picker and paste field for Android SSH key authentication
- Installation guides in `README.md` and on `pidesk.alxnd.dev`

### Fixed
- Run Android SSH connection setup on `Dispatchers.IO` instead of the main UI thread
- Add a 12-second TCP/SSH connect timeout in `pidesk-core` so unreachable hosts fail cleanly
- Prefer resolved LAN IPv4 addresses and resolve `.local` hostnames before native SSH connect on Android
- Show connecting spinner, surface telemetry polling errors, pass approved TOFU fingerprints immediately on reconnect, and add a retry button
- Expand `CFBundleShortVersionString` and `CFBundleVersion` properly in `scripts/build-macos-app.sh`

## [0.1.0-beta.1] - 2026-12-28

First public beta release. Pi-Desk is usable for daily Raspberry Pi management, but APIs, UI details, and packaging are still settling.

### Added
- Live Raspberry Pi and Linux telemetry over SSH (CPU, RAM, swap, SoC temperature, throttling, disk, and network)
- Process list with search, sorting, and signal controls
- Docker container overview with per-container CPU, RAM, network, and disk charts plus live log streaming
- systemd unit management and journalctl log viewer
- Interactive SSH terminal, SFTP file browser, and 40-pin GPIO status and switching
- Automatic mDNS/LAN discovery and SSH config host import with explicit confirmation
- Encrypted QR and URI host transfer between desktop and mobile
- Real SSH transport on Android via Rust UniFFI bindings and TOFU host key verification
- Native macOS SwiftUI app, Android Jetpack Compose app, optional Rust `pidesk-agent`, and project website

### Security
- Strict SSH host-key verification with TOFU prompt and known_hosts persistence
- Passwords, passphrases, and private keys stay in macOS Keychain or Android EncryptedSharedPreferences
- Signed Android release builds and SLSA build provenance attestations for release artifacts
