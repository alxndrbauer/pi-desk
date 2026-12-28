<p align="center">
  <img src="assets/icons/pi-desk-icon.svg" alt="Pi-Desk Logo" width="96" height="96" />
</p>

<h1 align="center">Pi-Desk</h1>

Pi-Desk is an open-source, local-first management suite for Raspberry Pi and Linux servers. It combines a shared Rust core (`pidesk-core`) and UniFFI bindings with native apps for macOS (SwiftUI and `MenuBarExtra`) and Android (Jetpack Compose Material 3).

> **Public Beta (`v0.1.0-beta.1`)**: Pi-Desk is in active beta. Pre-built macOS, Android, and Pi-Agent artifacts are available under [GitHub Releases](https://github.com/alxndrbauer/pi-desk/releases). See [CHANGELOG.md](CHANGELOG.md) for release notes.

## Features

### Core and Agentless SSH
- Live system telemetry with total and per-core CPU load, load averages, RAM/Swap, disk usage, auto-scaled network I/O, SoC temperature, and Raspberry Pi `vcgencmd get_throttled` decoding.
- Filterable and sortable process list with `SIGTERM` and `SIGKILL` confirmation.
- Docker container stats (CPU, RAM with limits, Net I/O, Block I/O, PIDs), health/restart/OOM badges, Start/Stop/Restart actions, on-demand `docker inspect` details with masked env vars, and live `docker logs -f` streaming.
- `systemd` service manager with status filters (`Active`, `Failed`, `Inactive`), Start/Stop/Restart/Reload/Enable/Disable via on-demand `sudo`, and a `journalctl` log viewer.
- Interactive `xterm-256color` SSH PTY shell over `russh` with quick Pi command chips.
- Remote SFTP/SSH file browser to inspect directories, edit text files, upload or download files, create folders, and delete entries.
- Visual 40-pin (2x20) Raspberry Pi GPIO header inspector and control (`pinctrl` / `raspi-gpio`) for `HIGH`, `LOW`, `IN`, and `OUT` states.
- LAN auto-discovery via mDNS/Bonjour and port-22 scanning deduplicated by IPv4, opt-in `~/.ssh/config` import with `Host *` inheritance, `IdentitiesOnly`-scoped `ssh-agent`, `known_hosts` + strict TOFU verification, and Keychain/Keystore secret storage.
- Encrypted QR/URI host profile transfer between macOS and Android using AES-256-GCM and PBKDF2-HMAC-SHA256 (passwords and keys are never exported).
- Optional Rust Pi-Agent (`pidesk-agent`) daemon for 7-day metric history (`history.jsonl`) and CPU/temperature/RAM threshold alerts.
- Built-in Demo Pi 5 simulator to explore the app without hardware.

## Monorepo Structure

```text
pi-desk/
├── crates/
│   ├── pidesk-domain/   # Shared domain models and errors
│   ├── pidesk-core/     # HostBackend trait, SSH, Demo-Pi, AgentBackend, parsers, crypto export
│   ├── pidesk-ffi/      # UniFFI bindings (Swift and Kotlin)
│   └── pidesk-agent/    # Optional Raspberry Pi telemetry and history daemon
├── apps/
│   ├── macos/           # Native SwiftUI app + MenuBarExtra (SwiftPM)
│   ├── android/         # Native Jetpack Compose Material 3 app (Gradle)
│   ├── linux/           # Planned (v3+)
│   └── ios/             # Planned (v3+)
├── deploy/              # Sample systemd unit and installer for pidesk-agent
├── scripts/             # Build scripts for macOS/Android FFI, icons, and .app bundle
├── website/             # Bilingual GitHub Pages product site
└── docs/                # Architecture and release guides
```

## Quick Start

### Install via Homebrew (macOS)
```bash
brew tap alxndrbauer/tap
brew install --cask --no-quarantine alxndrbauer/tap/pi-desk@beta
```

### 1. Rust Workspace Tests and Lints
```bash
cargo test --workspace --locked
cargo clippy --workspace --all-targets --locked
```

### 2. Build and Run macOS App
```bash
./scripts/build-macos-app.sh --dev
open "dist/Pi-Desk Dev.app"
```
`--dev` builds `Pi-Desk Dev.app` (`dev.pidesk.app.dev`) with separate hosts, Keychain entries, and defaults so local tests never touch an installed release build.

### 3. Build Android App
```bash
cd apps/android
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew testGithubDebugUnitTest assembleGithubDebug
```
Debug builds use `dev.pidesk.app.debug` (`Pi-Desk Dev`) and install alongside the release APK. See [`scripts/build-android-ffi.sh`](scripts/build-android-ffi.sh) for building native Rust `.so` libraries for Android.

### 4. Run Optional Pi-Agent (on Raspberry Pi or `--demo`)
```bash
PIDESK_AGENT_TOKEN="change-me-to-a-long-random-token" \
  cargo run -p pidesk-agent -- --demo --bind 127.0.0.1:9443
```
See [`deploy/pidesk-agent.service`](deploy/pidesk-agent.service) and [`deploy/install-pidesk-agent.sh`](deploy/install-pidesk-agent.sh) for `systemd` deployment.

## Security and License

- Security details: [`SECURITY.md`](SECURITY.md)
- Contributing guide: [`CONTRIBUTING.md`](CONTRIBUTING.md)
- License: [`LICENSE`](LICENSE) (MPL-2.0)
