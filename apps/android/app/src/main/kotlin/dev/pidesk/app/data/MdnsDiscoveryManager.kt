package dev.pidesk.app.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dev.pidesk.app.model.DiscoveredHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Discovers Raspberry Pis on the local Wi-Fi/LAN via Android NsdManager (mDNS)
 * and active SSH port-22 subnet scanning.
 */
class MdnsDiscoveryManager(context: Context) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _discovered = MutableStateFlow<List<DiscoveredHost>>(emptyList())
    val discovered: StateFlow<List<DiscoveredHost>> = _discovered.asStateFlow()

    private val mdnsMap = linkedMapOf<String, DiscoveredHost>()
    private val lanMap = linkedMapOf<String, DiscoveredHost>()
    private val resolvedIpByHost = linkedMapOf<String, String>()
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val serviceTypes = listOf(
        "_pidesk._tcp.",
        "_ssh._tcp.",
        "_sftp-ssh._tcp.",
        "_workstation._tcp.",
        "_smb._tcp."
    )

    fun start() {
        stop()
        if (nsdManager == null) return
        serviceTypes.forEach { discoverType(it) }
    }

    fun stop() {
        val manager = nsdManager ?: return
        synchronized(activeListeners) {
            activeListeners.forEach { listener ->
                runCatching { manager.stopServiceDiscovery(listener) }
            }
            activeListeners.clear()
        }
    }

    fun close() {
        stop()
        ioScope.cancel()
    }

    suspend fun scanLanSsh(timeoutMs: Int = 350): List<DiscoveredHost> = withContext(Dispatchers.IO) {
        val localIp = detectLocalIpv4() ?: return@withContext emptyList()
        val parts = localIp.hostAddress?.split(".") ?: return@withContext emptyList()
        if (parts.size != 4) return@withContext emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val selfOctet = parts[3].toIntOrNull() ?: -1

        val semaphore = Semaphore(64)
        val found = coroutineScope {
            (1..254).filter { it != selfOctet }.map { last ->
                async {
                    semaphore.withPermit {
                        val ip = "$prefix.$last"
                        probeSshBanner(ip, 22, timeoutMs)
                    }
                }
            }.awaitAll().filterNotNull()
        }

        synchronized(lanMap) {
            lanMap.clear()
            found.forEach { host -> lanMap[host.hostname.lowercase()] = host }
        }
        rebuildMergedList()
        found
    }

    private fun probeSshBanner(ip: String, port: Int, timeoutMs: Int): DiscoveredHost? = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(ip, port), timeoutMs)
            socket.soTimeout = 250
            val buf = ByteArray(256)
            val n = socket.getInputStream().read(buf)
            if (n <= 0) return@runCatching null
            val line = String(buf, 0, n, Charsets.UTF_8).lineSequence().firstOrNull()?.trim() ?: return@runCatching null
            if (!line.startsWith("SSH-")) return@runCatching null
            val banner = line.removePrefix("SSH-2.0-").removePrefix("SSH-1.99-").trim()
            val label = if (banner.isEmpty()) "SSH" else "SSH · $banner"
            DiscoveredHost(name = ip, hostname = ip, port = port, serviceType = label)
        }
    }.getOrNull()

    private fun detectLocalIpv4(): Inet4Address? = runCatching {
        DatagramSocket().use { socket ->
            socket.connect(InetAddress.getByName("1.1.1.1"), 80)
            val addr = socket.localAddress
            if (addr is Inet4Address && !addr.isLoopbackAddress) addr else null
        }
    }.getOrNull()

    private fun discoverType(serviceType: String) {
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                val hostName = service.serviceName.lowercase().replace(" ", "-") + ".local"
                val key = hostName.lowercase()
                val candidate = DiscoveredHost(
                    name = service.serviceName,
                    hostname = hostName,
                    port = 22,
                    serviceType = serviceType
                )
                synchronized(mdnsMap) {
                    val existing = mdnsMap[key]
                    if (existing == null || priority(serviceType) < priority(existing.serviceType)) {
                        mdnsMap[key] = candidate
                    }
                }
                val needsResolve = synchronized(resolvedIpByHost) { !resolvedIpByHost.containsKey(key) }
                if (needsResolve) {
                    ioScope.launch {
                        val ip = runCatching {
                            InetAddress.getAllByName(hostName).firstOrNull { it is Inet4Address }?.hostAddress
                        }.getOrNull()
                        if (ip != null) {
                            synchronized(resolvedIpByHost) {
                                resolvedIpByHost[key] = ip
                            }
                            rebuildMergedList()
                        }
                    }
                }
                rebuildMergedList()
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val key = (service.serviceName.lowercase().replace(" ", "-") + ".local").lowercase()
                synchronized(mdnsMap) {
                    mdnsMap.remove(key)
                }
                rebuildMergedList()
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        synchronized(activeListeners) {
            activeListeners += listener
        }
        runCatching {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun priority(serviceType: String): Int {
        val idx = serviceTypes.indexOfFirst { serviceType.startsWith(it.removeSuffix(".")) }
        return if (idx >= 0) idx else serviceTypes.size
    }

    private fun rebuildMergedList() {
        val result = mutableListOf<DiscoveredHost>()
        val matchedLanIps = mutableSetOf<String>()

        val mdnsSnapshot = synchronized(mdnsMap) { mdnsMap.toMap() }
        val lanSnapshot = synchronized(lanMap) { lanMap.toMap() }
        val ipSnapshot = synchronized(resolvedIpByHost) { resolvedIpByHost.toMap() }

        mdnsSnapshot.forEach { (key, mdnsHost) ->
            val resolvedIp = ipSnapshot[key]
            val lanMatch = resolvedIp?.let { lanSnapshot[it.lowercase()] }
            if (resolvedIp != null && lanMatch != null) {
                matchedLanIps += resolvedIp.lowercase()
                result += mdnsHost.copy(
                    ip = resolvedIp,
                    port = lanMatch.port,
                    serviceType = lanMatch.serviceType
                )
            } else {
                result += mdnsHost.copy(ip = resolvedIp)
            }
        }

        lanSnapshot.forEach { (ipKey, lanHost) ->
            if (!matchedLanIps.contains(ipKey)) {
                result += lanHost
            }
        }

        _discovered.value = result.sortedBy { it.name.lowercase() }
    }
}
