package dev.pidesk.app.data

import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.HostProfile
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
        val hostsJson = exportable.joinToString(",") { h ->
            buildString {
                append('{')
                append("\"id\":\"").append(escapeJson(h.id)).append("\",")
                append("\"name\":\"").append(escapeJson(h.name)).append("\",")
                append("\"hostname\":\"").append(escapeJson(h.hostname)).append("\",")
                append("\"port\":").append(h.port).append(',')
                append("\"username\":\"").append(escapeJson(h.username)).append("\",")
                val modeName = when (h.mode) {
                    ConnectionMode.SSH -> "Ssh"
                    ConnectionMode.AGENT -> "Agent"
                    ConnectionMode.DEMO -> "Demo"
                }
                val authName = when (h.authKind) {
                    AuthKind.SSH_KEY -> "\"SshKey\""
                    AuthKind.PASSWORD -> "\"Password\""
                }
                append("\"mode\":\"").append(modeName).append("\",")
                append("\"auth_method\":").append(authName).append(',')
                append("\"save_sudo_password\":").append(h.saveSudoPassword)
                append('}')
            }
        }
        val plaintext = """{"version":$EXPORT_VERSION,"hosts":[$hostsJson]}""".toByteArray(Charsets.UTF_8)

        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val nonce = ByteArray(12).also { rng.nextBytes(it) }

        val key = deriveKey(passphrase, salt, ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val ct = cipher.doFinal(plaintext)

        val b64 = Base64.getEncoder()
        val envelopeJson = buildString {
            append('{')
            append("\"v\":").append(EXPORT_VERSION).append(',')
            append("\"iter\":").append(ITERATIONS).append(',')
            append("\"salt\":\"").append(b64.encodeToString(salt)).append("\",")
            append("\"nonce\":\"").append(b64.encodeToString(nonce)).append("\",")
            append("\"ct\":\"").append(b64.encodeToString(ct)).append('"')
            append('}')
        }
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
        val v = extractIntField(envelopeJson, "v") ?: error("Missing version")
        val iter = extractIntField(envelopeJson, "iter") ?: error("Missing iter")
        val saltB64 = extractStringField(envelopeJson, "salt") ?: error("Missing salt")
        val nonceB64 = extractStringField(envelopeJson, "nonce") ?: error("Missing nonce")
        val ctB64 = extractStringField(envelopeJson, "ct") ?: error("Missing ct")

        require(v == EXPORT_VERSION) { "Unsupported export version $v" }
        require(iter in 100_000..2_000_000) { "Invalid PBKDF2 iteration count" }

        val b64 = Base64.getDecoder()
        val salt = b64.decode(saltB64)
        val nonce = b64.decode(nonceB64)
        val ct = b64.decode(ctB64)
        require(nonce.size == 12) { "Invalid nonce length" }

        val key = deriveKey(passphrase, salt, iter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val plaintext = String(cipher.doFinal(ct), Charsets.UTF_8)

        return parseHostObjects(plaintext)
    }

    private fun parseHostObjects(json: String): List<HostProfile> {
        val hostsStart = json.indexOf("\"hosts\"")
        if (hostsStart < 0) return emptyList()
        val arrStart = json.indexOf('[', hostsStart)
        val arrEnd = json.lastIndexOf(']')
        if (arrStart < 0 || arrEnd <= arrStart) return emptyList()
        val body = json.substring(arrStart + 1, arrEnd)

        val objects = mutableListOf<String>()
        var depth = 0
        var inQuotes = false
        var escaped = false
        var objStart = -1
        for (i in body.indices) {
            val ch = body[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inQuotes) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inQuotes = !inQuotes
                continue
            }
            if (!inQuotes) {
                if (ch == '{') {
                    if (depth == 0) objStart = i
                    depth++
                } else if (ch == '}') {
                    depth--
                    if (depth == 0 && objStart >= 0) {
                        objects += body.substring(objStart, i + 1)
                        objStart = -1
                    }
                }
            }
        }

        return objects.mapNotNull { obj ->
            val hostname = extractStringField(obj, "hostname") ?: return@mapNotNull null
            val name = extractStringField(obj, "name") ?: hostname
            val port = extractIntField(obj, "port") ?: 22
            val username = extractStringField(obj, "username") ?: "pi"
            val mode = when (extractStringField(obj, "mode")) {
                "Agent", "AGENT" -> ConnectionMode.AGENT
                "Demo", "DEMO" -> ConnectionMode.DEMO
                else -> ConnectionMode.SSH
            }
            val authKind = if (obj.contains("\"Password\"")) AuthKind.PASSWORD else AuthKind.SSH_KEY
            HostProfile(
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
    }

    private fun extractStringField(json: String, key: String): String? {
        val regex = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""")
        val raw = regex.find(json)?.groupValues?.get(1) ?: return null
        return raw
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .replace("\\/", "/")
            .replace("\\\\", "\\")
    }

    private fun extractIntField(json: String, key: String): Int? {
        val regex = Regex(""""$key"\s*:\s*(\d+)""")
        return regex.find(json)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")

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
