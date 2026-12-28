# Pi-Desk Architecture

## 1. Hybrid `HostBackend` Model

Pi-Desk separates UI, UniFFI bindings, domain models, and transport behind a single async trait in `pidesk-core`:

- `SshBackend` (`crates/pidesk-core/src/backends/ssh.rs`): Agentless SSH over `russh`. Handles batched telemetry (`METRICS_PROBE_CMD`), processes, Docker stats/live logs/`inspect`, `systemd` + `journalctl`, an interactive `xterm-256color` PTY shell, remote file operations, and 40-pin GPIO via `pinctrl` or `raspi-gpio`.
- `DemoPiBackend` (`crates/pidesk-core/src/backends/mock.rs`): Built-in Raspberry Pi 5 simulator for testing all features without hardware.
- `AgentBackend` (`crates/pidesk-core/src/backends/agent.rs`): Connects to the optional Rust `pidesk-agent` daemon (`crates/pidesk-agent`) over HTTP/1.1 with constant-time Bearer token auth. Adds persistent 7-day metric history (`history.jsonl`) and threshold alerts (`AlertEvent`).

## 2. Security and Credentials

- Passwords, SSH key passphrases, optional `sudo` passwords, and Pi-Agent Bearer tokens stay in macOS Keychain or Android Keystore.
- SSH connections verify `~/.ssh/known_hosts` and per-host TOFU fingerprints (`HostKeyStatus::Unknown` or `Changed`), scope `ssh-agent` (`SSH_AUTH_SOCK`) to the configured `IdentityFile`, and ask permission before reading `~/.ssh/config`.
- Encrypted QR host transfer (`crates/pidesk-core/src/export.rs` and `HostExportCrypto.kt`) uses PBKDF2-HMAC-SHA256 (210,000 iterations) and AES-256-GCM over `pidesk://import?v=1&data=...` without exporting secrets.

## 3. Planned (v3+)

Native Linux (`apps/linux`) and iOS (`apps/ios`) apps sharing `pidesk-core` and `pidesk-ffi`.
