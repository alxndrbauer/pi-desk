package dev.pidesk.app

import dev.pidesk.app.data.HostExportCrypto
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.HostProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostExportCryptoTest {
    @Test
    fun roundtripsEncryptedHostsAndRejectsWrongPassphrase() {
        val hosts = listOf(
            HostProfile(
                id = "pi-home",
                name = "Homelab Pi 5",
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
        assertEquals("Homelab Pi 5", imported[0].name)
        assertEquals("192.0.2.42", imported[0].hostname)

        var failed = false
        try {
            HostExportCrypto.importHostsUri(uri, "wrong-passphrase")
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed)
    }
}
