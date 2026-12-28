<p align="center">
  <img src="assets/icons/pi-desk-icon.svg" alt="Pi-Desk Logo" width="96" height="96" />
</p>

<h1 align="center">Pi-Desk</h1>

**Pi-Desk** is an open-source, local-first, cross-platform native management suite for Raspberry Pi and Linux servers — powered by a shared **Rust core** (`pidesk-core`), **UniFFI**, and native UIs for **macOS** (SwiftUI + `MenuBarExtra`) and **Android** (Jetpack Compose Material 3).

## Features

### Core & Agentless SSH
- **Live System Telemetry**: Total & per-core CPU, load averages, RAM/Swap, disk usage, auto-scaled network I/O, SoC temperature, and Raspberry Pi `vcgencmd get_throttled` decoding.
- **Process Manager**: Filterable, sortable process list with `SIGTERM` / `SIGKILL` confirmation.
- **Docker & Logs**: Live container stats (CPU, RAM + limit, Net I/O, Block I/O, PIDs), health/restart/OOM badges, Start/Stop/Restart, on-demand `docker inspect` details (masked env vars, mounts, networks, ports), and live `docker logs -f` streaming.
- **`systemd` Service Manager**: Filterable unit list (`Active`, `Failed`, `Inactive`), Start/Stop/Restart/Reload/Enable/Disable with on-demand `sudo`, and `journalctl` log viewer.
- **Interactive SSH Terminal**: Real `xterm-256color` PTY shell over `russh` with quick Pi command chips.
- **Remote File Browser (SFTP/SSH)**: Browse directories, preview/edit text files, upload/download, create folders, and delete entries.
- **40-Pin GPIO Inspector & Control**: Visual 2×20 Raspberry Pi header layout (`pinctrl` / `raspi-gpio`) with `HIGH`/`LOW`/`IN`/`OUT` pin control.
- **LAN Auto-Discovery & SSH Config**: mDNS/Bonjour + active port-22 LAN scanner deduplicated by IPv4, opt-in `~/.ssh/config` import (with `Host *` inheritance), `IdentitiesOnly`-scoped `ssh-agent`, `known_hosts` + strict TOFU verification, and Keychain/Keystore secret storage.
- **Encrypted Host Transfer**: AES-256-GCM + PBKDF2-HMAC-SHA256 QR/URI host profile export & import between macOS and Android (zero secrets exported).
- **Optional Rust Pi-Agent (`pidesk-agent`)**: Lightweight daemon storing persistent 7-day metric history (`history.jsonl`) and evaluating CPU/temperature/RAM threshold alerts.
- **Built-in Demo Pi 5 Simulator**: Test every feature without hardware.

## Monorepo Structure

```text
pi-desk/
├── crates/
│   ├── pidesk-domain/   # Shared domain models & errors
│   ├── pidesk-core/     # HostBackend trait, SSH, Demo-Pi, AgentBackend, parsers, crypto export
│   ├── pidesk-ffi/      # UniFFI bindings (Swift & Kotlin)
│   └── pidesk-agent/    # Optional Raspberry Pi telemetry & history daemon
├── apps/
│   ├── macos/           # Native SwiftUI app + MenuBarExtra (SwiftPM)
│   ├── android/         # Native Jetpack Compose Material 3 app (Gradle)
│   ├── linux/           # Planned (v3+)
│   └── ios/             # Planned (v3+)
├── deploy/              # Sample hardened systemd unit for pidesk-agent
├── scripts/             # Build scripts for macOS/Android FFI & .app bundle
├── website/             # Bilingual GitHub Pages product landing page
└── docs/                # Architecture documentation
```

## Quick Start

### 1. Rust Workspace Tests & Lints
```bash
cargo test --workspace
cargo clippy --workspace --all-targets
```

### 2. Build & Run macOS App
```bash
./scripts/build-macos-app.sh
open dist/Pi-Desk.app
```

### 3. Build Android App
```bash
cd apps/android
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew testDebugUnitTest assembleDebug
```
For wiring live Rust FFI into Android, see [`scripts/build-android-ffi.sh`](scripts/build-android-ffi.sh).

### 4. Run Optional Pi-Agent (on Raspberry Pi or `--demo`)
```bash
PIDESK_AGENT_TOKEN="change-me-to-a-long-random-token" \
  cargo run -p pidesk-agent -- --demo --bind 127.0.0.1:9443
```
See [`deploy/pidesk-agent.service`](deploy/pidesk-agent.service) for a hardened `systemd` deployment template.

## Security & License

- Security details: [`SECURITY.md`](SECURITY.md)
- Contributing guide: [`CONTRIBUTING.md`](CONTRIBUTING.md)
- License: [`LICENSE`](LICENSE) (MPL-2.0)
