# Changelog

All notable changes to Pi-Desk are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project uses [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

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
