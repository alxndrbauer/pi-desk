package dev.pidesk.app.data

import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.HostProfile
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object HostExportCrypto {
    private const val EXPORT_VERSION = 1
    private const val ITERATIONS = 210_000

    fun exportHostsUri(hosts: List<HostProfile>, passphrase: String): String {
        require(passphrase.length >= 8) { "Passphrase must be at least 8 characters" }
        val exportable = hosts.filter { it.mode != ConnectionMode.DEMO }
        val hostsArray = JSONArray()
        exportable.forEach { h ->
            val modeName = when (h.mode) {
                ConnectionMode.SSH -> "Ssh"
                ConnectionMode.AGENT -> "Agent"
                ConnectionMode.DEMO -> "Demo"
            }
            val authValue: Any = when (h.authKind) {
                AuthKind.SSH_KEY -> JSONObject().put(
                    "SshKey",
                    JSONObject()
                        .put("key_path", JSONObject.NULL)
                        .put("has_passphrase", false)
                )
                AuthKind.PASSWORD -> "Password"
            }
            hostsArray.put(
                JSONObject().apply {
                    put("id", h.id)
                    put("name", h.name)
                    put("hostname", h.hostname)
                    put("port", h.port)
                    put("username", h.username)
                    put("mode", modeName)
                    put("auth_method", authValue)
                    put("save_sudo_password", h.saveSudoPassword)
                }
            )
        }
        val payloadObj = JSONObject().apply {
            put("version", EXPORT_VERSION)
            put("hosts", hostsArray)
        }
        val plaintext = payloadObj.toString().toByteArray(Charsets.UTF_8)

        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val nonce = ByteArray(12).also { rng.nextBytes(it) }

        val key = deriveKey(passphrase, salt, ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val ct = cipher.doFinal(plaintext)

        val b64 = Base64.getEncoder()
        val envelopeJson = JSONObject().apply {
            put("v", EXPORT_VERSION)
            put("iter", ITERATIONS)
            put("salt", b64.encodeToString(salt))
            put("nonce", b64.encodeToString(nonce))
            put("ct", b64.encodeToString(ct))
        }.toString()
        val b64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(envelopeJson.toByteArray(Charsets.UTF_8))
        return "pidesk://import?v=1&data=$b64Url"
    }

    fun importHostsUri(uriOrB64: String, passphrase: String): List<HostProfile> {
        require(passphrase.isNotEmpty()) { "Passphrase required" }
        val trimmed = uriOrB64.trim()
        val b64Data = if (trimmed.startsWith("pidesk://import?")) {
            trimmed.removePrefix("pidesk://import?")
                .split('&')
                .firstNotNullOfOrNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 && it[0] == "data" }?.get(1) }
                ?: error("Missing data parameter")
        } else {
            trimmed
        }

        val envelopeJson = String(Base64.getUrlDecoder().decode(b64Data), Charsets.UTF_8)
        val envelope = JSONObject(envelopeJson)
        val v = envelope.optInt("v", -1)
        val iter = envelope.optInt("iter", -1)
        val saltB64 = envelope.optString("salt", "").takeIf { it.isNotEmpty() } ?: error("Missing salt")
        val nonceB64 = envelope.optString("nonce", "").takeIf { it.isNotEmpty() } ?: error("Missing nonce")
        val ctB64 = envelope.optString("ct", "").takeIf { it.isNotEmpty() } ?: error("Missing ct")

        require(v == EXPORT_VERSION) { "Unsupported export version $v" }
        require(iter in 100_000..2_000_000) { "Invalid PBKDF2 iteration count" }

        val b64 = Base64.getDecoder()
        val salt = b64.decode(saltB64)
        val nonce = b64.decode(nonceB64)
        val ct = b64.decode(ctB64)
        require(salt.size >= 16) { "Invalid salt length" }
        require(nonce.size == 12) { "Invalid nonce length" }

        val key = deriveKey(passphrase, salt, iter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val plaintext = String(cipher.doFinal(ct), Charsets.UTF_8)

        return parseHostObjects(plaintext)
    }

    private fun parseHostObjects(json: String): List<HostProfile> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("hosts") ?: return emptyList()
        val result = mutableListOf<HostProfile>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val hostname = obj.optString("hostname", "").takeIf { it.isNotEmpty() } ?: continue
            val name = obj.optString("name", "").ifEmpty { hostname }
            val rawPort = obj.optInt("port", 22)
            val port = if (rawPort in 1..65535) rawPort else 22
            val username = obj.optString("username", "").ifEmpty { "pi" }
            val mode = when (obj.optString("mode", "Ssh")) {
                "Agent", "AGENT" -> ConnectionMode.AGENT
                "Demo", "DEMO" -> ConnectionMode.DEMO
                else -> ConnectionMode.SSH
            }
            val authKind = if (obj.opt("auth_method") == "Password") AuthKind.PASSWORD else AuthKind.SSH_KEY
            result += HostProfile(
                id = UUID.randomUUID().toString(),
                name = name,
                hostname = hostname,
                port = port,
                username = username,
                mode = mode,
                authKind = authKind,
                saveSudoPassword = false
            )
        }
        return result
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            val secret = factory.generateSecret(spec).encoded
            SecretKeySpec(secret, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
