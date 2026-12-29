package dev.pidesk.app.data

import android.content.Context
import dev.pidesk.app.model.NetworkInterfaceStats
import dev.pidesk.app.model.SystemMetrics
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MetricsHistoryStore(private val context: Context) {
    private val maxAgeMs = 24L * 3600_000L
    private val fineWindowMs = 5L * 60_000L

    private fun historyFile(hostId: String): File {
        val safe = hostId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(context.filesDir, "metrics_history_$safe.json")
    }

    fun load(hostId: String, hostname: String): List<SystemMetrics> = runCatching {
        val file = historyFile(hostId)
        if (!file.exists()) return emptyList()
        val raw = file.readText()
        if (raw.isBlank()) return emptyList()
        val arr = JSONArray(raw)
        val cutoff = System.currentTimeMillis() - maxAgeMs
        val result = ArrayList<SystemMetrics>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val ts = obj.optLong("ts", 0L)
            if (ts < cutoff) continue
            val cpu = obj.optDouble("cpu", 0.0).toFloat()
            val temp = if (obj.has("temp") && !obj.isNull("temp")) obj.optDouble("temp").toFloat() else null
            val ramU = obj.optLong("ramU", 0L)
            val ramT = obj.optLong("ramT", 0L)
            val rx = obj.optDouble("rx", 0.0)
            val tx = obj.optDouble("tx", 0.0)
            val iface = obj.optString("iface", "eth0")

            result.add(
                SystemMetrics(
                    timestampUnixMs = ts,
                    cpuTotalPercent = cpu,
                    cpuPerCorePercent = emptyList(),
                    loadAvg1m = 0f,
                    loadAvg5m = 0f,
                    loadAvg15m = 0f,
                    ramUsedBytes = ramU,
                    ramTotalBytes = ramT,
                    disks = emptyList(),
                    network = if (iface.isNotEmpty()) {
                        listOf(
                            NetworkInterfaceStats(
                                iface = iface,
                                rxBytesTotal = 0L,
                                txBytesTotal = 0L,
                                rxBytesPerSec = rx,
                                txBytesPerSec = tx
                            )
                        )
                    } else {
                        emptyList()
                    },
                    socTempCelsius = temp,
                    throttling = null,
                    uptimeSeconds = 0L,
                    hostname = hostname,
                    osPrettyName = "Linux",
                    architecture = ""
                )
            )
        }
        result
    }.getOrDefault(emptyList())

    fun save(hostId: String, samples: List<SystemMetrics>) {
        runCatching {
            val nowMs = System.currentTimeMillis()
            val cutoff = nowMs - maxAgeMs
            val fineCutoff = nowMs - fineWindowMs
            val compacted = ArrayList<SystemMetrics>()
            var lastMinute = Long.MIN_VALUE

            for (m in samples) {
                if (m.timestampUnixMs < cutoff) continue
                if (m.timestampUnixMs >= fineCutoff) {
                    compacted.add(m)
                } else {
                    val minute = m.timestampUnixMs / 60_000L
                    if (minute != lastMinute) {
                        compacted.add(m)
                        lastMinute = minute
                    } else if (compacted.isNotEmpty()) {
                        compacted[compacted.lastIndex] = m
                    }
                }
            }

            val arr = JSONArray()
            for (m in compacted) {
                val obj = JSONObject().apply {
                    put("ts", m.timestampUnixMs)
                    put("cpu", m.cpuTotalPercent.toDouble())
                    m.socTempCelsius?.let { put("temp", it.toDouble()) }
                    put("ramU", m.ramUsedBytes)
                    put("ramT", m.ramTotalBytes)
                    val net = m.network.firstOrNull()
                    if (net != null) {
                        put("rx", net.rxBytesPerSec)
                        put("tx", net.txBytesPerSec)
                        put("iface", net.iface)
                    }
                }
                arr.put(obj)
            }
            historyFile(hostId).writeText(arr.toString())
        }
    }

    fun delete(hostId: String) {
        runCatching { historyFile(hostId).delete() }
    }
}
