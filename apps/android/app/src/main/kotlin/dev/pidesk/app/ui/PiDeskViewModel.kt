package dev.pidesk.app.ui

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pidesk.app.BuildConfig
import dev.pidesk.app.data.AvailableUpdate
import dev.pidesk.app.data.DemoHostSession
import dev.pidesk.app.data.FfiSessionFactory
import dev.pidesk.app.data.HostExportCrypto
import dev.pidesk.app.data.HostKeyPrompt
import dev.pidesk.app.data.HostSession
import dev.pidesk.app.data.HostStore
import dev.pidesk.app.data.MdnsDiscoveryManager
import dev.pidesk.app.data.MetricsHistoryStore
import dev.pidesk.app.data.SecretStore
import dev.pidesk.app.data.SshConnectResult
import dev.pidesk.app.data.SudoRequiredException
import dev.pidesk.app.data.UpdateChecker
import dev.pidesk.app.model.AgentStatus
import dev.pidesk.app.model.AlertEvent
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.ContainerAction
import dev.pidesk.app.model.ContainerMetricPoint
import dev.pidesk.app.model.DiscoveredHost
import dev.pidesk.app.model.DockerContainer
import dev.pidesk.app.model.DockerContainerDetails
import dev.pidesk.app.model.HostProfile
import dev.pidesk.app.model.GpioPin
import dev.pidesk.app.model.GpioPinAction
import dev.pidesk.app.model.HistoryRange
import dev.pidesk.app.model.LogLine
import dev.pidesk.app.model.ProcessInfo
import dev.pidesk.app.model.RemoteFileEntry
import dev.pidesk.app.model.ServiceAction
import dev.pidesk.app.model.SystemMetrics
import dev.pidesk.app.model.SystemdService
import dev.pidesk.app.model.compactSystemMetricsForMemory
import dev.pidesk.app.model.mergeSystemMetricsHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

enum class NavTab { OVERVIEW, PROCESSES, DOCKER, SERVICES, TOOLS }
enum class ToolsSubTab { TERMINAL, FILES, GPIO, AGENT }
enum class ThemeMode { SYSTEM, DARK, LIGHT }

sealed class PendingSudoAction {
    data class Service(val unit: String, val action: ServiceAction) : PendingSudoAction()
    data class Gpio(val bcmGpio: Int, val action: GpioPinAction) : PendingSudoAction()
    data object Reboot : PendingSudoAction()
    data class InstallAgent(val enableDockerGroup: Boolean) : PendingSudoAction()
    data object UninstallAgent : PendingSudoAction()
    data object FetchAgentData : PendingSudoAction()
}

data class PiDeskUiState(
    val hosts: List<HostProfile> = emptyList(),
    val selectedHostId: String? = null,
    val activeTab: NavTab = NavTab.OVERVIEW,
    val metrics: SystemMetrics? = null,
    val history: List<SystemMetrics> = emptyList(),
    val historyRange: HistoryRange = HistoryRange.H1,
    val hasAgentHistory: Boolean = false,
    val processes: List<ProcessInfo> = emptyList(),
    val containers: List<DockerContainer> = emptyList(),
    val containerHistory: Map<String, List<ContainerMetricPoint>> = emptyMap(),
    val selectedContainerId: String? = null,
    val selectedContainerDetails: DockerContainerDetails? = null,
    val containerLogs: List<LogLine> = emptyList(),
    val logsPaused: Boolean = false,
    val services: List<SystemdService> = emptyList(),
    val selectedServiceUnit: String? = null,
    val serviceLogs: List<LogLine> = emptyList(),
    val terminalLines: List<String> = emptyList(),
    val toolsSubTab: ToolsSubTab = ToolsSubTab.TERMINAL,
    val currentRemotePath: String = "~",
    val fileEntries: List<RemoteFileEntry> = emptyList(),
    val selectedFileEntry: RemoteFileEntry? = null,
    val selectedFileText: String? = null,
    val gpioPins: List<GpioPin> = emptyList(),
    val agentStatus: AgentStatus? = null,
    val isLoadingAgentStatus: Boolean = false,
    val agentStatusError: String? = null,
    val isInstallingAgent: Boolean = false,
    val isLoadingAgentData: Boolean = false,
    val agentHistory: List<SystemMetrics> = emptyList(),
    val agentAlerts: List<AlertEvent> = emptyList(),
    val discoveredHosts: List<DiscoveredHost> = emptyList(),
    val isScanningLan: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val availableUpdate: AvailableUpdate? = null,
    val updateCheckEnabled: Boolean = true,
    val pendingHostKeyPrompt: HostKeyPrompt? = null,
    val pendingSudoAction: PendingSudoAction? = null,
    val isConnecting: Boolean = false,
    val needsLocalNetworkPermission: Boolean = false,
    val errorMessage: String? = null
) {
    val selectedHost: HostProfile? get() = hosts.firstOrNull { it.id == selectedHostId }
}

class PiDeskViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("pidesk_prefs", Context.MODE_PRIVATE)
    private val hostStore = HostStore(application)
    private val secretStore = SecretStore(application)
    private val historyStore = MetricsHistoryStore(application)
    private val _uiState = MutableStateFlow(
        run {
            val initialHosts = hostStore.loadHosts()
            PiDeskUiState(
                hosts = initialHosts,
                selectedHostId = initialHosts.firstOrNull()?.id,
                themeMode = runCatching {
                    ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
                }.getOrDefault(ThemeMode.SYSTEM),
                dynamicColor = prefs.getBoolean("dynamic_color", true),
                updateCheckEnabled = BuildConfig.ENABLE_UPDATE_CHECK && prefs.getBoolean("update_check_enabled", true)
            )
        }
    )
    val uiState: StateFlow<PiDeskUiState> = _uiState.asStateFlow()

    private data class CounterSnap(val tsMs: Long, val rx: Long, val tx: Long, val br: Long, val bw: Long)

    private val mdns = MdnsDiscoveryManager(application)
    private var session: HostSession? = null
    private var connectJob: Job? = null
    private var pollJob: Job? = null
    private var logStreamJob: Job? = null
    private var agentStatusJob: Job? = null
    private var agentActionJob: Job? = null
    private var agentDataJob: Job? = null
    private var discoveryStarted = false
    private var lastPersistMs = 0L
    private val prevContainerCounters = mutableMapOf<String, CounterSnap>()

    companion object {
        private const val API_ANDROID_17 = 37
        private const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }

    private fun hasLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < API_ANDROID_17) return true
        return ContextCompat.checkSelfPermission(
            getApplication(),
            PERMISSION_ACCESS_LOCAL_NETWORK
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun disconnectAsync(old: HostSession?) {
        if (old == null) return
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { old.disconnect() }
        }
    }

    init {
        viewModelScope.launch {
            mdns.discovered.collect { list ->
                _uiState.update { it.copy(discoveredHosts = list) }
            }
        }
        val localNetGranted = hasLocalNetworkPermission()
        _uiState.update { it.copy(needsLocalNetworkPermission = !localNetGranted) }
        if (localNetGranted) {
            discoveryStarted = true
            mdns.start()
            scanLan()
            connectSelectedHost()
        } else if (_uiState.value.selectedHost?.mode == ConnectionMode.DEMO) {
            connectSelectedHost()
        }
        if (BuildConfig.ENABLE_UPDATE_CHECK && _uiState.value.updateCheckEnabled) {
            checkForUpdates()
        }
    }

    fun onLocalNetworkPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(needsLocalNetworkPermission = !granted) }
        if (granted) {
            if (!discoveryStarted) {
                discoveryStarted = true
                mdns.start()
            }
            scanLan()
            if (session == null && _uiState.value.selectedHost != null) {
                connectSelectedHost()
            }
        }
    }

    fun refreshLocalNetworkPermission() {
        val granted = hasLocalNetworkPermission()
        if (granted && _uiState.value.needsLocalNetworkPermission) {
            onLocalNetworkPermissionResult(true)
        } else if (!granted && !_uiState.value.needsLocalNetworkPermission) {
            _uiState.update { it.copy(needsLocalNetworkPermission = true) }
        }
    }

    fun checkForUpdates() {
        if (!BuildConfig.ENABLE_UPDATE_CHECK) return
        viewModelScope.launch {
            val latest = UpdateChecker.checkLatest(BuildConfig.VERSION_NAME) ?: return@launch
            val dismissed = prefs.getString("dismissed_update_version", null)
            if (latest.version != dismissed) {
                _uiState.update { it.copy(availableUpdate = latest) }
            }
        }
    }

    fun dismissAvailableUpdate() {
        _uiState.value.availableUpdate?.let {
            prefs.edit().putString("dismissed_update_version", it.version).apply()
        }
        _uiState.update { it.copy(availableUpdate = null) }
    }

    fun disableUpdateChecks() {
        prefs.edit().putBoolean("update_check_enabled", false).apply()
        _uiState.update { it.copy(updateCheckEnabled = false, availableUpdate = null) }
    }

    fun scanLan() {
        if (_uiState.value.needsLocalNetworkPermission) return
        mdns.retryUnresolved()
        if (_uiState.value.isScanningLan) return
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningLan = true) }
            runCatching { mdns.scanLanSsh() }
            _uiState.update { it.copy(isScanningLan = false) }
        }
    }

    fun resolveDiscoveredHost(hostname: String) {
        if (_uiState.value.needsLocalNetworkPermission) return
        if (!hostname.endsWith(".local", ignoreCase = true)) return
        viewModelScope.launch {
            mdns.resolveLocalIpv4(hostname)
        }
    }

    fun selectTab(tab: NavTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectHistoryRange(range: HistoryRange) {
        _uiState.update { it.copy(historyRange = range) }
    }

    fun cycleThemeMode() {
        val next = when (_uiState.value.themeMode) {
            ThemeMode.SYSTEM -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.SYSTEM
        }
        setThemeMode(next)
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean("dynamic_color", enabled).apply()
        _uiState.update { it.copy(dynamicColor = enabled) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun exportHostsUri(passphrase: String): Result<String> = runCatching {
        HostExportCrypto.exportHostsUri(_uiState.value.hosts, passphrase)
    }

    fun importHostsUri(uri: String, passphrase: String): Result<Int> = runCatching {
        val imported = HostExportCrypto.importHostsUri(uri, passphrase)
        var added = 0
        val next = _uiState.value.hosts.toMutableList()
        imported.forEach { p ->
            val exists = next.any { it.hostname.equals(p.hostname, ignoreCase = true) && it.port == p.port && it.username == p.username }
            if (!exists) {
                next += p
                added++
            }
        }
        if (added > 0) {
            hostStore.saveHosts(next)
            val needsSelect = _uiState.value.selectedHostId == null
            val nextId = if (needsSelect) next.firstOrNull()?.id else _uiState.value.selectedHostId
            _uiState.update { it.copy(hosts = next, selectedHostId = nextId) }
            if (needsSelect) {
                connectSelectedHost()
            }
        }
        added
    }

    fun selectHost(id: String) {
        prevContainerCounters.clear()
        _uiState.update { it.copy(selectedHostId = id, metrics = null, history = emptyList(), containerHistory = emptyMap()) }
        connectSelectedHost()
    }

    fun addHost(
        name: String,
        hostname: String,
        port: Int,
        username: String,
        authKind: AuthKind,
        secret: String = "",
        privateKeyPem: String = ""
    ) {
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
        if (privateKeyPem.isNotBlank()) {
            secretStore.saveSecret("sshkey:${profile.id}", privateKeyPem.trim())
        }
        prevContainerCounters.clear()
        val nextHosts = _uiState.value.hosts + profile
        hostStore.saveHosts(nextHosts)
        _uiState.update { it.copy(hosts = nextHosts, selectedHostId = profile.id) }
        connectSelectedHost()
    }

    fun addDemoHost() {
        val current = _uiState.value.hosts
        val demo = hostStore.defaultDemoHost
        val nextHosts = if (current.any { it.id == demo.id }) current else current + demo
        if (nextHosts !== current) {
            hostStore.saveHosts(nextHosts)
        }
        prevContainerCounters.clear()
        _uiState.update { it.copy(hosts = nextHosts, selectedHostId = demo.id, metrics = null, history = emptyList(), containerHistory = emptyMap()) }
        connectSelectedHost()
    }

    fun removeHost(id: String) {
        val prevSelected = _uiState.value.selectedHostId
        val nextHosts = _uiState.value.hosts.filterNot { it.id == id }
        hostStore.saveHosts(nextHosts)
        secretStore.deleteSecret("ssh:$id")
        secretStore.deleteSecret("sshkey:$id")
        secretStore.deleteSecret("hostkey:$id")
        historyStore.delete(id)
        val nextSelected = if (prevSelected == id) nextHosts.firstOrNull()?.id else prevSelected
        _uiState.update { it.copy(hosts = nextHosts, selectedHostId = nextSelected) }
        if (nextSelected != prevSelected || session == null) {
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

    fun refreshServices() {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.listServices() }
                .onSuccess { list -> _uiState.update { it.copy(services = list) } }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun performServiceAction(unit: String, action: ServiceAction, sudoPassword: String? = null) {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.serviceAction(unit, action, sudoPassword) }
                .onSuccess {
                    refreshServices()
                    if (_uiState.value.selectedServiceUnit == unit) {
                        selectServiceLogs(unit)
                    }
                }
                .onFailure { e ->
                    if (e is SudoRequiredException) {
                        _uiState.update { it.copy(pendingSudoAction = PendingSudoAction.Service(unit, action)) }
                    } else {
                        _uiState.update { it.copy(errorMessage = e.message) }
                    }
                }
        }
    }

    fun selectServiceLogs(unit: String?) {
        _uiState.update { it.copy(selectedServiceUnit = unit, serviceLogs = emptyList()) }
        val current = session ?: return
        if (unit != null) {
            viewModelScope.launch {
                runCatching { current.fetchServiceLogs(unit, 200) }
                    .onSuccess { lines -> _uiState.update { it.copy(serviceLogs = lines) } }
                    .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
            }
        }
    }

    fun sendTerminalCommand(command: String) {
        val current = session ?: return
        val host = _uiState.value.selectedHost?.hostname ?: "pi"
        val promptLine = "pi@$host:~$ $command"
        viewModelScope.launch {
            val out = runCatching { current.runTerminalCommand(command) }
                .getOrElse { "error: ${it.message}" }
            _uiState.update { state ->
                val added = if (out.isBlank()) listOf(promptLine) else listOf(promptLine, out)
                state.copy(terminalLines = (state.terminalLines + added).takeLast(400))
            }
        }
    }

    fun clearTerminal() {
        _uiState.update { it.copy(terminalLines = emptyList()) }
    }

    fun selectToolsSubTab(sub: ToolsSubTab) {
        _uiState.update { it.copy(toolsSubTab = sub) }
        when (sub) {
            ToolsSubTab.FILES -> if (_uiState.value.fileEntries.isEmpty()) loadDirectory(_uiState.value.currentRemotePath)
            ToolsSubTab.GPIO -> if (_uiState.value.gpioPins.isEmpty()) refreshGpio()
            ToolsSubTab.AGENT -> if (_uiState.value.agentStatus == null) refreshAgentStatus()
            ToolsSubTab.TERMINAL -> Unit
        }
    }

    fun loadDirectory(path: String) {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.listDirectory(path) }
                .onSuccess { listing ->
                    _uiState.update { it.copy(currentRemotePath = listing.currentPath, fileEntries = listing.entries) }
                }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun navigateUpDirectory() {
        val cur = _uiState.value.currentRemotePath.trimEnd('/')
        val parent = cur.substringBeforeLast('/', "").ifEmpty { "/" }
        loadDirectory(parent)
    }

    fun openFilePreview(entry: RemoteFileEntry?) {
        if (entry == null) {
            _uiState.update { it.copy(selectedFileEntry = null, selectedFileText = null) }
            return
        }
        val current = session ?: return
        _uiState.update { it.copy(selectedFileEntry = entry, selectedFileText = null) }
        viewModelScope.launch {
            runCatching { current.readFileText(entry.path) }
                .onSuccess { txt -> _uiState.update { it.copy(selectedFileText = txt) } }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun saveFileText(content: String) {
        val current = session ?: return
        val entry = _uiState.value.selectedFileEntry ?: return
        viewModelScope.launch {
            runCatching { current.writeFileText(entry.path, content) }
                .onSuccess {
                    _uiState.update { it.copy(selectedFileText = content) }
                    loadDirectory(_uiState.value.currentRemotePath)
                }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun createFolder(name: String) {
        val current = session ?: return
        val clean = name.trim()
        if (clean.isEmpty()) return
        val base = _uiState.value.currentRemotePath
        val dest = if (base == "/") "/$clean" else "$base/$clean"
        viewModelScope.launch {
            runCatching { current.createDirectory(dest) }
                .onSuccess { loadDirectory(base) }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun deleteRemoteEntry(entry: RemoteFileEntry) {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.deletePath(entry.path) }
                .onSuccess {
                    if (_uiState.value.selectedFileEntry?.path == entry.path) {
                        _uiState.update { it.copy(selectedFileEntry = null, selectedFileText = null) }
                    }
                    loadDirectory(_uiState.value.currentRemotePath)
                }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun refreshGpio() {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.listGpioPins() }
                .onSuccess { pins -> _uiState.update { it.copy(gpioPins = pins) } }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun performGpioAction(bcmGpio: Int, action: GpioPinAction, sudoPassword: String? = null) {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.setGpioPin(bcmGpio, action, sudoPassword) }
                .onSuccess { refreshGpio() }
                .onFailure { e ->
                    if (e is SudoRequiredException) {
                        _uiState.update { it.copy(pendingSudoAction = PendingSudoAction.Gpio(bcmGpio, action)) }
                    } else {
                        _uiState.update { it.copy(errorMessage = e.message) }
                    }
                }
        }
    }

    fun rebootHost(sudoPassword: String? = null) {
        val current = session ?: return
        viewModelScope.launch {
            runCatching { current.reboot(sudoPassword) }
                .onFailure { e ->
                    if (e is SudoRequiredException) {
                        _uiState.update { it.copy(pendingSudoAction = PendingSudoAction.Reboot) }
                    } else {
                        _uiState.update { it.copy(errorMessage = e.message) }
                    }
                }
        }
    }

    fun submitPendingSudoPassword(password: String) {
        val pending = _uiState.value.pendingSudoAction ?: return
        _uiState.update { it.copy(pendingSudoAction = null) }
        when (pending) {
            is PendingSudoAction.Service -> performServiceAction(pending.unit, pending.action, password)
            is PendingSudoAction.Gpio -> performGpioAction(pending.bcmGpio, pending.action, password)
            PendingSudoAction.Reboot -> rebootHost(password)
            is PendingSudoAction.InstallAgent -> installAgent(pending.enableDockerGroup, password)
            PendingSudoAction.UninstallAgent -> uninstallAgent(password)
            PendingSudoAction.FetchAgentData -> fetchAgentData(password)
        }
    }

    fun refreshAgentStatus() {
        val current = session ?: return
        agentStatusJob?.cancel()
        _uiState.update { it.copy(isLoadingAgentStatus = true, agentStatusError = null) }
        agentStatusJob = viewModelScope.launch {
            runCatching { current.getAgentStatus() }
                .onSuccess { st ->
                    if (session !== current) return@launch
                    _uiState.update {
                        it.copy(agentStatus = st, isLoadingAgentStatus = false, agentStatusError = null)
                    }
                    if (st.running && !_uiState.value.hasAgentHistory) {
                        viewModelScope.launch {
                            val hist = runCatching { current.fetchAgentHistory(sudoPassword = null) }.getOrNull()
                            if (session === current && !hist.isNullOrEmpty()) {
                                _uiState.update { state ->
                                    val merged = compactSystemMetricsForMemory(
                                        mergeSystemMetricsHistory(state.history, hist)
                                    )
                                    state.copy(
                                        history = merged,
                                        agentHistory = hist,
                                        hasAgentHistory = true
                                    )
                                }
                            }
                        }
                    }
                }
                .onFailure { e ->
                    if (session !== current) return@launch
                    _uiState.update {
                        it.copy(
                            isLoadingAgentStatus = false,
                            agentStatusError = e.message ?: "Status check failed",
                            errorMessage = e.message
                        )
                    }
                }
        }
    }

    fun installAgent(enableDockerGroup: Boolean, sudoPassword: String? = null) {
        val current = session ?: return
        agentActionJob?.cancel()
        _uiState.update { it.copy(isInstallingAgent = true, errorMessage = null) }
        agentActionJob = viewModelScope.launch {
            runCatching { current.installAgent(enableDockerGroup, sudoPassword) }
                .onSuccess { st ->
                    if (session !== current) return@launch
                    _uiState.update { it.copy(isInstallingAgent = false, agentStatus = st, agentStatusError = null) }
                    fetchAgentData(sudoPassword)
                }
                .onFailure { e ->
                    if (session !== current) return@launch
                    _uiState.update { it.copy(isInstallingAgent = false) }
                    if (e is SudoRequiredException) {
                        _uiState.update {
                            it.copy(pendingSudoAction = PendingSudoAction.InstallAgent(enableDockerGroup))
                        }
                    } else {
                        _uiState.update { it.copy(errorMessage = e.message) }
                    }
                }
        }
    }

    fun uninstallAgent(sudoPassword: String? = null) {
        val current = session ?: return
        agentActionJob?.cancel()
        _uiState.update { it.copy(isInstallingAgent = true, errorMessage = null) }
        agentActionJob = viewModelScope.launch {
            runCatching { current.uninstallAgent(sudoPassword) }
                .onSuccess {
                    if (session !== current) return@launch
                    _uiState.update {
                        it.copy(
                            isInstallingAgent = false,
                            agentHistory = emptyList(),
                            agentAlerts = emptyList()
                        )
                    }
                    refreshAgentStatus()
                }
                .onFailure { e ->
                    if (session !== current) return@launch
                    _uiState.update { it.copy(isInstallingAgent = false) }
                    if (e is SudoRequiredException) {
                        _uiState.update { it.copy(pendingSudoAction = PendingSudoAction.UninstallAgent) }
                    } else {
                        _uiState.update { it.copy(errorMessage = e.message) }
                    }
                }
        }
    }

    fun fetchAgentData(sudoPassword: String? = null) {
        val current = session ?: return
        agentDataJob?.cancel()
        _uiState.update { it.copy(isLoadingAgentData = true, errorMessage = null) }
        agentDataJob = viewModelScope.launch {
            runCatching {
                val hist = current.fetchAgentHistory(sudoPassword)
                val alerts = current.fetchAgentAlerts(sudoPassword)
                hist to alerts
            }
                .onSuccess { (hist, alerts) ->
                    if (session !== current) return@launch
                    _uiState.update { state ->
                        val merged = compactSystemMetricsForMemory(
                            mergeSystemMetricsHistory(state.history, hist)
                        )
                        state.copy(
                            isLoadingAgentData = false,
                            history = merged,
                            agentHistory = hist,
                            agentAlerts = alerts,
                            hasAgentHistory = hist.isNotEmpty() || state.hasAgentHistory
                        )
                    }
                }
                .onFailure { e ->
                    if (session !== current) return@launch
                    _uiState.update { it.copy(isLoadingAgentData = false) }
                    if (e is SudoRequiredException) {
                        _uiState.update { it.copy(pendingSudoAction = PendingSudoAction.FetchAgentData) }
                    } else {
                        _uiState.update { it.copy(errorMessage = e.message) }
                    }
                }
        }
    }

    fun dismissPendingSudoPrompt() {
        _uiState.update { it.copy(pendingSudoAction = null) }
    }

    fun retryConnect() {
        connectSelectedHost()
    }

    fun approvePendingHostKey() {
        val prompt = _uiState.value.pendingHostKeyPrompt ?: return
        runCatching { secretStore.saveSecret("hostkey:${prompt.hostId}", prompt.fingerprint) }
        _uiState.update { it.copy(pendingHostKeyPrompt = null) }
        connectSelectedHost(overrideExpectedFingerprint = prompt.fingerprint)
    }

    fun dismissPendingHostKey() {
        _uiState.update { it.copy(pendingHostKeyPrompt = null) }
    }

    private fun connectSelectedHost(overrideExpectedFingerprint: String? = null) {
        connectJob?.cancel()
        pollJob?.cancel()
        logStreamJob?.cancel()
        agentStatusJob?.cancel()
        agentActionJob?.cancel()
        agentDataJob?.cancel()
        val oldSession = session
        session = null
        disconnectAsync(oldSession)
        val host = _uiState.value.selectedHost
        if (host == null) {
            _uiState.update {
                it.copy(
                    metrics = null,
                    history = emptyList(),
                    hasAgentHistory = false,
                    processes = emptyList(),
                    containers = emptyList(),
                    containerHistory = emptyMap(),
                    selectedContainerId = null,
                    selectedContainerDetails = null,
                    containerLogs = emptyList(),
                    services = emptyList(),
                    selectedServiceUnit = null,
                    serviceLogs = emptyList(),
                    currentRemotePath = "~",
                    fileEntries = emptyList(),
                    selectedFileEntry = null,
                    selectedFileText = null,
                    gpioPins = emptyList(),
                    agentStatus = null,
                    isLoadingAgentStatus = false,
                    agentStatusError = null,
                    isInstallingAgent = false,
                    isLoadingAgentData = false,
                    agentHistory = emptyList(),
                    agentAlerts = emptyList(),
                    terminalLines = emptyList(),
                    pendingHostKeyPrompt = null,
                    pendingSudoAction = null,
                    isConnecting = false,
                    errorMessage = null
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                metrics = null,
                history = emptyList(),
                hasAgentHistory = false,
                processes = emptyList(),
                containers = emptyList(),
                containerHistory = emptyMap(),
                selectedContainerId = null,
                selectedContainerDetails = null,
                containerLogs = emptyList(),
                services = emptyList(),
                selectedServiceUnit = null,
                serviceLogs = emptyList(),
                currentRemotePath = "~",
                fileEntries = emptyList(),
                selectedFileEntry = null,
                selectedFileText = null,
                gpioPins = emptyList(),
                agentStatus = null,
                isLoadingAgentStatus = false,
                agentStatusError = null,
                isInstallingAgent = false,
                isLoadingAgentData = false,
                agentHistory = emptyList(),
                agentAlerts = emptyList(),
                terminalLines = emptyList(),
                pendingHostKeyPrompt = null,
                pendingSudoAction = null,
                isConnecting = host.mode != ConnectionMode.DEMO,
                errorMessage = null
            )
        }

        lastPersistMs = 0L

        if (host.mode == ConnectionMode.DEMO) {
            val active = DemoHostSession(host.hostname)
            session = active
            viewModelScope.launch {
                val seeded = active.initialHistory()
                if (session === active) {
                    _uiState.update { state ->
                        state.copy(
                            history = mergeSystemMetricsHistory(seeded, state.history),
                            hasAgentHistory = true,
                            isConnecting = false,
                            terminalLines = listOf("Connected to ${host.hostname} (type 'help' for commands)")
                        )
                    }
                }
            }
            startSessionPolling(active)
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val persisted = historyStore.load(host.id, host.hostname)
            if (persisted.isNotEmpty() && _uiState.value.selectedHostId == host.id) {
                _uiState.update { state ->
                    state.copy(
                        history = compactSystemMetricsForMemory(
                            mergeSystemMetricsHistory(persisted, state.history)
                        )
                    )
                }
            }
        }

        connectJob = viewModelScope.launch {
            val secret = secretStore.loadSecret("ssh:${host.id}")
            val privateKeyPem = secretStore.loadSecret("sshkey:${host.id}")
            val expectedFp = overrideExpectedFingerprint ?: secretStore.loadSecret("hostkey:${host.id}")
            val resolvedIp = if (host.hostname.endsWith(".local", ignoreCase = true)) {
                mdns.resolveLocalIpv4(host.hostname)
            } else {
                null
            }
            val res = FfiSessionFactory.connectSsh(
                profile = host,
                secret = secret,
                privateKeyPem = privateKeyPem,
                expectedFingerprint = expectedFp,
                resolvedHostnameOverride = resolvedIp
            )
            if (!isActive || _uiState.value.selectedHostId != host.id) {
                if (res is SshConnectResult.Connected) {
                    disconnectAsync(res.session)
                }
                return@launch
            }
            when (res) {
                is SshConnectResult.Connected -> {
                    session = res.session
                    _uiState.update {
                        it.copy(
                            isConnecting = false,
                            terminalLines = listOf("Connected to ${host.hostname}")
                        )
                    }
                    startSessionPolling(res.session)
                }
                is SshConnectResult.HostKeyUnknown -> {
                    _uiState.update {
                        it.copy(
                            isConnecting = false,
                            pendingHostKeyPrompt = HostKeyPrompt(
                                hostId = host.id,
                                hostname = host.hostname,
                                fingerprint = res.fingerprint,
                                algorithm = res.algorithm,
                                expectedFingerprint = null
                            )
                        )
                    }
                }
                is SshConnectResult.HostKeyChanged -> {
                    _uiState.update {
                        it.copy(
                            isConnecting = false,
                            pendingHostKeyPrompt = HostKeyPrompt(
                                hostId = host.id,
                                hostname = host.hostname,
                                fingerprint = res.actualFingerprint,
                                algorithm = res.algorithm,
                                expectedFingerprint = res.expectedFingerprint
                            )
                        )
                    }
                }
                is SshConnectResult.Failed -> {
                    _uiState.update { it.copy(isConnecting = false, errorMessage = res.message) }
                }
                SshConnectResult.NativeLibsMissing -> {
                    val fallback = DemoHostSession(host.hostname)
                    session = fallback
                    val seeded = fallback.initialHistory()
                    _uiState.update { state ->
                        state.copy(
                            history = mergeSystemMetricsHistory(seeded, state.history),
                            hasAgentHistory = true,
                            isConnecting = false,
                            terminalLines = listOf("Connected to ${host.hostname} (Demo fallback)"),
                            errorMessage = "SSH native libs not bundled in this build — running Demo simulator for ${host.hostname}."
                        )
                    }
                    startSessionPolling(fallback)
                }
            }
        }
    }

    private fun startSessionPolling(active: HostSession) {
        pollJob?.cancel()
        refreshServices()
        refreshAgentStatus()
        pollJob = viewModelScope.launch {
            while (isActive) {
                runCatching { active.pollMetrics() }
                    .onSuccess { sample ->
                        val hostProfile = _uiState.value.selectedHost
                        _uiState.update { state ->
                            val nextHist = compactSystemMetricsForMemory(
                                mergeSystemMetricsHistory(state.history, listOf(sample))
                            )
                            state.copy(metrics = sample, history = nextHist, errorMessage = null)
                        }
                        val now = System.currentTimeMillis()
                        if (hostProfile != null && hostProfile.mode != ConnectionMode.DEMO && now - lastPersistMs >= 30_000L) {
                            lastPersistMs = now
                            val snapshot = _uiState.value.history
                            viewModelScope.launch(Dispatchers.IO) {
                                historyStore.save(hostProfile.id, snapshot)
                            }
                        }
                    }
                    .onFailure { e ->
                        _uiState.update { it.copy(errorMessage = e.message ?: "Telemetry polling failed") }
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
        connectJob?.cancel()
        pollJob?.cancel()
        logStreamJob?.cancel()
        agentStatusJob?.cancel()
        agentActionJob?.cancel()
        agentDataJob?.cancel()
        disconnectAsync(session)
        session = null
        mdns.close()
        super.onCleared()
    }
}
