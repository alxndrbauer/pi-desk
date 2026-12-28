use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD};
use base64::Engine;
use pbkdf2::pbkdf2_hmac;
use pidesk_domain::{HostProfile, PiDeskError};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::Sha256;

const EXPORT_VERSION: u8 = 1;
const PBKDF2_ITERATIONS: u32 = 210_000;
const MIN_PASSPHRASE_LEN: usize = 8;

#[derive(Debug, Serialize, Deserialize)]
struct PlainExportPayload {
    version: u8,
    hosts: Vec<HostProfile>,
}

#[derive(Debug, Serialize, Deserialize)]
struct EncryptedEnvelope {
    v: u8,
    iter: u32,
    salt: String,
    nonce: String,
    ct: String,
}

/// Encrypts host profiles (without secrets) into a `pidesk://import?v=1&data=...` URI
/// using PBKDF2-HMAC-SHA256 (210,000 iterations) + AES-256-GCM.
pub fn export_hosts_encrypted(hosts: &[HostProfile], passphrase: &str) -> Result<String, PiDeskError> {
    if passphrase.chars().count() < MIN_PASSPHRASE_LEN {
        return Err(PiDeskError::InvalidInput(format!(
            "Passphrase must be at least {MIN_PASSPHRASE_LEN} characters"
        )));
    }

    let payload = PlainExportPayload {
        version: EXPORT_VERSION,
        hosts: hosts.to_vec(),
    };
    let plaintext = serde_json::to_vec(&payload)
        .map_err(|e| PiDeskError::ParseError(format!("Failed to serialize export: {e}")))?;

    let mut salt = [0_u8; 16];
    let mut nonce_bytes = [0_u8; 12];
    let mut rng = rand::thread_rng();
    rng.fill_bytes(&mut salt);
    rng.fill_bytes(&mut nonce_bytes);

    let mut key = [0_u8; 32];
    pbkdf2_hmac::<Sha256>(passphrase.as_bytes(), &salt, PBKDF2_ITERATIONS, &mut key);

    let cipher = Aes256Gcm::new_from_slice(&key)
        .map_err(|e| PiDeskError::InvalidInput(format!("Cipher init error: {e}")))?;
    let ciphertext = cipher
        .encrypt(Nonce::from_slice(&nonce_bytes), plaintext.as_ref())
        .map_err(|e| PiDeskError::InvalidInput(format!("Encryption failed: {e}")))?;

    let envelope = EncryptedEnvelope {
        v: EXPORT_VERSION,
        iter: PBKDF2_ITERATIONS,
        salt: STANDARD.encode(salt),
        nonce: STANDARD.encode(nonce_bytes),
        ct: STANDARD.encode(ciphertext),
    };
    let envelope_json = serde_json::to_vec(&envelope)
        .map_err(|e| PiDeskError::ParseError(format!("Envelope serialize error: {e}")))?;
    let encoded = URL_SAFE_NO_PAD.encode(envelope_json);
    Ok(format!("pidesk://import?v=1&data={encoded}"))
}

/// Decrypts a `pidesk://import?v=1&data=...` URI (or raw base64url envelope) with `passphrase`.
pub fn import_hosts_encrypted(
    uri_or_b64: &str,
    passphrase: &str,
) -> Result<Vec<HostProfile>, PiDeskError> {
    if passphrase.is_empty() {
        return Err(PiDeskError::InvalidInput("Passphrase required".into()));
    }

    let trimmed = uri_or_b64.trim();
    let b64_data = if let Some(query) = trimmed.strip_prefix("pidesk://import?") {
        query
            .split('&')
            .find_map(|kv| kv.strip_prefix("data="))
            .ok_or_else(|| PiDeskError::InvalidInput("Missing data parameter in import URI".into()))?
    } else {
        trimmed
    };

    let envelope_bytes = URL_SAFE_NO_PAD
        .decode(b64_data)
        .map_err(|e| PiDeskError::ParseError(format!("Invalid base64url payload: {e}")))?;
    let envelope: EncryptedEnvelope = serde_json::from_slice(&envelope_bytes)
        .map_err(|e| PiDeskError::ParseError(format!("Invalid export envelope: {e}")))?;

    if envelope.v != EXPORT_VERSION {
        return Err(PiDeskError::InvalidInput(format!(
            "Unsupported export version {}",
            envelope.v
        )));
    }
    if envelope.iter < 100_000 || envelope.iter > 2_000_000 {
        return Err(PiDeskError::InvalidInput(
            "Invalid PBKDF2 iteration count".into(),
        ));
    }

    let salt = STANDARD
        .decode(&envelope.salt)
        .map_err(|e| PiDeskError::ParseError(format!("Invalid salt: {e}")))?;
    let nonce_bytes = STANDARD
        .decode(&envelope.nonce)
        .map_err(|e| PiDeskError::ParseError(format!("Invalid nonce: {e}")))?;
    let ciphertext = STANDARD
        .decode(&envelope.ct)
        .map_err(|e| PiDeskError::ParseError(format!("Invalid ciphertext: {e}")))?;

    if salt.len() < 16 {
        return Err(PiDeskError::InvalidInput("Invalid salt length".into()));
    }
    if nonce_bytes.len() != 12 {
        return Err(PiDeskError::InvalidInput("Invalid AES-GCM nonce length".into()));
    }

    let mut key = [0_u8; 32];
    pbkdf2_hmac::<Sha256>(passphrase.as_bytes(), &salt, envelope.iter, &mut key);

    let cipher = Aes256Gcm::new_from_slice(&key)
        .map_err(|e| PiDeskError::InvalidInput(format!("Cipher init error: {e}")))?;
    let plaintext = cipher
        .decrypt(Nonce::from_slice(&nonce_bytes), ciphertext.as_ref())
        .map_err(|_| {
            PiDeskError::AuthenticationFailed("Wrong passphrase or corrupted export data".into())
        })?;

    let payload: PlainExportPayload = serde_json::from_slice(&plaintext)
        .map_err(|e| PiDeskError::ParseError(format!("Invalid decrypted payload: {e}")))?;

    Ok(payload.hosts)
}

#[cfg(test)]
mod tests {
    use super::*;
    use pidesk_domain::{AuthMethod, ConnectionMode};

    fn sample_hosts() -> Vec<HostProfile> {
        vec![HostProfile {
            id: "pi-home".into(),
            name: "Homelab Pi 5".into(),
            hostname: "192.0.2.42".into(),
            port: 22,
            username: "piuser".into(),
            mode: ConnectionMode::Ssh,
            auth_method: AuthMethod::SshKey {
                key_path: Some("~/.ssh/id_ed25519".into()),
                has_passphrase: false,
            },
            save_sudo_password: false,
        }]
    }

    #[test]
    fn roundtrips_encrypted_export_and_rejects_bad_inputs() {
        let hosts = sample_hosts();
        assert!(export_hosts_encrypted(&hosts, "short").is_err());

        let uri = export_hosts_encrypted(&hosts, "correct-horse-battery").unwrap();
        assert!(uri.starts_with("pidesk://import?v=1&data="));

        let imported = import_hosts_encrypted(&uri, "correct-horse-battery").unwrap();
        assert_eq!(imported, hosts);

        // Wrong passphrase must fail
        assert!(import_hosts_encrypted(&uri, "wrong-passphrase").is_err());

        // Tampered payload must fail
        let mut tampered = uri.clone();
        let last = tampered.pop().unwrap();
        tampered.push(if last == 'A' { 'B' } else { 'A' });
        assert!(import_hosts_encrypted(&tampered, "correct-horse-battery").is_err());
    }
}
