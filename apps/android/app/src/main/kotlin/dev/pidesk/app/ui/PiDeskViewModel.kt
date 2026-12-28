package dev.pidesk.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pidesk.app.data.DemoHostSession
import dev.pidesk.app.data.HostSession
import dev.pidesk.app.data.HostStore
import dev.pidesk.app.data.MdnsDiscoveryManager
import dev.pidesk.app.data.SecretStore
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.ContainerAction
import dev.pidesk.app.model.ContainerMetricPoint
import dev.pidesk.app.model.DiscoveredHost
import dev.pidesk.app.model.DockerContainer
import dev.pidesk.app.model.DockerContainerDetails
import dev.pidesk.app.model.HostProfile
import dev.pidesk.app.model.LogLine
import dev.pidesk.app.model.ProcessInfo
import dev.pidesk.app.model.SystemMetrics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

enum class NavTab { OVERVIEW, PROCESSES, DOCKER }

data class PiDeskUiState(
    val hosts: List<HostProfile> = listOf(
        HostProfile(
            id = "demo-pi5",
            name = "Demo Pi 5 (Homelab)",
            hostname = "pi5-homelab.local",
            mode = ConnectionMode.DEMO
        )
    ),
    val selectedHostId: String = "demo-pi5",
    val activeTab: NavTab = NavTab.OVERVIEW,
    val metrics: SystemMetrics? = null,
    val history: List<SystemMetrics> = emptyList(),
    val processes: List<ProcessInfo> = emptyList(),
    val containers: List<DockerContainer> = emptyList(),
    val containerHistory: Map<String, List<ContainerMetricPoint>> = emptyMap(),
    val selectedContainerId: String? = null,
    val selectedContainerDetails: DockerContainerDetails? = null,
    val containerLogs: List<LogLine> = emptyList(),
    val logsPaused: Boolean = false,
    val discoveredHosts: List<DiscoveredHost> = emptyList(),
    val errorMessage: String? = null
) {
    val selectedHost: HostProfile? get() = hosts.firstOrNull { it.id == selectedHostId }
}

class PiDeskViewModel(application: Application) : AndroidViewModel(application) {
    private val hostStore = HostStore(application)
    private val secretStore = SecretStore(application)
    private val _uiState = MutableStateFlow(PiDeskUiState(hosts = hostStore.loadHosts()))
    val uiState: StateFlow<PiDeskUiState> = _uiState.asStateFlow()

    private data class CounterSnap(val tsMs: Long, val rx: Long, val tx: Long, val br: Long, val bw: Long)

    private val mdns = MdnsDiscoveryManager(application)
    private var session: HostSession? = null
    private var pollJob: Job? = null
    private var logStreamJob: Job? = null
    private val prevContainerCounters = mutableMapOf<String, CounterSnap>()

    init {
        mdns.start()
        viewModelScope.launch {
            mdns.discovered.collect { list ->
                _uiState.update { it.copy(discoveredHosts = list) }
            }
        }
        connectSelectedHost()
    }

    fun selectTab(tab: NavTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectHost(id: String) {
        prevContainerCounters.clear()
        _uiState.update { it.copy(selectedHostId = id, metrics = null, history = emptyList(), containerHistory = emptyMap()) }
        connectSelectedHost()
    }

    fun addHost(name: String, hostname: String, port: Int, username: String, authKind: AuthKind, secret: String = "") {
        val profile = HostProfile(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { hostname },
            hostname = hostname,
            port = port,
            username = username,
            mode = ConnectionMode.SSH,
            authKind = authKind
        )
        if (secret.isNotBlank()) {
            secretStore.saveSecret("ssh:${profile.id}", secret)
        }
        val nextHosts = _uiState.value.hosts + profile
        hostStore.saveHosts(nextHosts)
        _uiState.update { it.copy(hosts = nextHosts, selectedHostId = profile.id) }
        connectSelectedHost()
    }

    fun removeHost(id: String) {
        if (id == hostStore.defaultDemoHost.id) return
        val nextHosts = _uiState.value.hosts.filterNot { it.id == id }
        hostStore.saveHosts(nextHosts)
        val nextSelected = if (_uiState.value.selectedHostId == id) hostStore.defaultDemoHost.id else _uiState.value.selectedHostId
        _uiState.update { it.copy(hosts = nextHosts, selectedHostId = nextSelected) }
        if (nextSelected != _uiState.value.selectedHostId || session == null) {
            connectSelectedHost()
        }
    }

    fun killProcess(pid: Int, force: Boolean) {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.killProcess(pid, force) }
                .onSuccess { refreshLists(current) }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun performContainerAction(id: String, action: ContainerAction) {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.containerAction(id, action) }
                .onSuccess { refreshLists(current) }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun selectContainerLogs(id: String?) {
        logStreamJob?.cancel()
        _uiState.update { it.copy(selectedContainerId = id, selectedContainerDetails = null, containerLogs = emptyList()) }
        val current = session ?: return
        if (id != null) {
            viewModelScope.launch {
                runCatching { current.inspectContainer(id) }
                    .onSuccess { details -> _uiState.update { it.copy(selectedContainerDetails = details) } }
            }
            logStreamJob = viewModelScope.launch {
                current.streamContainerLogs(id, 200).collect { line ->
                    if (!_uiState.value.logsPaused) {
                        _uiState.update { state ->
                            state.copy(containerLogs = (state.containerLogs + line).takeLast(1000))
                        }
                    }
                }
            }
        }
    }

    fun toggleLogsPaused() {
        _uiState.update { it.copy(logsPaused = !it.logsPaused) }
    }

    fun rebootHost() {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.reboot() }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    private fun connectSelectedHost() {
        pollJob?.cancel()
        logStreamJob?.cancel()
        val host = _uiState.value.selectedHost ?: return
        session = DemoHostSession(host.hostname)
        if (host.mode == ConnectionMode.SSH) {
            _uiState.update {
                it.copy(
                    errorMessage = "SSH native libs not bundled yet — running Demo simulator for ${host.hostname}. Run scripts/build-android-ffi.sh for live SSH."
                )
            }
        } else {
            _uiState.update { it.copy(errorMessage = null) }
        }

        pollJob = viewModelScope.launch {
            val active = session ?: return@launch
            while (isActive) {
                runCatching { active.pollMetrics() }.onSuccess { sample ->
                    _uiState.update { state ->
                        val nextHist = (state.history + sample).takeLast(150)
                        state.copy(metrics = sample, history = nextHist)
                    }
                }
                refreshLists(active)
                delay(2000L)
            }
        }
    }

    private suspend fun refreshLists(active: HostSession) {
        val procs = runCatching { active.listProcesses() }.getOrNull()
        val conts = runCatching { active.listContainers() }.getOrNull()
        val now = System.currentTimeMillis()
        _uiState.update { state ->
            val nextContainerHist = if (conts != null) {
                val mutable = state.containerHistory.toMutableMap()
                conts.forEach { c ->
                    val rx = c.netRxBytes ?: 0L
                    val tx = c.netTxBytes ?: 0L
                    val br = c.blockReadBytes ?: 0L
                    val bw = c.blockWriteBytes ?: 0L
                    val prev = prevContainerCounters[c.id]
                    val (rxRate, txRate, brRate, bwRate) = if (prev != null) {
                        val dt = ((now - prev.tsMs) / 1000.0).coerceAtLeast(0.5)
                        listOf(
                            if (rx >= prev.rx) (rx - prev.rx) / dt else 0.0,
                            if (tx >= prev.tx) (tx - prev.tx) / dt else 0.0,
                            if (br >= prev.br) (br - prev.br) / dt else 0.0,
                            if (bw >= prev.bw) (bw - prev.bw) / dt else 0.0
                        )
                    } else {
                        listOf(0.0, 0.0, 0.0, 0.0)
                    }
                    prevContainerCounters[c.id] = CounterSnap(now, rx, tx, br, bw)

                    val point = ContainerMetricPoint(
                        timestampMs = now,
                        cpuPercent = c.cpuPercent ?: 0f,
                        memoryPercent = c.memoryPercent ?: 0f,
                        memoryBytes = c.memoryBytes ?: 0L,
                        netRxPerSec = rxRate,
                        netTxPerSec = txRate,
                        blockReadPerSec = brRate,
                        blockWritePerSec = bwRate,
                        pids = c.pids ?: 0
                    )
                    mutable[c.id] = ((mutable[c.id] ?: emptyList()) + point).takeLast(150)
                }
                mutable
            } else {
                state.containerHistory
            }

            state.copy(
                processes = procs ?: state.processes,
                containers = conts ?: state.containers,
                containerHistory = nextContainerHist
            )
        }
    }

    override fun onCleared() {
        mdns.stop()
        super.onCleared()
    }
}
