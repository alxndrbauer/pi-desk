package dev.pidesk.app

import dev.pidesk.app.data.HostExportCrypto
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.HostProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class HostExportCryptoTest {
    @Test
    fun roundtripsEncryptedHostsAndRejectsWrongPassphrase() {
        val hosts = listOf(
            HostProfile(
                id = "pi-home",
                name = "Homelab \"Pi 5\" \\ {test}",
                hostname = "192.0.2.42",
                port = 22,
                username = "piuser",
                mode = ConnectionMode.SSH,
                authKind = AuthKind.SSH_KEY
            )
        )
        val uri = HostExportCrypto.exportHostsUri(hosts, "correct-horse-battery")
        assertTrue(uri.startsWith("pidesk://import?v=1&data="))

        val imported = HostExportCrypto.importHostsUri(uri, "correct-horse-battery")
        assertEquals(1, imported.size)
        assertEquals("Homelab \"Pi 5\" \\ {test}", imported[0].name)
        assertEquals("192.0.2.42", imported[0].hostname)

        var failed = false
        try {
            HostExportCrypto.importHostsUri(uri, "wrong-passphrase")
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun rejectsShortSaltInEnvelope() {
        val b64 = Base64.getEncoder()
        val shortSalt = b64.encodeToString(ByteArray(8))
        val nonce = b64.encodeToString(ByteArray(12))
        val ct = b64.encodeToString(ByteArray(16))
        val envelope = """{"v":1,"iter":210000,"salt":"$shortSalt","nonce":"$nonce","ct":"$ct"}"""
        val b64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(envelope.toByteArray(Charsets.UTF_8))

        var failed = false
        try {
            HostExportCrypto.importHostsUri("pidesk://import?v=1&data=$b64Url", "correct-horse-battery")
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun exportsSshKeyInRustSerdeFormatAndClampsInvalidPort() {
        val hosts = listOf(
            HostProfile(
                id = "pi-key",
                name = "Key Host",
                hostname = "192.0.2.50",
                port = 99999,
                username = "pi",
                mode = ConnectionMode.SSH,
                authKind = AuthKind.SSH_KEY
            )
        )
        val uri = HostExportCrypto.exportHostsUri(hosts, "correct-horse-battery")
        val imported = HostExportCrypto.importHostsUri(uri, "correct-horse-battery")
        assertEquals(1, imported.size)
        assertEquals(AuthKind.SSH_KEY, imported[0].authKind)
        assertEquals(22, imported[0].port)
    }
}
