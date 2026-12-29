package dev.pidesk.app.data

import dev.pidesk.app.model.AgentStatus
import dev.pidesk.app.model.AlertEvent
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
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
import dev.pidesk.app.model.HostProfile
import dev.pidesk.app.model.LogLine
import dev.pidesk.app.model.NetworkInterfaceStats
import dev.pidesk.app.model.ProcessInfo
import dev.pidesk.app.model.RemoteFileEntry
import dev.pidesk.app.model.ServiceAction
import dev.pidesk.app.model.SystemMetrics
import dev.pidesk.app.model.SystemdService
import dev.pidesk.app.model.ThrottlingStatus
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import uniffi.pidesk_ffi.FfiAgentInstallOptions
import uniffi.pidesk_ffi.FfiAuthMethod
import uniffi.pidesk_ffi.FfiConnectionMode
import uniffi.pidesk_ffi.FfiContainerAction
import uniffi.pidesk_ffi.FfiContainerHealth
import uniffi.pidesk_ffi.FfiContainerState
import uniffi.pidesk_ffi.FfiException
import uniffi.pidesk_ffi.FfiFileEntryKind
import uniffi.pidesk_ffi.FfiGpioPinAction
import uniffi.pidesk_ffi.FfiHostProfile
import uniffi.pidesk_ffi.FfiProcessSignal
import uniffi.pidesk_ffi.FfiServiceAction
import uniffi.pidesk_ffi.FfiSystemAction
import uniffi.pidesk_ffi.FfiSystemMetrics
import uniffi.pidesk_ffi.FfiTerminalSession
import uniffi.pidesk_ffi.PiDeskSession

object FfiSessionFactory {
    suspend fun connectSsh(
        profile: HostProfile,
        secret: String?,
        privateKeyPem: String?,
        expectedFingerprint: String?,
        resolvedHostnameOverride: String? = null
    ): SshConnectResult = withContext(Dispatchers.IO) {
        try {
            val resolvedHost = resolvedHostnameOverride?.takeIf { it.isNotBlank() }
                ?: if (profile.hostname.endsWith(".local", ignoreCase = true)) {
                    runCatching {
                        InetAddress.getAllByName(profile.hostname)
                            .firstOrNull { it is Inet4Address }
                            ?.hostAddress
                    }.getOrNull() ?: profile.hostname
                } else {
                    profile.hostname
                }

            val ffiProfile = FfiHostProfile(
                id = profile.id,
                name = profile.name,
                hostname = resolvedHost,
                port = profile.port.toUShort(),
                username = profile.username,
                mode = when (profile.mode) {
                    ConnectionMode.SSH -> FfiConnectionMode.SSH
                    ConnectionMode.AGENT -> FfiConnectionMode.AGENT
                    ConnectionMode.DEMO -> FfiConnectionMode.DEMO
                },
                authMethod = when (profile.authKind) {
                    AuthKind.SSH_KEY -> FfiAuthMethod.SshKey(
                        keyPath = null,
                        hasPassphrase = !secret.isNullOrEmpty()
                    )
                    AuthKind.PASSWORD -> FfiAuthMethod.Password
                },
                saveSudoPassword = profile.saveSudoPassword
            )

            val expectedFp = expectedFingerprint?.takeIf { it.isNotEmpty() }
            val cleanSecret = secret?.takeIf { it.isNotEmpty() }

            val session = when (profile.authKind) {
                AuthKind.SSH_KEY -> {
                    val pem = privateKeyPem?.trim()
                    if (pem.isNullOrEmpty()) {
                        return@withContext SshConnectResult.Failed(
                            "No SSH private key saved for this host. Add a private key or use Password authentication."
                        )
                    }
                    PiDeskSession.newSshWithPem(
                        profile = ffiProfile,
                        privateKeyPem = pem,
                        passphrase = cleanSecret,
                        expectedFingerprint = expectedFp
                    )
                }
                AuthKind.PASSWORD -> {
                    PiDeskSession.newSsh(
                        profile = ffiProfile,
                        secret = cleanSecret,
                        expectedFingerprint = expectedFp
                    )
                }
            }
            SshConnectResult.Connected(UniFfiHostSession(session))
        } catch (e: FfiException.HostKeyUnknown) {
            SshConnectResult.HostKeyUnknown(e.fingerprint, e.algorithm)
        } catch (e: FfiException.HostKeyChanged) {
            SshConnectResult.HostKeyChanged(e.expectedFingerprint, e.actualFingerprint, e.algorithm)
        } catch (e: Throwable) {
            SshConnectResult.Failed(e.message ?: "SSH connection failed")
        }
    }
}

class UniFfiHostSession(private val native: PiDeskSession) : HostSession {
    @Volatile
    private var terminal: FfiTerminalSession? = null

    private fun toDomainMetrics(m: FfiSystemMetrics): SystemMetrics = SystemMetrics(
        timestampUnixMs = m.timestampUnixMs.toLong(),
        cpuTotalPercent = m.cpuTotalPercent,
        cpuPerCorePercent = m.cpuPerCorePercent,
        loadAvg1m = m.loadAvg1m,
        loadAvg5m = m.loadAvg5m,
        loadAvg15m = m.loadAvg15m,
        ramUsedBytes = m.ramUsedBytes.toLong(),
        ramTotalBytes = m.ramTotalBytes.toLong(),
        disks = m.disks.map {
            DiskUsage(
                mountPoint = it.mountPoint,
                filesystem = it.filesystem,
                totalBytes = it.totalBytes.toLong(),
                usedBytes = it.usedBytes.toLong(),
                availableBytes = it.availableBytes.toLong(),
                usedPercent = it.usedPercent
            )
        },
        network = m.network.map {
            NetworkInterfaceStats(
                iface = it.`interface`,
                rxBytesTotal = it.rxBytesTotal.toLong(),
                txBytesTotal = it.txBytesTotal.toLong(),
                rxBytesPerSec = it.rxBytesPerSec,
                txBytesPerSec = it.txBytesPerSec
            )
        },
        socTempCelsius = m.socTempCelsius,
        throttling = m.throttling?.let {
            ThrottlingStatus(
                rawFlags = it.rawFlags.toInt(),
                underVoltageNow = it.underVoltageNow,
                throttledNow = it.throttledNow
            )
        },
        uptimeSeconds = m.uptimeSeconds.toLong(),
        hostname = m.hostname,
        osPrettyName = m.osPrettyName,
        architecture = m.architecture
    )

    override suspend fun pollMetrics(): SystemMetrics = withContext(Dispatchers.IO) {
        toDomainMetrics(native.pollMetrics())
    }

    override suspend fun listProcesses(): List<ProcessInfo> = withContext(Dispatchers.IO) {
        native.listProcesses().map {
            ProcessInfo(
                pid = it.pid.toInt(),
                name = it.name,
                command = it.command,
                user = it.user,
                cpuPercent = it.cpuPercent,
                memoryBytes = it.memoryBytes.toLong()
            )
        }
    }

    override suspend fun killProcess(pid: Int, force: Boolean) = withContext(Dispatchers.IO) {
        val sig = if (force) FfiProcessSignal.SIG_KILL else FfiProcessSignal.SIG_TERM
        native.killProcess(pid.toUInt(), sig)
    }

    override suspend fun listContainers(): List<DockerContainer> = withContext(Dispatchers.IO) {
        native.listContainers().map {
            DockerContainer(
                id = it.id,
                name = it.name,
                image = it.image,
                state = when (it.state) {
                    FfiContainerState.RUNNING -> ContainerState.RUNNING
                    FfiContainerState.PAUSED -> ContainerState.PAUSED
                    FfiContainerState.RESTARTING -> ContainerState.RESTARTING
                    FfiContainerState.EXITED -> ContainerState.EXITED
                    FfiContainerState.DEAD -> ContainerState.DEAD
                    FfiContainerState.CREATED -> ContainerState.CREATED
                    FfiContainerState.UNKNOWN -> ContainerState.UNKNOWN
                },
                statusText = it.statusText,
                composeProject = it.composeProject,
                composeService = it.composeService,
                health = when (it.health) {
                    FfiContainerHealth.HEALTHY -> ContainerHealth.HEALTHY
                    FfiContainerHealth.UNHEALTHY -> ContainerHealth.UNHEALTHY
                    FfiContainerHealth.STARTING -> ContainerHealth.STARTING
                    FfiContainerHealth.NONE -> ContainerHealth.NONE
                },
                cpuPercent = it.cpuPercent,
                memoryBytes = it.memoryBytes?.toLong(),
                memoryLimitBytes = it.memoryLimitBytes?.toLong(),
                memoryPercent = it.memoryPercent,
                netRxBytes = it.netRxBytes?.toLong(),
                netTxBytes = it.netTxBytes?.toLong(),
                blockReadBytes = it.blockReadBytes?.toLong(),
                blockWriteBytes = it.blockWriteBytes?.toLong(),
                pids = it.pids?.toInt(),
                restartCount = it.restartCount?.toInt(),
                restartPolicy = it.restartPolicy,
                oomKilled = it.oomKilled,
                exitCode = it.exitCode,
                ports = it.ports
            )
        }
    }

    override suspend fun inspectContainer(id: String): DockerContainerDetails = withContext(Dispatchers.IO) {
        val d = native.inspectContainer(id)
        DockerContainerDetails(
            id = d.id,
            name = d.name,
            image = d.image,
            createdAt = d.createdAt,
            startedAt = d.startedAt,
            restartPolicy = d.restartPolicy,
            restartCount = d.restartCount.toInt(),
            oomKilled = d.oomKilled,
            exitCode = d.exitCode,
            health = when (d.health) {
                FfiContainerHealth.HEALTHY -> ContainerHealth.HEALTHY
                FfiContainerHealth.UNHEALTHY -> ContainerHealth.UNHEALTHY
                FfiContainerHealth.STARTING -> ContainerHealth.STARTING
                FfiContainerHealth.NONE -> ContainerHealth.NONE
            },
            healthLastOutput = d.healthLastOutput,
            ports = d.ports,
            networks = d.networks.map { ContainerNetwork(it.name, it.ipAddress) },
            mounts = d.mounts.map { ContainerMount(it.source, it.destination, it.readOnly, it.mountType) },
            envMasked = d.envMasked
        )
    }

    override suspend fun containerAction(id: String, action: ContainerAction) = withContext(Dispatchers.IO) {
        val act = when (action) {
            ContainerAction.START -> FfiContainerAction.START
            ContainerAction.STOP -> FfiContainerAction.STOP
            ContainerAction.RESTART -> FfiContainerAction.RESTART
        }
        native.containerAction(id, act)
    }

    override suspend fun fetchContainerLogs(id: String, tail: Int): List<LogLine> = withContext(Dispatchers.IO) {
        native.fetchContainerLogs(id, tail.toUInt()).map {
            LogLine(timestamp = it.timestamp, stream = it.stream, message = it.message)
        }
    }

    override fun streamContainerLogs(id: String, tail: Int): Flow<LogLine> = flow {
        val stream = native.openLogStream(id, tail.toUInt())
        try {
            while (currentCoroutineContext().isActive && !stream.isClosed()) {
                val batch = stream.nextBatch(64u, 250u)
                for (line in batch) {
                    emit(LogLine(timestamp = line.timestamp, stream = line.stream, message = line.message))
                }
                if (batch.isEmpty()) {
                    delay(100)
                }
            }
        } finally {
            stream.stop()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun listServices(): List<SystemdService> = withContext(Dispatchers.IO) {
        native.listServices().map {
            SystemdService(
                unit = it.unit,
                loadState = it.loadState,
                activeState = it.activeState,
                subState = it.subState,
                description = it.description,
                enabledState = it.enabledState
            )
        }
    }

    override suspend fun serviceAction(unit: String, action: ServiceAction, sudoPassword: String?) = withContext(Dispatchers.IO) {
        val act = when (action) {
            ServiceAction.START -> FfiServiceAction.START
            ServiceAction.STOP -> FfiServiceAction.STOP
            ServiceAction.RESTART -> FfiServiceAction.RESTART
            ServiceAction.RELOAD -> FfiServiceAction.RELOAD
            ServiceAction.ENABLE -> FfiServiceAction.ENABLE
            ServiceAction.DISABLE -> FfiServiceAction.DISABLE
        }
        try {
            native.serviceAction(unit, act, sudoPassword)
        } catch (e: FfiException.SudoRequired) {
            throw SudoRequiredException(e.msg)
        }
    }

    override suspend fun fetchServiceLogs(unit: String, tail: Int): List<LogLine> = withContext(Dispatchers.IO) {
        native.fetchServiceLogs(unit, tail.toUInt()).map {
            LogLine(timestamp = it.timestamp, stream = it.stream, message = it.message)
        }
    }

    override suspend fun runTerminalCommand(command: String): String = withContext(Dispatchers.IO) {
        val term = terminal?.takeIf { !it.isClosed() }
            ?: native.openTerminal(100u, 30u).also {
                terminal = it
                it.readOutput(250u)
            }
        term.writeText("$command\n")
        val sb = StringBuilder()
        repeat(4) { idx ->
            val chunk = term.readOutput(if (idx == 0) 400u else 150u)
            if (chunk.isNotEmpty()) {
                sb.append(chunk.toString(Charsets.UTF_8))
            } else if (idx > 0) {
                return@repeat
            }
        }
        sb.toString().trimEnd()
    }

    override suspend fun listDirectory(path: String): DirectoryListing = withContext(Dispatchers.IO) {
        val listing = native.listDirectory(path)
        DirectoryListing(
            currentPath = listing.currentPath,
            entries = listing.entries.map {
                RemoteFileEntry(
                    name = it.name,
                    path = it.path,
                    kind = when (it.kind) {
                        FfiFileEntryKind.DIRECTORY -> FileEntryKind.DIRECTORY
                        FfiFileEntryKind.FILE -> FileEntryKind.FILE
                        FfiFileEntryKind.SYMLINK -> FileEntryKind.SYMLINK
                        FfiFileEntryKind.OTHER -> FileEntryKind.OTHER
                    },
                    sizeBytes = it.sizeBytes.toLong(),
                    permissions = it.permissions,
                    owner = it.owner,
                    modifiedAt = it.modifiedAt
                )
            }
        )
    }

    override suspend fun readFileText(path: String): String = withContext(Dispatchers.IO) {
        native.readFileBytes(path, 512_000u).toString(Charsets.UTF_8)
    }

    override suspend fun writeFileText(path: String, content: String) = withContext(Dispatchers.IO) {
        native.writeFileBytes(path, content.toByteArray(Charsets.UTF_8))
    }

    override suspend fun createDirectory(path: String) = withContext(Dispatchers.IO) {
        native.createDirectory(path)
    }

    override suspend fun deletePath(path: String) = withContext(Dispatchers.IO) {
        native.deletePath(path)
    }

    override suspend fun listGpioPins(): List<GpioPin> = withContext(Dispatchers.IO) {
        native.listGpioPins().map {
            GpioPin(
                physicalPin = it.physicalPin.toInt(),
                bcmGpio = it.bcmGpio?.toInt(),
                name = it.name,
                mode = it.mode,
                level = it.level,
                pull = it.pull,
                controllable = it.controllable
            )
        }
    }

    override suspend fun setGpioPin(bcmGpio: Int, action: GpioPinAction, sudoPassword: String?) = withContext(Dispatchers.IO) {
        val act = when (action) {
            GpioPinAction.SET_HIGH -> FfiGpioPinAction.SET_HIGH
            GpioPinAction.SET_LOW -> FfiGpioPinAction.SET_LOW
            GpioPinAction.SET_INPUT -> FfiGpioPinAction.SET_INPUT
            GpioPinAction.SET_OUTPUT -> FfiGpioPinAction.SET_OUTPUT
        }
        try {
            native.setGpioPin(bcmGpio.toUByte(), act, sudoPassword)
        } catch (e: FfiException.SudoRequired) {
            throw SudoRequiredException(e.msg)
        }
    }

    override suspend fun reboot(sudoPassword: String?) = withContext(Dispatchers.IO) {
        try {
            native.systemAction(FfiSystemAction.REBOOT, sudoPassword)
        } catch (e: FfiException.SudoRequired) {
            throw SudoRequiredException(e.msg)
        }
    }

    override suspend fun getAgentStatus(): AgentStatus = withContext(Dispatchers.IO) {
        val st = native.getAgentStatus()
        AgentStatus(
            installed = st.installed,
            running = st.running,
            version = st.version,
            bindAddr = st.bindAddr,
            dockerAccess = st.dockerAccess,
            architecture = st.architecture,
            supported = st.supported
        )
    }

    override suspend fun installAgent(enableDockerGroup: Boolean, sudoPassword: String?): AgentStatus =
        withContext(Dispatchers.IO) {
            try {
                val opts = FfiAgentInstallOptions(version = null, enableDockerGroup = enableDockerGroup)
                val st = native.installAgent(opts, sudoPassword)
                AgentStatus(
                    installed = st.installed,
                    running = st.running,
                    version = st.version,
                    bindAddr = st.bindAddr,
                    dockerAccess = st.dockerAccess,
                    architecture = st.architecture,
                    supported = st.supported
                )
            } catch (e: FfiException.SudoRequired) {
                throw SudoRequiredException(e.msg)
            }
        }

    override suspend fun uninstallAgent(sudoPassword: String?) = withContext(Dispatchers.IO) {
        try {
            native.uninstallAgent(sudoPassword)
        } catch (e: FfiException.SudoRequired) {
            throw SudoRequiredException(e.msg)
        }
    }

    override suspend fun fetchAgentHistory(sudoPassword: String?): List<SystemMetrics> =
        withContext(Dispatchers.IO) {
            try {
                native.fetchAgentHistory(sudoPassword).map(::toDomainMetrics)
            } catch (e: FfiException.SudoRequired) {
                throw SudoRequiredException(e.msg)
            }
        }

    override suspend fun fetchAgentAlerts(sudoPassword: String?): List<AlertEvent> =
        withContext(Dispatchers.IO) {
            try {
                native.fetchAgentAlerts(sudoPassword).map {
                    AlertEvent(
                        id = it.id,
                        severity = it.severity,
                        metric = it.metric,
                        message = it.message,
                        value = it.value,
                        threshold = it.threshold,
                        timestampUnixMs = it.timestampUnixMs.toLong()
                    )
                }
            } catch (e: FfiException.SudoRequired) {
                throw SudoRequiredException(e.msg)
            }
        }

    override fun disconnect() {
        val currentTerminal = terminal
        terminal = null
        runCatching { currentTerminal?.stop() }
        runCatching { native.disconnect() }
    }
}
