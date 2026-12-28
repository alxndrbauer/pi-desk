# Pi-Desk Architecture

## 1. Hybrid `HostBackend` Model (`SshBackend` · `DemoPiBackend` · `AgentBackend`)

Pi-Desk separates UI, UniFFI, domain models, and transport/probing behind a single async trait in `pidesk-core`:

- **`SshBackend`** (`crates/pidesk-core/src/backends/ssh.rs`): Agentless SSH over `russh`, supporting batched telemetry (`METRICS_PROBE_CMD`), processes, Docker + live logs + `inspect`, `systemd` + `journalctl`, interactive `xterm-256color` PTY terminal, remote file operations, and 40-pin GPIO via `pinctrl`/`raspi-gpio`.
- **`DemoPiBackend`** (`crates/pidesk-core/src/backends/mock.rs`): Built-in live Raspberry Pi 5 simulator covering every v1 and v2 capability without hardware.
- **`AgentBackend`** (`crates/pidesk-core/src/backends/agent.rs`): Connects to the optional Rust `pidesk-agent` daemon (`crates/pidesk-agent`) over HTTP/1.1 with constant-time Bearer token auth, unlocking persistent 7-day metric history (`history.jsonl`) and threshold alerts (`AlertEvent`).

## 2. Security & Credentials

- **Credential Storage**: Passwords, SSH key passphrases, optional `sudo` passwords, and Pi-Agent Bearer tokens live exclusively in **macOS Keychain** or **Android Keystore**.
- **SSH Trust & Scoping**: Checks `~/.ssh/known_hosts` and per-host TOFU fingerprints (`HostKeyStatus::Unknown` / `Changed`), uses `IdentitiesOnly`-scoped `ssh-agent` (`SSH_AUTH_SOCK`), and asks explicit user permission before reading `~/.ssh/config`.
- **Encrypted QR Host Transfer** (`crates/pidesk-core/src/export.rs` + `HostExportCrypto.kt`): PBKDF2-HMAC-SHA256 (210,000 iterations) + AES-256-GCM over `pidesk://import?v=1&data=...` without exporting secrets.

## 3. Planned (v3+)

- Native **Linux** (`apps/linux`) and **iOS** (`apps/ios`) apps sharing `pidesk-core` / `pidesk-ffi`.
