# Security Policy

## Security Model

Pi-Desk works local-first without cloud relays or telemetry. Host profiles and secrets are stored separately.

### 1. SSH Transport and Host-Key Verification
- Server host keys are checked against `~/.ssh/known_hosts` and per-host fingerprints stored in macOS Keychain or Android Keystore (TOFU). Unexpected key changes abort the handshake and show a `HostKeyChanged` warning.
- When a host configures an explicit `IdentityFile`, Pi-Desk only offers that matching public key through `SSH_AUTH_SOCK` (`IdentitiesOnly` behavior) instead of trying unrelated keys from `ssh-agent`.
- Pi-Desk asks for explicit user consent before reading or importing hosts from `~/.ssh/config`.

### 2. Credential Storage
- Passwords, SSH key passphrases, optional `sudo` passwords, and Pi-Agent Bearer tokens live only in macOS Keychain or Android Keystore (hardware-backed AES-GCM where supported).
- `hosts.json` and Android `SharedPreferences` never store secrets.

### 3. Encrypted Host Profile Export (`pidesk://import`)
- Uses PBKDF2-HMAC-SHA256 (210,000 iterations, random 16-byte salt) and AES-256-GCM (random 12-byte nonce).
- Requires a passphrase of at least 8 characters.
- Only host metadata (`name`, `hostname`, `port`, `username`, `mode`) is exported. Passwords and private keys are never included.

### 4. Remote Operations and GPIO Safety
- `systemd` unit names are validated against a strict allowlist (`[A-Za-z0-9._-@:]`).
- Remote paths reject NUL bytes, and `delete_path` blocks `/`, `.`, `..`, and `~`.
- GPIO mutations validate `bcm_gpio <= 27` and never touch power or ground pins.
- `docker inspect` masks sensitive environment variables (`SECRET`, `PASS`, `TOKEN`, `KEY`, `AUTH`, `CREDENTIAL`, `DSN`, `PRIVATE`).

### 5. Optional Pi-Agent (`pidesk-agent`)
- Binds to `127.0.0.1:9443` by default. If you expose it over a LAN (`--bind 0.0.0.0:9443`), place it behind a TLS reverse proxy (such as Caddy or Nginx) or a WireGuard/Tailscale tunnel.
- Enforces constant-time Bearer token checks on all `/api/v1/*` routes except `/api/v1/health`.

## Reporting a Vulnerability

Please report security issues privately through GitHub Security Advisories instead of opening a public issue. Include reproduction steps, the affected version or commit, and the expected impact.
