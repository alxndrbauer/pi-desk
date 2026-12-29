package dev.pidesk.app

import dev.pidesk.app.data.MdnsDiscoveryManager
import dev.pidesk.app.model.DiscoveredHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.concurrent.thread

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
        assertEquals(2222, MdnsDiscoveryManager.sshPortForService("._ssh._tcp", 2222))
        assertEquals(22, MdnsDiscoveryManager.sshPortForService("._smb._tcp", 445))
        assertEquals(2200, MdnsDiscoveryManager.sshPortForService("_sftp-ssh._tcp.", 2200))
    }

    @Test
    fun parsesRealAvahiMdnsAResponseAndIgnoresIpv6() {
        val hex =
            "0000858000010001000000000b7261737062657272797069056c6f63616c0000018001c00c000100010000000a0004c0a8b22f"
        val packet = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(
            "192.168.178.47",
            MdnsDiscoveryManager.parseMdnsAResponse(packet, packet.size, "raspberrypi.local")
        )
        assertNull(MdnsDiscoveryManager.parseMdnsAResponse(packet, packet.size, "otherhost.local"))
    }

    @Test
    fun queriesMdnsIpv4OverUdpSkippingAaaa() {
        val query = MdnsDiscoveryManager.buildMdnsAQuery("raspberrypi.local")
        assertTrue(query.size > 16)

        val serverSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val port = serverSocket.localPort
        val serverThread = thread {
            serverSocket.use { sock ->
                val reqBuf = ByteArray(512)
                val reqPkt = DatagramPacket(reqBuf, reqBuf.size)
                sock.receive(reqPkt)

                // Reply with AAAA record first and A record (192.168.178.47) second.
                val out = ByteArrayOutputStream()
                // Header: ID=0, Flags=0x8400, QDCOUNT=0, ANCOUNT=2, NSCOUNT=0, ARCOUNT=0
                out.write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 2, 0, 0, 0, 0))
                val nameWire = byteArrayOf(11) + "raspberrypi".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0)
                // RR1: AAAA (type 28)
                out.write(nameWire)
                out.write(byteArrayOf(0, 28, 0, 1, 0, 0, 0, 60, 0, 16))
                out.write(ByteArray(16) { 0xfe.toByte() })
                // RR2: A (type 1) -> 192.168.178.47
                out.write(nameWire)
                out.write(byteArrayOf(0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 192.toByte(), 168.toByte(), 178.toByte(), 47))
                val reply = out.toByteArray()
                sock.send(DatagramPacket(reply, reply.size, reqPkt.address, reqPkt.port))
            }
        }

        val resolved = MdnsDiscoveryManager.queryMdnsIpv4OverUdp(
            hostname = "raspberrypi.local",
            bindAddress = InetAddress.getByName("127.0.0.1") as Inet4Address,
            targetHost = "127.0.0.1",
            targetPort = port,
            timeoutMs = 1500
        )
        serverThread.join(2000)
        assertEquals("192.168.178.47", resolved)
    }

    @Test
    fun preservesCustomSshPortAcrossMultipleServicesAndPartialLoss() {
        val hostKey = "raspberrypi.local"
        val services = linkedMapOf(
            (hostKey to "_ssh._tcp.") to DiscoveredHost("raspberrypi", hostKey, 2222, "_ssh._tcp."),
            (hostKey to "_workstation._tcp.") to DiscoveredHost("raspberrypi", hostKey, 22, "_workstation._tcp.")
        )
        val ips = mapOf(hostKey to "192.168.178.47")

        val merged = MdnsDiscoveryManager.mergeDiscoveredHosts(services, emptyMap(), ips)
        assertEquals(1, merged.size)
        assertEquals(2222, merged[0].port)
        assertEquals("192.168.178.47", merged[0].ip)

        // Losing _workstation._tcp. must not drop _ssh._tcp.
        services.remove(hostKey to "_workstation._tcp.")
        val afterLoss = MdnsDiscoveryManager.mergeDiscoveredHosts(services, emptyMap(), ips)
        assertEquals(1, afterLoss.size)
        assertEquals(2222, afterLoss[0].port)
    }
}
