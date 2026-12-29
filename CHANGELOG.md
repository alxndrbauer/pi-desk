# Changelog

All notable changes to Pi-Desk are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project uses [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-beta.6] - 2026-12-29

### Changed
- Enable Material You dynamic colors by default on Android 12+ with a toggle in the new Appearance sheet alongside System/Light/Dark mode, full Material 3 tonal surfaces, and dynamic edge-to-edge system bars
- Replace the full-width Android bottom bar with a floating pill navigation dock (`FloatingNavDock`) featuring an animated active label, icon badges, and auto-hide in detail views and when the keyboard is open
- Streamline the Android TopAppBar with a direct clickable host switcher, Appearance sheet button, and dedicated Material Symbols vector icons across all screens
- Polish all Android screens with Material 3 Expressive styling (tonal cards, animated ring gauges, smoothed 15m/1h/6h/24h history charts with automatic Pi-Agent & local history, expressive loading indicator, pill search bars, and segmented controls)

## [0.1.0-beta.5] - 2026-12-29

### Fixed
- Declare and request `ACCESS_LOCAL_NETWORK` at runtime on Android 17 (API 37) before starting mDNS discovery and LAN scanning so Android no longer opens the system device picker or blocks local sockets
- Set `KeyboardType.Password`, disable auto-correct and auto-capitalization, and add a Show/Hide toggle on Android password, sudo, and transfer passphrase fields (and disable auto-correct on username and hostname fields)
- Add SSH `keyboard-interactive` authentication fallback alongside password auth and include the attempted username in rejected credential errors

## [0.1.0-beta.4] - 2026-12-29

### Added
- One-click Pi-Agent installation, reconfiguration, and removal from the macOS and Android apps
- Encrypted SSH tunnel (`direct-tcpip` to `127.0.0.1:9443`) to fetch 7-day metric history and threshold alerts without opening a LAN port
- `--enable-docker`, `--disable-docker`, and `--grant-user` flags plus post-restart health check in `deploy/install-pidesk-agent.sh`
- `--version` flag and `"version"` field on `/api/v1/health` in `pidesk-agent`

### Fixed
- Resolve `.local` hosts on Android via direct RFC 6762 mDNS A-record UDP queries bound to the active non-VPN Wi-Fi or Ethernet network so IPv4 fills in reliably even with VPN DNS or IPv6-first Avahi replies
- Auto-update the open Android Add Host dialog as soon as the discovered host resolves to an IPv4 address
- Preserve custom SSH ports across multiple mDNS service types and handle partial service loss without dropping the host
- Move macOS Pi-Agent sudo prompts and errors inline inside `AgentSheet` so they are never hidden behind the modal sheet
- Guard macOS and Android async Pi-Agent tasks and sudo prompts against host switches, surface status check errors, and show Android agent stats in a 2x2 grid
- Bind `pidesk-agent` TCP listener before initial metric collection, add monotonic sequence suffixes to alert IDs, and harden installer checksum, version, and sudo detection checks

## [0.1.0-beta.3] - 2026-12-29

### Security
- Enforce CRLF/newline rejection on `AgentBackend` request paths, hostnames, and bearer tokens
- Clear in-memory SSH passwords, passphrases, and private keys immediately after authentication
- Evict oldest entries in `pidesk-agent` rate-limiter state instead of resetting all counters at capacity
- Enforce `0600` permissions on truncated `pidesk-agent` state files even when pre-existing

### Fixed
- Add SSH channel open, exec, stdin, and EOF timeouts plus explicit `ExitStatus` checks in `pidesk-core`
- Enable SSH keepalives and inactivity timeout, `LC_ALL=C` for `sudo` prompts, and `~/` path handling
- Replace API 33 `InputStream.readNBytes` with a bounded API-26-safe reader and 64 KiB error message on Android
- Cancel stale Android SSH connect and polling jobs on host switch and run `disconnect()` off the main thread
- Strip SemVer `+build` metadata before prerelease parsing in `UpdateChecker` and clamp invalid ports to 22
- Guard macOS polling updates against stale `Task.detached` results after host switches
- Add `video` and `gpio` group setup, recursive state-dir `chown`, and `raspi-gpio` fallback for `pidesk-agent`
- Run `cargo clippy -- -D warnings` and Android `lintGithubDebug` in CI
- Resolve discovered Android LAN hosts directly via NsdManager (API 26 to 34+), exclude VPN interfaces from local IPv4 detection, clean Avahi MAC suffixes, and prefill SSH ports
- Make generated UniFFI Kotlin bindings API-26 compatible (android_cleaner and java_8_compatible)
- Split GitHub Pages deployment into separate build and deploy jobs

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
- Passwords, passphrases, and private keys stay in macOS Keychain or Android Keystore (AES-256-GCM)
- Signed Android release builds and SLSA build provenance attestations for release artifacts
