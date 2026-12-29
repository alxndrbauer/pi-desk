package dev.pidesk.app.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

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
    private val unregisterInfoCallbacks = mutableListOf<() -> Unit>()
    private val resolveSemaphore = Semaphore(1)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private val AVAHI_MAC_SUFFIX_REGEX = Regex("""\s*\[[0-9a-fA-F:]{11,17}]\s*$""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val EXCLUDED_IFACE_PREFIXES = listOf(
            "tun", "tap", "wg", "ppp", "rmnet", "ccmni", "pdp", "clat",
            "v4-", "ipsec", "utun", "tailscale", "docker", "br-", "veth"
        )

        internal fun normalizeServiceDisplayName(rawName: String): String {
            val stripped = rawName.replace(AVAHI_MAC_SUFFIX_REGEX, "").trim()
            return stripped.ifEmpty { rawName.trim() }
        }

        internal fun sshPortForService(serviceType: String, resolvedPort: Int): Int {
            val isSshService = serviceType.startsWith("_ssh.") || serviceType.startsWith("_sftp-ssh.")
            return if (isSshService && resolvedPort in 1..65535) resolvedPort else 22
        }

        internal fun selectLanIpv4(candidates: List<Pair<String, Inet4Address>>): Inet4Address? {
            return candidates
                .filter { (ifaceName, addr) ->
                    val lower = ifaceName.lowercase()
                    !addr.isLoopbackAddress &&
                        !addr.isLinkLocalAddress &&
                        EXCLUDED_IFACE_PREFIXES.none { prefix -> lower.startsWith(prefix) }
                }
                .sortedWith(
                    compareBy<Pair<String, Inet4Address>>(
                        { (_, addr) -> if (addr.isSiteLocalAddress) 0 else 1 },
                        { (ifaceName, _) ->
                            val lower = ifaceName.lowercase()
                            when {
                                lower.startsWith("wlan") || lower.startsWith("wifi") -> 0
                                lower.startsWith("eth") || lower.startsWith("en") -> 1
                                else -> 2
                            }
                        }
                    )
                )
                .firstOrNull()
                ?.second
        }
    }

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
        synchronized(unregisterInfoCallbacks) {
            unregisterInfoCallbacks.forEach { unregister ->
                runCatching { unregister() }
            }
            unregisterInfoCallbacks.clear()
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

    private fun detectLocalIpv4(): Inet4Address? {
        val interfaceCandidates = runCatching {
            val list = mutableListOf<Pair<String, Inet4Address>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching list
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isPointToPoint || iface.isVirtual) {
                    continue
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        list += iface.name to addr
                    }
                }
            }
            list
        }.getOrDefault(emptyList())

        selectLanIpv4(interfaceCandidates)?.let { return it }

        return runCatching {
            DatagramSocket().use { socket ->
                socket.connect(InetAddress.getByName("1.1.1.1"), 80)
                val addr = socket.localAddress
                if (addr is Inet4Address && !addr.isLoopbackAddress) addr else null
            }
        }.getOrNull()
    }

    private fun discoverType(serviceType: String) {
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                val cleanName = normalizeServiceDisplayName(service.serviceName)
                val hostName = cleanName.lowercase().replace(WHITESPACE_REGEX, "-") + ".local"
                val key = hostName.lowercase()
                val candidate = DiscoveredHost(
                    name = cleanName,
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
                resolveNsdService(manager, service, serviceType, key, hostName)
                rebuildMergedList()
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val cleanName = normalizeServiceDisplayName(service.serviceName)
                val key = (cleanName.lowercase().replace(WHITESPACE_REGEX, "-") + ".local").lowercase()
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

    private fun resolveNsdService(
        manager: NsdManager,
        service: NsdServiceInfo,
        serviceType: String,
        key: String,
        fallbackHost: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveServiceApi34(manager, service, serviceType, key, fallbackHost)
        } else {
            ioScope.launch {
                resolveSemaphore.withPermit {
                    resolveServiceLegacy(manager, service, serviceType, key)
                }
                fallbackDnsResolve(key, fallbackHost)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveServiceApi34(
        manager: NsdManager,
        service: NsdServiceInfo,
        serviceType: String,
        key: String,
        fallbackHost: String
    ) {
        val completed = AtomicBoolean(false)
        lateinit var unregister: () -> Unit
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                if (completed.compareAndSet(false, true)) {
                    ioScope.launch { fallbackDnsResolve(key, fallbackHost) }
                }
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                val ipv4 = serviceInfo.hostAddresses
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    ?.hostAddress
                if (ipv4 != null && completed.compareAndSet(false, true)) {
                    val resolvedType = serviceInfo.serviceType ?: serviceType
                    val sshPort = sshPortForService(resolvedType, serviceInfo.port)
                    applyResolvedHostInfo(key, ipv4, sshPort)
                    unregister()
                }
            }

            override fun onServiceLost() {
                if (completed.compareAndSet(false, true)) {
                    unregister()
                }
            }

            override fun onServiceInfoCallbackUnregistered() {}
        }

        unregister = {
            runCatching { manager.unregisterServiceInfoCallback(callback) }
            synchronized(unregisterInfoCallbacks) {
                unregisterInfoCallbacks.remove(unregister)
            }
        }
        synchronized(unregisterInfoCallbacks) {
            unregisterInfoCallbacks += unregister
        }
        runCatching {
            manager.registerServiceInfoCallback(service, { r -> ioScope.launch { r.run() } }, callback)
        }.onFailure {
            if (completed.compareAndSet(false, true)) {
                unregister()
                ioScope.launch { fallbackDnsResolve(key, fallbackHost) }
            }
        }
    }

    private suspend fun resolveServiceLegacy(
        manager: NsdManager,
        service: NsdServiceInfo,
        serviceType: String,
        key: String
    ) {
        withTimeoutOrNull(4_000L) {
            suspendCancellableCoroutine { cont ->
                val resumed = AtomicBoolean(false)
                val listener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(Unit)
                        }
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = resolved.host
                        val ipv4 = (host as? Inet4Address)
                            ?.takeIf { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                            ?.hostAddress
                        if (ipv4 != null) {
                            val resolvedType = resolved.serviceType ?: serviceType
                            val sshPort = sshPortForService(resolvedType, resolved.port)
                            applyResolvedHostInfo(key, ipv4, sshPort)
                        }
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(Unit)
                        }
                    }
                }
                runCatching {
                    @Suppress("DEPRECATION")
                    manager.resolveService(service, listener)
                }.onFailure {
                    if (resumed.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(Unit)
                    }
                }
            }
        }
    }

    private fun fallbackDnsResolve(key: String, fallbackHost: String) {
        val alreadyResolved = synchronized(resolvedIpByHost) { resolvedIpByHost.containsKey(key) }
        if (alreadyResolved) return
        val ip = runCatching {
            InetAddress.getAllByName(fallbackHost)
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
        }.getOrNull()
        if (ip != null) {
            synchronized(resolvedIpByHost) {
                resolvedIpByHost[key] = ip
            }
            rebuildMergedList()
        }
    }

    private fun applyResolvedHostInfo(key: String, ipv4: String, sshPort: Int) {
        synchronized(resolvedIpByHost) {
            resolvedIpByHost[key] = ipv4
        }
        synchronized(mdnsMap) {
            mdnsMap[key]?.let { existing ->
                mdnsMap[key] = existing.copy(port = sshPort)
            }
        }
        rebuildMergedList()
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
