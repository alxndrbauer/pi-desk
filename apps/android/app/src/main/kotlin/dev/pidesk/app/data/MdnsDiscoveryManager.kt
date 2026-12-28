package dev.pidesk.app.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dev.pidesk.app.model.DiscoveredHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Discovers Raspberry Pis on the local Wi-Fi/LAN via Android NsdManager (mDNS).
 */
class MdnsDiscoveryManager(context: Context) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _discovered = MutableStateFlow<List<DiscoveredHost>>(emptyList())
    val discovered: StateFlow<List<DiscoveredHost>> = _discovered.asStateFlow()

    private val foundMap = linkedMapOf<String, DiscoveredHost>()
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()

    fun start() {
        stop()
        if (nsdManager == null) return
        discoverType("_ssh._tcp.")
        discoverType("_pidesk._tcp.")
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

    private fun discoverType(serviceType: String) {
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                val hostName = service.serviceName.lowercase().replace(" ", "-") + ".local"
                val key = "${service.serviceName}-$serviceType"
                val snapshot = synchronized(foundMap) {
                    foundMap[key] = DiscoveredHost(
                        name = service.serviceName,
                        hostname = hostName,
                        port = 22,
                        serviceType = serviceType
                    )
                    foundMap.values.toList()
                }
                _discovered.value = snapshot
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val snapshot = synchronized(foundMap) {
                    foundMap.remove("${service.serviceName}-$serviceType")
                    foundMap.values.toList()
                }
                _discovered.value = snapshot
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
}
