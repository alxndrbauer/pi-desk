package dev.pidesk.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import dev.pidesk.app.model.DiscoveredHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Discovers Raspberry Pis on the local Wi-Fi/LAN via Android NsdManager (mDNS),
 * direct RFC 6762 mDNS A-record UDP queries (bypassing VPN DNS and IPv6-only results),
 * and active SSH port-22 subnet scanning.
 */
class MdnsDiscoveryManager(context: Context) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _discovered = MutableStateFlow<List<DiscoveredHost>>(emptyList())
    val discovered: StateFlow<List<DiscoveredHost>> = _discovered.asStateFlow()

    private val mdnsServices = linkedMapOf<Pair<String, String>, DiscoveredHost>()
    private val lanMap = linkedMapOf<String, DiscoveredHost>()
    private val resolvedIpByHost = linkedMapOf<String, String>()
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val unregisterInfoCallbacks = mutableListOf<() -> Unit>()
    private val lanNetworks = linkedMapOf<Network, NetworkCapabilities>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val resolveSemaphore = Semaphore(1)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private val AVAHI_MAC_SUFFIX_REGEX = Regex("""\s*\[[0-9a-fA-F:]{11,17}]\s*$""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val EXCLUDED_IFACE_PREFIXES = listOf(
            "tun", "tap", "wg", "ppp", "rmnet", "ccmni", "pdp", "clat",
            "v4-", "ipsec", "utun", "tailscale", "docker", "br-", "veth"
        )
        internal val SERVICE_TYPES = listOf(
            "_pidesk._tcp.",
            "_ssh._tcp.",
            "_sftp-ssh._tcp.",
            "_workstation._tcp.",
            "_smb._tcp."
        )

        internal fun normalizeServiceDisplayName(rawName: String): String {
            val stripped = rawName.replace(AVAHI_MAC_SUFFIX_REGEX, "").trim()
            return stripped.ifEmpty { rawName.trim() }
        }

        internal fun normalizeServiceType(rawType: String): String {
            val trimmed = rawType.trim().trimStart('.').trimEnd('.')
            return if (trimmed.isEmpty()) "" else "$trimmed."
        }

        internal fun sshPortForService(serviceType: String, resolvedPort: Int): Int {
            val norm = normalizeServiceType(serviceType)
            val isSshService = norm.startsWith("_ssh.") || norm.startsWith("_sftp-ssh.")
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

        internal fun buildMdnsAQuery(hostname: String): ByteArray {
            val out = ByteArrayOutputStream()
            // Header: ID=0, Flags=0, QDCOUNT=1, ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
            out.write(0); out.write(0)
            out.write(0); out.write(0)
            out.write(0); out.write(1)
            out.write(0); out.write(0)
            out.write(0); out.write(0)
            out.write(0); out.write(0)

            val labels = hostname.trim().trimEnd('.').split('.').filter { it.isNotEmpty() }
            for (label in labels) {
                val bytes = label.toByteArray(Charsets.UTF_8)
                if (bytes.size > 63) continue
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0)
            // QTYPE = A (1)
            out.write(0); out.write(1)
            // QCLASS = IN (1) | QU bit (0x8000) -> 0x8001
            out.write(0x80); out.write(0x01)
            return out.toByteArray()
        }

        internal fun parseMdnsAResponse(packet: ByteArray, length: Int, expectedHostname: String): String? {
            if (length < 12 || length > packet.size) return null
            val target = expectedHostname.trim().trimEnd('.').lowercase()
            if (target.isEmpty()) return null

            val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
            val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)
            val nsCount = ((packet[8].toInt() and 0xFF) shl 8) or (packet[9].toInt() and 0xFF)
            val arCount = ((packet[10].toInt() and 0xFF) shl 8) or (packet[11].toInt() and 0xFF)

            var offset = 12
            repeat(qdCount) {
                val (_, next) = readDnsName(packet, length, offset) ?: return null
                offset = next + 4 // QTYPE (2) + QCLASS (2)
                if (offset > length) return null
            }

            // Skip NSCOUNT authority records, inspect Answer + Additional
            val totalRrs = anCount + nsCount + arCount
            repeat(totalRrs) { idx ->
                val (name, afterName) = readDnsName(packet, length, offset) ?: return null
                if (afterName + 10 > length) return null
                val rrType = ((packet[afterName].toInt() and 0xFF) shl 8) or (packet[afterName + 1].toInt() and 0xFF)
                val rrClass = ((packet[afterName + 2].toInt() and 0xFF) shl 8) or (packet[afterName + 3].toInt() and 0xFF)
                val rdLen = ((packet[afterName + 8].toInt() and 0xFF) shl 8) or (packet[afterName + 9].toInt() and 0xFF)
                val rdataStart = afterName + 10
                val rdataEnd = rdataStart + rdLen
                if (rdataEnd > length) return null

                val isAuthority = idx in anCount until (anCount + nsCount)
                if (!isAuthority && rrType == 1 && (rrClass and 0x7FFF) == 1 && rdLen == 4) {
                    if (name.trimEnd('.').equals(target, ignoreCase = true)) {
                        val ipBytes = packet.copyOfRange(rdataStart, rdataEnd)
                        val addr = runCatching { InetAddress.getByAddress(ipBytes) as? Inet4Address }.getOrNull()
                        if (addr != null && !addr.isAnyLocalAddress && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            return addr.hostAddress
                        }
                    }
                }
                offset = rdataEnd
            }
            return null
        }

        private fun readDnsName(packet: ByteArray, length: Int, startOffset: Int): Pair<String, Int>? {
            val labels = mutableListOf<String>()
            var pos = startOffset
            var returnOffset = -1
            var jumps = 0

            while (pos < length) {
                val len = packet[pos].toInt() and 0xFF
                if (len == 0) {
                    if (returnOffset == -1) returnOffset = pos + 1
                    return labels.joinToString(".") to returnOffset
                }
                if ((len and 0xC0) == 0xC0) {
                    if (pos + 1 >= length) return null
                    if (returnOffset == -1) returnOffset = pos + 2
                    val ptr = ((len and 0x3F) shl 8) or (packet[pos + 1].toInt() and 0xFF)
                    if (ptr >= length) return null
                    pos = ptr
                    jumps++
                    if (jumps > 16) return null
                } else {
                    if ((len and 0xC0) != 0) return null
                    pos += 1
                    if (pos + len > length) return null
                    labels += String(packet, pos, len, Charsets.UTF_8)
                    pos += len
                }
            }
            return null
        }

        internal fun queryMdnsIpv4OverUdp(
            hostname: String,
            bindAddress: Inet4Address? = null,
            networkBinder: ((DatagramSocket) -> Unit)? = null,
            targetHost: String = "224.0.0.251",
            targetPort: Int = 5353,
            timeoutMs: Int = 1500
        ): String? {
            val query = buildMdnsAQuery(hostname)
            return runCatching {
                val socket = if (bindAddress != null) {
                    DatagramSocket(0, bindAddress)
                } else {
                    DatagramSocket(0)
                }
                socket.use { sock ->
                    networkBinder?.let { binder -> runCatching { binder(sock) } }
                    val targetAddr = InetAddress.getByName(targetHost)
                    val outPkt = DatagramPacket(query, query.size, targetAddr, targetPort)
                    sock.send(outPkt)

                    val deadline = System.currentTimeMillis() + timeoutMs
                    val buf = ByteArray(1500)
                    while (true) {
                        val remaining = (deadline - System.currentTimeMillis()).toInt()
                        if (remaining <= 0) break
                        sock.soTimeout = remaining.coerceAtLeast(50)
                        val inPkt = DatagramPacket(buf, buf.size)
                        sock.receive(inPkt)
                        val resolved = parseMdnsAResponse(inPkt.data, inPkt.length, hostname)
                        if (resolved != null) return@runCatching resolved
                    }
                    null
                }
            }.getOrNull()
        }

        internal fun servicePriority(serviceType: String, order: List<String> = SERVICE_TYPES): Int {
            val norm = normalizeServiceType(serviceType)
            val idx = order.indexOfFirst { norm.startsWith(it.removeSuffix(".")) }
            return if (idx >= 0) idx else order.size
        }

        internal fun mergeDiscoveredHosts(
            mdnsServices: Map<Pair<String, String>, DiscoveredHost>,
            lanMap: Map<String, DiscoveredHost>,
            resolvedIpByHost: Map<String, String>,
            order: List<String> = SERVICE_TYPES
        ): List<DiscoveredHost> {
            val result = mutableListOf<DiscoveredHost>()
            val matchedLanIps = mutableSetOf<String>()

            val byHost = mdnsServices.entries.groupBy { it.key.first }
            byHost.forEach { (hostKey, entries) ->
                val bestByPriority = entries
                    .map { it.value }
                    .minByOrNull { servicePriority(it.serviceType, order) }
                    ?: return@forEach

                // Preserve SSH/SFTP port if any SSH service record was resolved for this host.
                val sshEntry = entries
                    .map { it.value }
                    .filter {
                        val norm = normalizeServiceType(it.serviceType)
                        norm.startsWith("_ssh.") || norm.startsWith("_sftp-ssh.")
                    }
                    .minByOrNull { servicePriority(it.serviceType, order) }

                val effectivePort = sshEntry?.port ?: bestByPriority.port
                val resolvedIp = resolvedIpByHost[hostKey]
                val lanMatch = resolvedIp?.let { lanMap[it.lowercase()] }

                if (resolvedIp != null && lanMatch != null) {
                    matchedLanIps += resolvedIp.lowercase()
                    result += bestByPriority.copy(
                        ip = resolvedIp,
                        port = if (sshEntry != null) effectivePort else lanMatch.port,
                        serviceType = lanMatch.serviceType
                    )
                } else {
                    result += bestByPriority.copy(
                        ip = resolvedIp,
                        port = effectivePort
                    )
                }
            }

            lanMap.forEach { (ipKey, lanHost) ->
                if (!matchedLanIps.contains(ipKey)) {
                    result += lanHost
                }
            }

            return result.sortedBy { it.name.lowercase() }
        }
    }

    fun start() {
        stop()
        registerLanNetworkCallback()
        val manager = nsdManager ?: return
        SERVICE_TYPES.forEach { discoverType(manager, it) }
    }

    fun stop() {
        unregisterLanNetworkCallback()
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

    fun retryUnresolved() {
        val snapshot = _discovered.value
        snapshot.filter { it.ip == null && it.hostname.endsWith(".local", ignoreCase = true) }
            .forEach { host ->
                ioScope.launch { resolveLocalIpv4(host.hostname) }
            }
    }

    suspend fun resolveLocalIpv4(hostname: String): String? = withContext(Dispatchers.IO) {
        val key = hostname.trim().trimEnd('.').lowercase()
        if (key.isEmpty()) return@withContext null

        synchronized(resolvedIpByHost) { resolvedIpByHost[key] }?.let { return@withContext it }

        val lanNetwork = preferredLanNetwork()
        val localBind = detectLocalIpv4()
        val directUdp = queryMdnsIpv4OverUdp(
            hostname = key,
            bindAddress = localBind,
            networkBinder = lanNetwork?.let { net -> { sock -> net.bindSocket(sock) } }
        )

        val ip = directUdp
            ?: lanNetwork?.let { net ->
                runCatching {
                    net.getAllByName(key)
                        .filterIsInstance<Inet4Address>()
                        .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                        ?.hostAddress
                }.getOrNull()
            }
            ?: runCatching {
                InetAddress.getAllByName(key)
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
        ip
    }

    suspend fun scanLanSsh(timeoutMs: Int = 600): List<DiscoveredHost> = withContext(Dispatchers.IO) {
        val localIp = detectLocalIpv4() ?: return@withContext emptyList()
        val parts = localIp.hostAddress?.split(".") ?: return@withContext emptyList()
        if (parts.size != 4) return@withContext emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val selfOctet = parts[3].toIntOrNull() ?: -1
        val lanNet = preferredLanNetwork()

        val semaphore = Semaphore(64)
        val found = coroutineScope {
            (1..254).filter { it != selfOctet }.map { last ->
                async {
                    semaphore.withPermit {
                        val ip = "$prefix.$last"
                        probeSshBanner(ip, 22, timeoutMs, lanNet)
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

    private fun probeSshBanner(ip: String, port: Int, timeoutMs: Int, lanNet: Network?): DiscoveredHost? =
        runCatching {
            Socket().use { socket ->
                lanNet?.let { net -> runCatching { net.bindSocket(socket) } }
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                socket.soTimeout = 450
                val buf = ByteArray(256)
                val n = socket.getInputStream().read(buf)
                if (n <= 0) return@runCatching null
                val line = String(buf, 0, n, Charsets.UTF_8).lineSequence().firstOrNull()?.trim()
                    ?: return@runCatching null
                if (!line.startsWith("SSH-")) return@runCatching null
                val banner = line.removePrefix("SSH-2.0-").removePrefix("SSH-1.99-").trim()
                val label = if (banner.isEmpty()) "SSH" else "SSH · $banner"
                DiscoveredHost(name = ip, hostname = ip, port = port, serviceType = label)
            }
        }.getOrNull()

    private fun registerLanNetworkCallback() {
        val cm = connectivityManager ?: return
        if (networkCallback != null) return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                cm.getNetworkCapabilities(network)?.let { caps ->
                    updateLanNetwork(network, caps)
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                updateLanNetwork(network, networkCapabilities)
            }

            override fun onLost(network: Network) {
                synchronized(lanNetworks) {
                    lanNetworks.remove(network)
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun unregisterLanNetworkCallback() {
        val cm = connectivityManager ?: return
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching { cm.unregisterNetworkCallback(cb) }
        synchronized(lanNetworks) {
            lanNetworks.clear()
        }
    }

    private fun updateLanNetwork(network: Network, caps: NetworkCapabilities) {
        val isLan = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        synchronized(lanNetworks) {
            if (isLan) {
                lanNetworks[network] = caps
            } else {
                lanNetworks.remove(network)
            }
        }
    }

    private fun preferredLanNetwork(): Network? {
        synchronized(lanNetworks) {
            lanNetworks.entries.firstOrNull {
                it.value.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }?.key?.let { return it }
            lanNetworks.entries.firstOrNull {
                it.value.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            }?.key?.let { return it }
        }
        val cm = connectivityManager ?: return null
        val active = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(active) ?: return null
        return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        ) {
            active
        } else {
            null
        }
    }

    private fun detectLocalIpv4(): Inet4Address? {
        val candidates = mutableListOf<Pair<String, Inet4Address>>()

        preferredLanNetwork()?.let { net ->
            runCatching {
                val props = connectivityManager?.getLinkProperties(net) ?: return@runCatching
                val ifaceName = props.interfaceName ?: "wlan0"
                props.linkAddresses.forEach { la ->
                    val addr = la.address
                    if (addr is Inet4Address) {
                        candidates += ifaceName to addr
                    }
                }
            }
        }

        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isPointToPoint || iface.isVirtual) {
                    continue
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        candidates += iface.name to addr
                    }
                }
            }
        }

        return selectLanIpv4(candidates)
    }

    private fun discoverType(manager: NsdManager, serviceType: String) {
        val normType = normalizeServiceType(serviceType)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                val cleanName = normalizeServiceDisplayName(service.serviceName)
                val hostName = cleanName.lowercase().replace(WHITESPACE_REGEX, "-") + ".local"
                val hostKey = hostName.lowercase()
                val foundType = normalizeServiceType(service.serviceType ?: normType)
                val candidate = DiscoveredHost(
                    name = cleanName,
                    hostname = hostName,
                    port = 22,
                    serviceType = foundType
                )
                synchronized(mdnsServices) {
                    val existing = mdnsServices[hostKey to foundType]
                    if (existing == null) {
                        mdnsServices[hostKey to foundType] = candidate
                    }
                }
                resolveNsdService(manager, service, foundType, hostKey, hostName)
                rebuildMergedList()
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val cleanName = normalizeServiceDisplayName(service.serviceName)
                val hostKey = (cleanName.lowercase().replace(WHITESPACE_REGEX, "-") + ".local").lowercase()
                val lostType = normalizeServiceType(service.serviceType ?: normType)
                synchronized(mdnsServices) {
                    mdnsServices.remove(hostKey to lostType)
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
        hostKey: String,
        fallbackHost: String
    ) {
        // Run direct RFC 6762 mDNS A-query in parallel so IPv4 resolves immediately even when
        // Android NsdManager stalls on VPN or returns only an IPv6 link-local address.
        ioScope.launch {
            resolveLocalIpv4(fallbackHost)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveServiceApi34(manager, service, serviceType, hostKey, fallbackHost)
        } else {
            ioScope.launch {
                resolveSemaphore.withPermit {
                    resolveServiceLegacy(manager, service, serviceType, hostKey)
                }
                resolveLocalIpv4(fallbackHost)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveServiceApi34(
        manager: NsdManager,
        service: NsdServiceInfo,
        serviceType: String,
        hostKey: String,
        fallbackHost: String
    ) {
        val completed = AtomicBoolean(false)
        lateinit var unregister: () -> Unit
        var timeoutJob: Job? = null

        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                if (completed.compareAndSet(false, true)) {
                    timeoutJob?.cancel()
                    unregister()
                    ioScope.launch { resolveLocalIpv4(fallbackHost) }
                }
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                val ipv4 = serviceInfo.hostAddresses
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    ?.hostAddress
                if (ipv4 != null && completed.compareAndSet(false, true)) {
                    timeoutJob?.cancel()
                    val resolvedType = normalizeServiceType(serviceInfo.serviceType ?: serviceType)
                    val sshPort = sshPortForService(resolvedType, serviceInfo.port)
                    applyResolvedHostInfo(hostKey, resolvedType, ipv4, sshPort)
                    unregister()
                }
            }

            override fun onServiceLost() {
                if (completed.compareAndSet(false, true)) {
                    timeoutJob?.cancel()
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

        timeoutJob = ioScope.launch {
            delay(4_000L)
            if (completed.compareAndSet(false, true)) {
                unregister()
                resolveLocalIpv4(fallbackHost)
            }
        }

        runCatching {
            manager.registerServiceInfoCallback(service, { r -> ioScope.launch { r.run() } }, callback)
        }.onFailure {
            if (completed.compareAndSet(false, true)) {
                timeoutJob.cancel()
                unregister()
                ioScope.launch { resolveLocalIpv4(fallbackHost) }
            }
        }
    }

    private suspend fun resolveServiceLegacy(
        manager: NsdManager,
        service: NsdServiceInfo,
        serviceType: String,
        hostKey: String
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
                        val resolvedType = normalizeServiceType(resolved.serviceType ?: serviceType)
                        val sshPort = sshPortForService(resolvedType, resolved.port)
                        if (ipv4 != null) {
                            applyResolvedHostInfo(hostKey, resolvedType, ipv4, sshPort)
                        } else {
                            applyResolvedPortOnly(hostKey, resolvedType, sshPort)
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

    private fun applyResolvedPortOnly(hostKey: String, serviceType: String, sshPort: Int) {
        synchronized(mdnsServices) {
            mdnsServices[hostKey to serviceType]?.let { existing ->
                mdnsServices[hostKey to serviceType] = existing.copy(port = sshPort)
            }
        }
        rebuildMergedList()
    }

    private fun applyResolvedHostInfo(hostKey: String, serviceType: String, ipv4: String, sshPort: Int) {
        synchronized(resolvedIpByHost) {
            resolvedIpByHost[hostKey] = ipv4
        }
        synchronized(mdnsServices) {
            mdnsServices[hostKey to serviceType]?.let { existing ->
                mdnsServices[hostKey to serviceType] = existing.copy(port = sshPort)
            }
        }
        rebuildMergedList()
    }

    private fun rebuildMergedList() {
        val mdnsSnapshot = synchronized(mdnsServices) { mdnsServices.toMap() }
        val lanSnapshot = synchronized(lanMap) { lanMap.toMap() }
        val ipSnapshot = synchronized(resolvedIpByHost) { resolvedIpByHost.toMap() }
        _discovered.value = mergeDiscoveredHosts(mdnsSnapshot, lanSnapshot, ipSnapshot, SERVICE_TYPES)
    }
}
