package dev.pidesk.app

import dev.pidesk.app.data.MdnsDiscoveryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class MdnsDiscoveryTest {
    @Test
    fun stripsAvahiMacBracketSuffix() {
        assertEquals(
            "raspberrypi",
            MdnsDiscoveryManager.normalizeServiceDisplayName("raspberrypi [b8:27:eb:12:34:56]")
        )
        assertEquals(
            "pi5-homelab",
            MdnsDiscoveryManager.normalizeServiceDisplayName("  pi5-homelab  ")
        )
    }

    @Test
    fun prefersWifiOverVpnInterfaces() {
        val vpnTun = InetAddress.getByName("10.8.0.2") as Inet4Address
        val wireGuard = InetAddress.getByName("100.64.0.1") as Inet4Address
        val wifiLan = InetAddress.getByName("192.168.178.50") as Inet4Address
        val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
        val linkLocal = InetAddress.getByName("169.254.10.20") as Inet4Address

        val selected = MdnsDiscoveryManager.selectLanIpv4(
            listOf(
                "tun0" to vpnTun,
                "wg0" to wireGuard,
                "lo" to loopback,
                "wlan0" to linkLocal,
                "wlan0" to wifiLan
            )
        )
        assertEquals("192.168.178.50", selected?.hostAddress)
        assertNull(MdnsDiscoveryManager.selectLanIpv4(listOf("tun0" to vpnTun, "wg0" to wireGuard)))
    }

    @Test
    fun usesSshPortOnlyForSshServices() {
        assertEquals(22, MdnsDiscoveryManager.sshPortForService("_workstation._tcp.", 9))
        assertEquals(22, MdnsDiscoveryManager.sshPortForService("_smb._tcp.", 445))
        assertEquals(2222, MdnsDiscoveryManager.sshPortForService("_ssh._tcp.", 2222))
        assertEquals(2200, MdnsDiscoveryManager.sshPortForService("_sftp-ssh._tcp.", 2200))
    }
}
