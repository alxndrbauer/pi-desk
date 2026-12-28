# Security Policy

## Security Model

Pi-Desk is designed as a **local-first** management tool with zero cloud relay, zero telemetry, and strict separation between host profiles and secrets.

### 1. SSH Transport & Host-Key Verification
- **TOFU & `~/.ssh/known_hosts`**: Connections verify server host keys against `~/.ssh/known_hosts` and/or per-host fingerprints stored in macOS Keychain / Android Keystore. Unexpected key changes abort the handshake and surface a `HostKeyChanged` warning.
- **`IdentitiesOnly`-Scoped `ssh-agent`**: When an explicit `IdentityFile` is configured, Pi-Desk only offers that matching public key to the server via `SSH_AUTH_SOCK` instead of probing unrelated keys in the user's agent.
- **Opt-In `~/.ssh/config`**: Pi-Desk asks for explicit user consent before reading or importing hosts from `~/.ssh/config`.

### 2. Credential Storage
- Passwords, SSH key passphrases, optional `sudo` passwords, and Pi-Agent Bearer tokens are stored **only** in **macOS Keychain** or **Android Keystore** (AES-GCM hardware-backed where available).
- `hosts.json` / `SharedPreferences` never store secrets.

### 3. Encrypted Host Profile Export (`pidesk://import`)
- Uses **PBKDF2-HMAC-SHA256** (210,000 iterations, random 16-byte salt) + **AES-256-GCM** (random 12-byte nonce).
- Minimum passphrase length: 8 characters.
- Only host metadata (`name`, `hostname`, `port`, `username`, `mode`) is exported — **passwords and private keys are never included**.

### 4. Remote Operations & GPIO Safety
- `systemd` unit names are validated against a strict allowlist (`[A-Za-z0-9._-@:]`).
- Remote paths reject NUL bytes, and `delete_path` blocks `/`, `.`, `..`, and `~`.
- GPIO mutations validate `bcm_gpio <= 27` and never touch power/ground pins.
- `docker inspect` masks sensitive environment variables (`SECRET`, `PASS`, `TOKEN`, `KEY`, `AUTH`, `CREDENTIAL`, `DSN`, `PRIVATE`).

### 5. Optional Pi-Agent (`pidesk-agent`)
- Binds to `127.0.0.1:9443` by default. If exposed over a LAN (`--bind 0.0.0.0:9443`), run behind a TLS reverse proxy (e.g., Caddy/Nginx) or a WireGuard/Tailscale tunnel.
- Enforces constant-time Bearer token verification on all `/api/v1/*` routes except `/api/v1/health`.

## Reporting a Vulnerability

Please report security vulnerabilities privately via GitHub Security Advisories (or directly to the repository maintainers) rather than opening a public issue. Include reproduction steps, affected version/commit, and impact assessment.
