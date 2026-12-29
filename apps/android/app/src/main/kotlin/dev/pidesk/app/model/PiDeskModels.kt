package dev.pidesk.app.model

enum class ConnectionMode { SSH, AGENT, DEMO }

enum class AuthKind { SSH_KEY, PASSWORD }

data class HostProfile(
    val id: String,
    val name: String,
    val hostname: String,
    val port: Int = 22,
    val username: String = "pi",
    val mode: ConnectionMode = ConnectionMode.DEMO,
    val authKind: AuthKind = AuthKind.SSH_KEY,
    val saveSudoPassword: Boolean = false
)

data class DiscoveredHost(
    val name: String,
    val hostname: String,
    val port: Int,
    val serviceType: String,
    val ip: String? = null
)

data class DiskUsage(
    val mountPoint: String,
    val filesystem: String,
    val totalBytes: Long,
    val usedBytes: Long,
    val availableBytes: Long,
    val usedPercent: Float
)

data class NetworkInterfaceStats(
    val iface: String,
    val rxBytesTotal: Long,
    val txBytesTotal: Long,
    val rxBytesPerSec: Double,
    val txBytesPerSec: Double
)

data class ThrottlingStatus(
    val rawFlags: Int = 0,
    val underVoltageNow: Boolean = false,
    val throttledNow: Boolean = false
) {
    val isHealthy: Boolean get() = !underVoltageNow && !throttledNow
}

data class SystemMetrics(
    val timestampUnixMs: Long,
    val cpuTotalPercent: Float,
    val cpuPerCorePercent: List<Float>,
    val loadAvg1m: Float,
    val loadAvg5m: Float,
    val loadAvg15m: Float,
    val ramUsedBytes: Long,
    val ramTotalBytes: Long,
    val disks: List<DiskUsage>,
    val network: List<NetworkInterfaceStats>,
    val socTempCelsius: Float?,
    val throttling: ThrottlingStatus?,
    val uptimeSeconds: Long,
    val hostname: String,
    val osPrettyName: String,
    val architecture: String
)

data class ProcessInfo(
    val pid: Int,
    val name: String,
    val command: String,
    val user: String,
    val cpuPercent: Float,
    val memoryBytes: Long
)

enum class ContainerState { RUNNING, PAUSED, RESTARTING, EXITED, DEAD, CREATED, UNKNOWN }

enum class ContainerHealth { HEALTHY, UNHEALTHY, STARTING, NONE }

enum class ContainerAction { START, STOP, RESTART }

data class DockerContainer(
    val id: String,
    val name: String,
    val image: String,
    val state: ContainerState,
    val statusText: String,
    val composeProject: String?,
    val composeService: String? = null,
    val health: ContainerHealth = ContainerHealth.NONE,
    val cpuPercent: Float? = null,
    val memoryBytes: Long? = null,
    val memoryLimitBytes: Long? = null,
    val memoryPercent: Float? = null,
    val netRxBytes: Long? = null,
    val netTxBytes: Long? = null,
    val blockReadBytes: Long? = null,
    val blockWriteBytes: Long? = null,
    val pids: Int? = null,
    val restartCount: Int? = null,
    val restartPolicy: String? = null,
    val oomKilled: Boolean = false,
    val exitCode: Int? = null,
    val ports: List<String> = emptyList()
)

data class ContainerNetwork(
    val name: String,
    val ipAddress: String
)

data class ContainerMount(
    val source: String,
    val destination: String,
    val readOnly: Boolean,
    val mountType: String
)

data class DockerContainerDetails(
    val id: String,
    val name: String,
    val image: String,
    val createdAt: String,
    val startedAt: String,
    val restartPolicy: String,
    val restartCount: Int,
    val oomKilled: Boolean,
    val exitCode: Int,
    val health: ContainerHealth,
    val healthLastOutput: String?,
    val ports: List<String>,
    val networks: List<ContainerNetwork>,
    val mounts: List<ContainerMount>,
    val envMasked: List<String>
)

data class ContainerMetricPoint(
    val timestampMs: Long,
    val cpuPercent: Float,
    val memoryPercent: Float,
    val memoryBytes: Long,
    val netRxPerSec: Double,
    val netTxPerSec: Double,
    val blockReadPerSec: Double,
    val blockWritePerSec: Double,
    val pids: Int
)

data class LogLine(
    val timestamp: String?,
    val stream: String,
    val message: String
)

enum class ServiceAction { START, STOP, RESTART, RELOAD, ENABLE, DISABLE }

data class SystemdService(
    val unit: String,
    val loadState: String,
    val activeState: String,
    val subState: String,
    val description: String,
    val enabledState: String?
)

enum class FileEntryKind { DIRECTORY, FILE, SYMLINK, OTHER }

data class RemoteFileEntry(
    val name: String,
    val path: String,
    val kind: FileEntryKind,
    val sizeBytes: Long,
    val permissions: String,
    val owner: String,
    val modifiedAt: String
)

data class DirectoryListing(
    val currentPath: String,
    val entries: List<RemoteFileEntry>
)

enum class GpioPinAction { SET_HIGH, SET_LOW, SET_INPUT, SET_OUTPUT }

data class GpioPin(
    val physicalPin: Int,
    val bcmGpio: Int?,
    val name: String,
    val mode: String,
    val level: Boolean?,
    val pull: String?,
    val controllable: Boolean
)

data class AgentStatus(
    val installed: Boolean,
    val running: Boolean,
    val version: String?,
    val bindAddr: String?,
    val dockerAccess: Boolean,
    val architecture: String,
    val supported: Boolean
)

data class AlertEvent(
    val id: String,
    val severity: String,
    val metric: String,
    val message: String,
    val value: Double,
    val threshold: Double,
    val timestampUnixMs: Long
)
