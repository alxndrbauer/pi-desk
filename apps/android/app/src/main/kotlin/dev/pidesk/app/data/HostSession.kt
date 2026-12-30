package dev.pidesk.app.data

import dev.pidesk.app.model.AgentStatus
import dev.pidesk.app.model.AlertEvent
import dev.pidesk.app.model.ContainerAction
import dev.pidesk.app.model.ContainerHealth
import dev.pidesk.app.model.ContainerMount
import dev.pidesk.app.model.ContainerNetwork
import dev.pidesk.app.model.ContainerState
import dev.pidesk.app.model.DirectoryListing
import dev.pidesk.app.model.DiskUsage
import dev.pidesk.app.model.DockerContainer
import dev.pidesk.app.model.DockerContainerDetails
import dev.pidesk.app.model.FileEntryKind
import dev.pidesk.app.model.GpioPin
import dev.pidesk.app.model.GpioPinAction
import dev.pidesk.app.model.LogLine
import dev.pidesk.app.model.NetworkInterfaceStats
import dev.pidesk.app.model.ProcessInfo
import dev.pidesk.app.model.RemoteFileEntry
import dev.pidesk.app.model.ServiceAction
import dev.pidesk.app.model.SystemMetrics
import dev.pidesk.app.model.SystemdService
import dev.pidesk.app.model.ThrottlingStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

sealed class SshConnectResult {
    data class Connected(val session: HostSession) : SshConnectResult()
    data class HostKeyUnknown(val fingerprint: String, val algorithm: String) : SshConnectResult()
    data class HostKeyChanged(
        val expectedFingerprint: String,
        val actualFingerprint: String,
        val algorithm: String
    ) : SshConnectResult()
    data class Failed(val message: String) : SshConnectResult()
    data object NativeLibsMissing : SshConnectResult()
}

data class HostKeyPrompt(
    val hostId: String,
    val hostname: String,
    val fingerprint: String,
    val algorithm: String,
    val expectedFingerprint: String?
) {
    val isChanged: Boolean get() = expectedFingerprint != null
}

class SudoRequiredException(message: String) : Exception(message)

/**
 * Abstraction over a host session.
 */
interface HostSession {
    suspend fun pollMetrics(): SystemMetrics
    suspend fun listProcesses(): List<ProcessInfo>
    suspend fun killProcess(pid: Int, force: Boolean)
    suspend fun listContainers(): List<DockerContainer>
    suspend fun inspectContainer(id: String): DockerContainerDetails
    suspend fun containerAction(id: String, action: ContainerAction)
    suspend fun fetchContainerLogs(id: String, tail: Int = 200): List<LogLine>
    fun streamContainerLogs(id: String, tail: Int = 200): Flow<LogLine>
    suspend fun listServices(): List<SystemdService>
    suspend fun serviceAction(unit: String, action: ServiceAction, sudoPassword: String? = null)
    suspend fun fetchServiceLogs(unit: String, tail: Int = 200): List<LogLine>
    suspend fun runTerminalCommand(command: String): String
    suspend fun listDirectory(path: String): DirectoryListing
    suspend fun readFileText(path: String): String
    suspend fun writeFileText(path: String, content: String)
    suspend fun createDirectory(path: String)
    suspend fun deletePath(path: String)
    suspend fun listGpioPins(): List<GpioPin>
    suspend fun setGpioPin(bcmGpio: Int, action: GpioPinAction, sudoPassword: String? = null)
    suspend fun reboot(sudoPassword: String? = null)
    suspend fun getAgentStatus(): AgentStatus
    suspend fun installAgent(enableDockerGroup: Boolean, sudoPassword: String? = null): AgentStatus
    suspend fun uninstallAgent(sudoPassword: String? = null)
    suspend fun fetchAgentHistory(sudoPassword: String? = null): List<SystemMetrics>
    suspend fun fetchAgentAlerts(sudoPassword: String? = null): List<AlertEvent>
    suspend fun initialHistory(): List<SystemMetrics> = emptyList()
    fun disconnect() {}
}

/**
 * Built-in Raspberry Pi 5 live simulator mirroring `pidesk_core::DemoPiBackend`.
 */
class DemoHostSession(private val hostname: String) : HostSession {
    private var tick = 0L
    private var rxTotal = 14_200_000_000L
    private var txTotal = 3_800_000_000L

    private val processes = mutableListOf(
        ProcessInfo(1842, "python3", "/usr/bin/python3 -m homeassistant", "root", 14.2f, 624L * 1024 * 1024),
        ProcessInfo(912, "dockerd", "/usr/bin/dockerd -H fd://", "root", 4.8f, 184L * 1024 * 1024),
        ProcessInfo(2210, "postgres", "postgres: 16/main: writer", "postgres", 2.6f, 240L * 1024 * 1024),
        ProcessInfo(3104, "caddy", "caddy run --config /etc/caddy/Caddyfile", "caddy", 1.4f, 48L * 1024 * 1024),
        ProcessInfo(412, "mosquitto", "/usr/sbin/mosquitto", "mosquitto", 0.7f, 18L * 1024 * 1024)
    )

    private val containers = mutableListOf(
        DockerContainer(
            id = "a1b2c3d4e5f6",
            name = "homeassistant",
            image = "ghcr.io/home-assistant:stable",
            state = ContainerState.RUNNING,
            statusText = "Up 6 days (healthy)",
            composeProject = "smarthome",
            composeService = "homeassistant",
            health = ContainerHealth.HEALTHY,
            cpuPercent = 12.4f,
            memoryBytes = 620L * 1024 * 1024,
            memoryLimitBytes = 2048L * 1024 * 1024,
            memoryPercent = 30.3f,
            netRxBytes = 480_000_000L,
            netTxBytes = 145_000_000L,
            blockReadBytes = 1_240_000_000L,
            blockWriteBytes = 310_000_000L,
            pids = 28,
            restartCount = 0,
            restartPolicy = "unless-stopped",
            oomKilled = false,
            exitCode = 0,
            ports = listOf("0.0.0.0:8123->8123/tcp")
        ),
        DockerContainer(
            id = "b2c3d4e5f6a1",
            name = "mosquitto-mqtt",
            image = "eclipse-mosquitto:2",
            state = ContainerState.RUNNING,
            statusText = "Up 6 days",
            composeProject = "smarthome",
            composeService = "mqtt",
            health = ContainerHealth.HEALTHY,
            cpuPercent = 0.8f,
            memoryBytes = 22L * 1024 * 1024,
            memoryLimitBytes = 512L * 1024 * 1024,
            memoryPercent = 4.3f,
            netRxBytes = 38_000_000L,
            netTxBytes = 41_000_000L,
            blockReadBytes = 14_000_000L,
            blockWriteBytes = 2_400_000L,
            pids = 4,
            restartCount = 0,
            restartPolicy = "unless-stopped",
            oomKilled = false,
            exitCode = 0,
            ports = listOf("0.0.0.0:1883->1883/tcp")
        ),
        DockerContainer(
            id = "c3d4e5f6a1b2",
            name = "caddy-proxy",
            image = "caddy:2-alpine",
            state = ContainerState.RUNNING,
            statusText = "Up 14 days",
            composeProject = "infra",
            composeService = "proxy",
            health = ContainerHealth.NONE,
            cpuPercent = 1.2f,
            memoryBytes = 48L * 1024 * 1024,
            memoryLimitBytes = 1024L * 1024 * 1024,
            memoryPercent = 4.7f,
            netRxBytes = 2_100_000_000L,
            netTxBytes = 1_850_000_000L,
            blockReadBytes = 92_000_000L,
            blockWriteBytes = 18_000_000L,
            pids = 11,
            restartCount = 2,
            restartPolicy = "always",
            oomKilled = false,
            exitCode = 0,
            ports = listOf("0.0.0.0:80->80/tcp", "0.0.0.0:443->443/tcp")
        ),
        DockerContainer(
            id = "d4e5f6a1b2c3",
            name = "backup-worker",
            image = "restic/restic:latest",
            state = ContainerState.EXITED,
            statusText = "Exited (137) 3 hours ago",
            composeProject = "infra",
            composeService = "backup",
            health = ContainerHealth.NONE,
            cpuPercent = 0f,
            memoryBytes = 0L,
            memoryLimitBytes = 512L * 1024 * 1024,
            memoryPercent = 0f,
            netRxBytes = 12_000_000L,
            netTxBytes = 890_000_000L,
            blockReadBytes = 4_200_000_000L,
            blockWriteBytes = 45_000_000L,
            pids = 0,
            restartCount = 1,
            restartPolicy = "on-failure",
            oomKilled = true,
            exitCode = 137
        )
    )

    override suspend fun pollMetrics(): SystemMetrics {
        tick++
        val t = tick * 0.35
        val cpuTotal = (32.0 + sin(t) * 11.0 + cos(t * 2.1) * 4.5).coerceIn(8.0, 92.0).toFloat()
        val cores = listOf(
            (cpuTotal - 5f + sin(t * 1.3).toFloat() * 6f).coerceIn(4f, 99f),
            (cpuTotal + 7f + cos(t * 1.7).toFloat() * 5f).coerceIn(4f, 99f),
            (cpuTotal - 2f + sin(t * 0.9).toFloat() * 4f).coerceIn(4f, 99f),
            (cpuTotal + 3f + cos(t * 2.3).toFloat() * 6f).coerceIn(4f, 99f)
        )
        val rxRate = 2_400_000.0 + abs(sin(t * 1.4)) * 9_500_000.0
        val txRate = 420_000.0 + abs(cos(t * 0.9)) * 1_800_000.0
        rxTotal += (rxRate * 2).toLong()
        txTotal += (txRate * 2).toLong()

        return SystemMetrics(
            timestampUnixMs = System.currentTimeMillis(),
            cpuTotalPercent = cpuTotal,
            cpuPerCorePercent = cores,
            loadAvg1m = 0.78f + abs(sin(t)).toFloat() * 0.35f,
            loadAvg5m = 0.72f,
            loadAvg15m = 0.65f,
            ramUsedBytes = (4_200_000_000.0 + sin(t) * 180_000_000.0).toLong(),
            ramTotalBytes = 8_589_934_592L,
            disks = listOf(DiskUsage("/", "/dev/nvme0n1p2", 256_000_000_000L, 84_600_000_000L, 171_400_000_000L, 33.05f)),
            network = listOf(NetworkInterfaceStats("eth0", rxTotal, txTotal, rxRate, txRate)),
            socTempCelsius = 50.5f + (cpuTotal - 30f) * 0.14f + cos(t * 0.5).toFloat() * 0.8f,
            throttling = ThrottlingStatus(0, underVoltageNow = false, throttledNow = false),
            uptimeSeconds = 14 * 86400L + 6 * 3600L + tick * 2,
            hostname = hostname,
            osPrettyName = "Debian GNU/Linux 12 (bookworm)",
            architecture = "aarch64"
        )
    }

    override suspend fun listProcesses(): List<ProcessInfo> = processes.toList()

    override suspend fun killProcess(pid: Int, force: Boolean) {
        processes.removeAll { it.pid == pid }
    }

    override suspend fun listContainers(): List<DockerContainer> {
        containers.forEachIndexed { idx, c ->
            if (c.state == ContainerState.RUNNING) {
                val phase = tick * 0.4 + idx * 1.1
                val baseCpu = if (idx == 0) 11.5 else 1.4
                val cpu = (baseCpu + abs(sin(phase)) * 4.8).coerceIn(0.2, 95.0).toFloat()

                val limit = c.memoryLimitBytes ?: 1024L * 1024 * 1024
                val baseMem = if (idx == 0) 620.0 else 36.0
                val memMb = (baseMem + cos(phase * 0.7) * (if (idx == 0) 28.0 else 6.0)).coerceAtLeast(12.0)
                val memBytes = (memMb * 1024 * 1024).toLong()
                val memPct = ((memBytes.toDouble() / limit.toDouble()) * 100.0).toFloat()

                val rxDelta = (18_000.0 + abs(sin(phase)) * 95_000.0).toLong()
                val txDelta = (6_000.0 + abs(cos(phase)) * 34_000.0).toLong()
                val brDelta = (12_000.0 + abs(sin(phase * 1.3)) * 60_000.0).toLong()
                val bwDelta = (4_000.0 + abs(cos(phase * 0.8)) * 25_000.0).toLong()

                containers[idx] = c.copy(
                    cpuPercent = cpu,
                    memoryBytes = memBytes,
                    memoryPercent = memPct,
                    netRxBytes = c.netRxBytes?.plus(rxDelta),
                    netTxBytes = c.netTxBytes?.plus(txDelta),
                    blockReadBytes = c.blockReadBytes?.plus(brDelta),
                    blockWriteBytes = c.blockWriteBytes?.plus(bwDelta)
                )
            }
        }
        return containers.toList()
    }

    override suspend fun inspectContainer(id: String): DockerContainerDetails {
        val c = containers.first { it.id == id || it.name == id }
        return DockerContainerDetails(
            id = c.id,
            name = c.name,
            image = c.image,
            createdAt = "2026-12-14T10:12:00Z",
            startedAt = "2026-12-22T06:30:00Z",
            restartPolicy = c.restartPolicy ?: "no",
            restartCount = c.restartCount ?: 0,
            oomKilled = c.oomKilled,
            exitCode = c.exitCode ?: 0,
            health = c.health,
            healthLastOutput = if (c.health == ContainerHealth.HEALTHY) "HTTP 200 OK (11ms)" else null,
            ports = c.ports,
            networks = listOf(ContainerNetwork("${c.composeProject ?: "bridge"}_default", "172.19.0.4")),
            mounts = listOf(
                ContainerMount("/opt/stacks/${c.name}/config", "/config", false, "bind"),
                ContainerMount("/etc/localtime", "/etc/localtime", true, "bind")
            ),
            envMasked = listOf("TZ=Europe/Berlin", "PUID=1000", "API_TOKEN=••••••", "DB_PASSWORD=••••••")
        )
    }

    override suspend fun containerAction(id: String, action: ContainerAction) {
        val idx = containers.indexOfFirst { it.id == id || it.name == id }
        if (idx >= 0) {
            val c = containers[idx]
            containers[idx] = when (action) {
                ContainerAction.START -> c.copy(state = ContainerState.RUNNING, statusText = "Up Just now")
                ContainerAction.STOP -> c.copy(state = ContainerState.EXITED, statusText = "Exited (0) Just now")
                ContainerAction.RESTART -> c.copy(state = ContainerState.RUNNING, statusText = "Up 1 second (restarted)")
            }
        }
    }

    override suspend fun fetchContainerLogs(id: String, tail: Int): List<LogLine> {
        val name = containers.firstOrNull { it.id == id || it.name == id }?.name ?: id
        return listOf(
            LogLine("2026-12-28T12:55:41Z", "stdout", "[$name] Service initialized and listening"),
            LogLine("2026-12-28T12:55:44Z", "stdout", "[$name] Healthcheck OK (12ms)"),
            LogLine("2026-12-28T12:55:47Z", "stderr", "[$name] WARN retrying upstream sync (1/3)"),
            LogLine("2026-12-28T12:55:48Z", "stdout", "[$name] Sync completed successfully (tick $tick)")
        ).takeLast(tail)
    }

    override fun streamContainerLogs(id: String, tail: Int): Flow<LogLine> = flow {
        val name = containers.firstOrNull { it.id == id || it.name == id }?.name ?: id
        fetchContainerLogs(id, tail).forEach { emit(it) }
        var seq = 1L
        while (true) {
            delay(2000L)
            emit(LogLine("+${seq * 2}s", "stdout", "[$name] Heartbeat & worker cycle #$seq OK"))
            seq++
        }
    }

    override suspend fun reboot(sudoPassword: String?) {
        // No-op in Demo mode
    }

    private val services = mutableListOf(
        SystemdService("docker.service", "loaded", "active", "running", "Docker Application Container Engine", "enabled"),
        SystemdService("ssh.service", "loaded", "active", "running", "OpenBSD Secure Shell server", "enabled"),
        SystemdService("pihole-FTL.service", "loaded", "active", "running", "Pi-hole FTL DNS & DHCP daemon", "enabled"),
        SystemdService("avahi-daemon.service", "loaded", "active", "running", "Avahi mDNS/DNS-SD Stack", "enabled"),
        SystemdService("tailscaled.service", "loaded", "active", "running", "Tailscale node agent", "enabled"),
        SystemdService("systemd-journald.service", "loaded", "active", "running", "Journal Logging Service", "static"),
        SystemdService("nginx.service", "loaded", "inactive", "dead", "A high performance web server and reverse proxy", "disabled")
    )

    override suspend fun listServices(): List<SystemdService> = services.toList()

    override suspend fun serviceAction(unit: String, action: ServiceAction, sudoPassword: String?) {
        val idx = services.indexOfFirst { it.unit == unit }
        if (idx >= 0) {
            val s = services[idx]
            services[idx] = when (action) {
                ServiceAction.START, ServiceAction.RESTART, ServiceAction.RELOAD ->
                    s.copy(activeState = "active", subState = "running")
                ServiceAction.STOP ->
                    s.copy(activeState = "inactive", subState = "dead")
                ServiceAction.ENABLE -> s.copy(enabledState = "enabled")
                ServiceAction.DISABLE -> s.copy(enabledState = "disabled")
            }
        }
    }

    override suspend fun fetchServiceLogs(unit: String, tail: Int): List<LogLine> {
        return listOf(
            LogLine("2026-12-28T14:10:02+0100", "stdout", "systemd[1]: Starting $unit..."),
            LogLine("2026-12-28T14:10:03+0100", "stdout", "systemd[1]: Started $unit."),
            LogLine("2026-12-28T14:12:19+0100", "stdout", "$unit: Health check passed (tick $tick)")
        ).takeLast(tail)
    }

    override suspend fun runTerminalCommand(command: String): String {
        val trimmed = command.trim()
        return when (trimmed) {
            "" -> ""
            "help" -> "Available demo commands: uname -a, uptime, whoami, pwd, df -h, free -h, docker ps, systemctl"
            "uname -a" -> "Linux $hostname 6.6.51+rpt-rpi-2712 #1 SMP PREEMPT aarch64 GNU/Linux"
            "uptime" -> " 15:05:12 up 14 days, 6:12,  1 user,  load average: 0.78, 0.72, 0.65"
            "whoami" -> "pi"
            "pwd" -> "/home/pi"
            "df -h" -> "Filesystem      Size  Used Avail Use% Mounted on\n/dev/nvme0n1p2  239G   79G  160G  33% /"
            "free -h" -> "Mem:           8.0Gi       3.9Gi       1.8Gi       4.1Gi available"
            "docker ps" -> "CONTAINER ID   IMAGE                                      STATUS\na1b2c3d4e5f6   ghcr.io/home-assistant/home-assistant    Up 6 days (healthy)"
            "systemctl", "systemctl --failed" -> "0 loaded units listed."
            else -> "bash: $trimmed: simulated command executed"
        }
    }

    private val demoDirs = mutableListOf("/home/pi", "/home/pi/docker", "/home/pi/scripts")
    private val demoFiles = mutableMapOf(
        "/home/pi/README.md" to "# Raspberry Pi 5 Homelab\n\nManaged via Pi-Desk.\n",
        "/home/pi/docker/docker-compose.yml" to "services:\n  homeassistant:\n    image: ghcr.io/home-assistant/home-assistant:stable\n    restart: unless-stopped\n",
        "/home/pi/scripts/backup.sh" to "#!/usr/bin/env bash\nset -euo pipefail\necho \"Backup complete\"\n"
    )

    override suspend fun listDirectory(path: String): DirectoryListing {
        val current = if (path.isBlank() || path.trim() == "~") "/home/pi" else path.trim().trimEnd('/').ifEmpty { "/" }
        val prefix = if (current == "/") "/" else "$current/"
        val entries = mutableListOf<RemoteFileEntry>()

        demoDirs.forEach { d ->
            if (d.startsWith(prefix)) {
                val rest = d.removePrefix(prefix)
                if (rest.isNotEmpty() && !rest.contains('/')) {
                    entries += RemoteFileEntry(rest, d, FileEntryKind.DIRECTORY, 4096L, "drwxr-xr-x", "pi", "2026-12-28T12:00:00")
                }
            }
        }
        demoFiles.forEach { (p, txt) ->
            if (p.startsWith(prefix)) {
                val rest = p.removePrefix(prefix)
                if (rest.isNotEmpty() && !rest.contains('/')) {
                    entries += RemoteFileEntry(rest, p, FileEntryKind.FILE, txt.toByteArray().size.toLong(), "-rw-r--r--", "pi", "2026-12-28T14:30:00")
                }
            }
        }
        entries.sortWith(compareByDescending<RemoteFileEntry> { it.kind == FileEntryKind.DIRECTORY }.thenBy { it.name.lowercase() })
        return DirectoryListing(current, entries)
    }

    override suspend fun readFileText(path: String): String {
        return demoFiles[path] ?: error("File not found: $path")
    }

    override suspend fun writeFileText(path: String, content: String) {
        demoFiles[path] = content
    }

    override suspend fun createDirectory(path: String) {
        val clean = path.trim().trimEnd('/')
        if (!demoDirs.contains(clean)) demoDirs += clean
    }

    override suspend fun deletePath(path: String) {
        val clean = path.trim().trimEnd('/')
        if (clean.isEmpty() || clean == "/" || clean == "/home/pi") return
        demoFiles.remove(clean)
        demoDirs.removeAll { it == clean || it.startsWith("$clean/") }
        demoFiles.keys.removeAll { it.startsWith("$clean/") }
    }

    private val demoGpio = mutableListOf(
        GpioPin(1, null, "3.3V", "PWR", null, null, false),
        GpioPin(2, null, "5V", "PWR", null, null, false),
        GpioPin(3, 2, "GPIO2 (SDA1)", "ALT", true, "UP", true),
        GpioPin(4, null, "5V", "PWR", null, null, false),
        GpioPin(5, 3, "GPIO3 (SCL1)", "ALT", true, "UP", true),
        GpioPin(6, null, "GND", "GND", null, null, false),
        GpioPin(7, 4, "GPIO4", "IN", false, "DOWN", true),
        GpioPin(8, 14, "GPIO14 (TXD)", "ALT", true, "NONE", true),
        GpioPin(9, null, "GND", "GND", null, null, false),
        GpioPin(10, 15, "GPIO15 (RXD)", "ALT", true, "UP", true),
        GpioPin(11, 17, "GPIO17", "OUT", true, "DOWN", true),
        GpioPin(12, 18, "GPIO18", "IN", false, "DOWN", true),
        GpioPin(13, 27, "GPIO27", "OUT", false, "DOWN", true),
        GpioPin(14, null, "GND", "GND", null, null, false),
        GpioPin(15, 22, "GPIO22", "OUT", true, "NONE", true),
        GpioPin(16, 23, "GPIO23", "IN", false, "DOWN", true),
        GpioPin(17, null, "3.3V", "PWR", null, null, false),
        GpioPin(18, 24, "GPIO24", "IN", false, "DOWN", true),
        GpioPin(19, 10, "GPIO10 (MOSI)", "IN", false, "DOWN", true),
        GpioPin(20, null, "GND", "GND", null, null, false),
        GpioPin(21, 9, "GPIO9 (MISO)", "IN", false, "DOWN", true),
        GpioPin(22, 25, "GPIO25", "IN", false, "DOWN", true),
        GpioPin(23, 11, "GPIO11 (SCLK)", "IN", false, "DOWN", true),
        GpioPin(24, 8, "GPIO8 (CE0)", "IN", false, "UP", true),
        GpioPin(25, null, "GND", "GND", null, null, false),
        GpioPin(26, 7, "GPIO7 (CE1)", "IN", false, "UP", true),
        GpioPin(27, 0, "ID_SD (GPIO0)", "ALT", true, "UP", false),
        GpioPin(28, 1, "ID_SC (GPIO1)", "ALT", true, "UP", false),
        GpioPin(29, 5, "GPIO5", "IN", false, "UP", true),
        GpioPin(30, null, "GND", "GND", null, null, false),
        GpioPin(31, 6, "GPIO6", "IN", false, "UP", true),
        GpioPin(32, 12, "GPIO12", "IN", false, "DOWN", true),
        GpioPin(33, 13, "GPIO13", "IN", false, "DOWN", true),
        GpioPin(34, null, "GND", "GND", null, null, false),
        GpioPin(35, 19, "GPIO19", "IN", false, "DOWN", true),
        GpioPin(36, 16, "GPIO16", "IN", false, "DOWN", true),
        GpioPin(37, 26, "GPIO26", "IN", false, "DOWN", true),
        GpioPin(38, 20, "GPIO20", "IN", false, "DOWN", true),
        GpioPin(39, null, "GND", "GND", null, null, false),
        GpioPin(40, 21, "GPIO21", "IN", false, "DOWN", true)
    )

    override suspend fun listGpioPins(): List<GpioPin> = demoGpio.toList()

    private var demoAgentInstalled = false
    private var demoAgentDocker = false

    override suspend fun getAgentStatus(): AgentStatus = AgentStatus(
        installed = demoAgentInstalled,
        running = demoAgentInstalled,
        version = if (demoAgentInstalled) "0.1.0-beta.6" else null,
        bindAddr = if (demoAgentInstalled) "127.0.0.1:9443" else null,
        dockerAccess = demoAgentDocker,
        architecture = "aarch64",
        supported = true
    )

    override suspend fun installAgent(enableDockerGroup: Boolean, sudoPassword: String?): AgentStatus {
        demoAgentInstalled = true
        demoAgentDocker = enableDockerGroup
        return getAgentStatus()
    }

    override suspend fun uninstallAgent(sudoPassword: String?) {
        demoAgentInstalled = false
        demoAgentDocker = false
    }

    override suspend fun initialHistory(): List<SystemMetrics> = generateDemoHistory(System.currentTimeMillis())

    override suspend fun fetchAgentHistory(sudoPassword: String?): List<SystemMetrics> {
        val now = System.currentTimeMillis()
        return generateDemoHistory(now) + pollMetrics()
    }

    private fun generateDemoHistory(nowMs: Long): List<SystemMetrics> {
        val out = ArrayList<SystemMetrics>(340)
        // 5-minute buckets from -24h to -1h (276 points), then 1-minute buckets from -60m to -1m (60 points)
        val minuteOffsets = (1440 downTo 65 step 5).toList() + (60 downTo 1).toList()
        for (minsAgo in minuteOffsets) {
            val ts = nowMs - minsAgo * 60_000L
            val hrsAgo = minsAgo / 60.0
            val diurnal = sin((24.0 - hrsAgo) / 24.0 * Math.PI * 2.0) * 6.0
            val wave = sin(minsAgo * 0.23) * 8.0 + cos(minsAgo * 0.09) * 5.0
            // Realistic temporary workload spikes (~35m ago & ~4h ago)
            val recentSpike = if (minsAgo in 28..42) (1.0 - abs(minsAgo - 35) / 8.0) * 34.0 else 0.0
            val olderSpike = if (minsAgo in 225..255) (1.0 - abs(minsAgo - 240) / 16.0) * 40.0 else 0.0
            val cpu = (31.0 + diurnal + wave + recentSpike + olderSpike).coerceIn(9.0, 89.0).toFloat()
            val temp = (49.5f + (cpu - 30f) * 0.24f + cos(minsAgo * 0.15).toFloat() * 1.1f).coerceIn(40f, 76f)
            val rxRate = (2_200_000.0 + abs(sin(minsAgo * 0.19)) * 7_500_000.0 + recentSpike * 180_000.0 + olderSpike * 210_000.0)
            val txRate = (380_000.0 + abs(cos(minsAgo * 0.13)) * 1_600_000.0 + recentSpike * 35_000.0)
            val ramUsed = (4_050_000_000.0 + sin(minsAgo * 0.11) * 240_000_000.0 + recentSpike * 14_000_000.0).toLong()

            out.add(
                SystemMetrics(
                    timestampUnixMs = ts,
                    cpuTotalPercent = cpu,
                    cpuPerCorePercent = listOf(cpu, cpu, cpu, cpu),
                    loadAvg1m = (0.65f + cpu / 80f),
                    loadAvg5m = 0.72f,
                    loadAvg15m = 0.65f,
                    ramUsedBytes = ramUsed,
                    ramTotalBytes = 8_589_934_592L,
                    disks = listOf(DiskUsage("/", "/dev/nvme0n1p2", 256_000_000_000L, 84_600_000_000L, 171_400_000_000L, 33.05f)),
                    network = listOf(NetworkInterfaceStats("eth0", rxTotal, txTotal, rxRate, txRate)),
                    socTempCelsius = temp,
                    throttling = ThrottlingStatus(0, underVoltageNow = false, throttledNow = false),
                    uptimeSeconds = 14 * 86400L + 6 * 3600L,
                    hostname = hostname,
                    osPrettyName = "Debian GNU/Linux 12 (bookworm)",
                    architecture = "aarch64"
                )
            )
        }
        return out
    }

    override suspend fun fetchAgentAlerts(sudoPassword: String?): List<AlertEvent> = listOf(
        AlertEvent(
            id = "demo-temp-1",
            severity = "warning",
            metric = "soc_temp_celsius",
            message = "SoC temperature reached 74.2°C during container build",
            value = 74.2,
            threshold = 70.0,
            timestampUnixMs = System.currentTimeMillis() - 300_000L
        )
    )

    override suspend fun setGpioPin(bcmGpio: Int, action: GpioPinAction, sudoPassword: String?) {
        val idx = demoGpio.indexOfFirst { it.bcmGpio == bcmGpio }
        if (idx >= 0) {
            val p = demoGpio[idx]
            demoGpio[idx] = when (action) {
                GpioPinAction.SET_HIGH -> p.copy(mode = "OUT", level = true)
                GpioPinAction.SET_LOW -> p.copy(mode = "OUT", level = false)
                GpioPinAction.SET_INPUT -> p.copy(mode = "IN")
                GpioPinAction.SET_OUTPUT -> p.copy(mode = "OUT")
            }
        }
    }
}
