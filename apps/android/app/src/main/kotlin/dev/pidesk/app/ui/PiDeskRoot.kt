package dev.pidesk.app.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pidesk.app.R
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.theme.PiAmber
import dev.pidesk.app.ui.theme.PiBlue
import dev.pidesk.app.ui.theme.PiGreen
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiDeskRoot(vm: PiDeskViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    var showHostSheet by remember { mutableStateOf(false) }
    var showAddHostDialog by remember { mutableStateOf(false) }
    var showTransferDialog by remember { mutableStateOf(false) }
    var confirmReboot by remember { mutableStateOf(false) }
    var prefillHostname by remember { mutableStateOf("") }
    var prefillName by remember { mutableStateOf("") }
    var prefillPort by remember { mutableStateOf("22") }
    var prefillHostKey by remember { mutableStateOf<String?>(null) }
    var requestedLocalNetOnce by remember { mutableStateOf(false) }

    val localNetPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        vm.onLocalNetworkPermissionResult(granted)
    }

    LaunchedEffect(state.needsLocalNetworkPermission) {
        if (state.needsLocalNetworkPermission && !requestedLocalNetOnce && Build.VERSION.SDK_INT >= 37) {
            requestedLocalNetOnce = true
            localNetPermissionLauncher.launch("android.permission.ACCESS_LOCAL_NETWORK")
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshLocalNetworkPermission()
    }

    val unsavedDiscovered = remember(state.discoveredHosts, state.hosts) {
        state.discoveredHosts.filter { found ->
            state.hosts.none { saved ->
                saved.hostname.equals(found.hostname, ignoreCase = true) ||
                    (found.ip != null && saved.hostname.equals(found.ip, ignoreCase = true)) ||
                    saved.name.equals(found.name, ignoreCase = true)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusDot(
                                color = if (state.metrics != null) PiGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                size = 8.dp
                            )
                            Text(
                                text = state.selectedHost?.name ?: stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.selectedHost?.mode == ConnectionMode.DEMO) {
                                PillBadge(text = "DEMO", color = PiBlue)
                            }
                        }
                        Text(
                            text = state.selectedHost?.hostname ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    state.metrics?.let { m ->
                        val tempStr = m.socTempCelsius?.let { String.format(" · %.0f°C", it) } ?: ""
                        PillBadge(
                            text = "${m.cpuTotalPercent.roundToInt()}%$tempStr",
                            color = PiGreen
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    TextButton(onClick = vm::cycleThemeMode) {
                        val modeLabel = when (state.themeMode) {
                            ThemeMode.SYSTEM -> "Auto"
                            ThemeMode.DARK -> "Dark"
                            ThemeMode.LIGHT -> "Light"
                        }
                        Text(modeLabel, style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = { showHostSheet = true }) {
                        Text("Hosts (${state.hosts.size})", style = MaterialTheme.typography.labelMedium)
                    }
                    if (state.selectedHost != null) {
                        IconButton(onClick = { confirmReboot = true }) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_reboot))
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = state.activeTab == NavTab.OVERVIEW,
                    onClick = { vm.selectTab(NavTab.OVERVIEW) },
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_overview)) }
                )
                NavigationBarItem(
                    selected = state.activeTab == NavTab.PROCESSES,
                    onClick = { vm.selectTab(NavTab.PROCESSES) },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                    label = {
                        val count = if (state.processes.isNotEmpty()) " (${state.processes.size})" else ""
                        Text("${stringResource(R.string.tab_processes)}$count")
                    }
                )
                NavigationBarItem(
                    selected = state.activeTab == NavTab.DOCKER,
                    onClick = { vm.selectTab(NavTab.DOCKER) },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = {
                        val count = if (state.containers.isNotEmpty()) " (${state.containers.size})" else ""
                        Text("${stringResource(R.string.tab_docker)}$count", maxLines = 1)
                    }
                )
                NavigationBarItem(
                    selected = state.activeTab == NavTab.SERVICES,
                    onClick = { vm.selectTab(NavTab.SERVICES) },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_services), maxLines = 1) }
                )
                NavigationBarItem(
                    selected = state.activeTab == NavTab.TOOLS,
                    onClick = { vm.selectTab(NavTab.TOOLS) },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_tools), maxLines = 1) }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (state.needsLocalNetworkPermission) {
                Surface(
                    color = PiBlue.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.local_network_permission_banner),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            localNetPermissionLauncher.launch("android.permission.ACCESS_LOCAL_NETWORK")
                        }) {
                            Text(stringResource(R.string.local_network_permission_allow))
                        }
                    }
                }
            }

            state.availableUpdate?.let { update ->
                val uriHandler = LocalUriHandler.current
                Surface(
                    color = PiBlue.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.update_available, update.version),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { uriHandler.openUri(update.url) }) {
                            Text(stringResource(R.string.update_open))
                        }
                        TextButton(onClick = vm::dismissAvailableUpdate) {
                            Text(stringResource(R.string.update_dismiss))
                        }
                        TextButton(onClick = vm::disableUpdateChecks) {
                            Text(stringResource(R.string.update_disable))
                        }
                    }
                }
            }

            state.errorMessage?.let { msg ->
                Surface(
                    color = PiAmber.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = PiAmber)
                        Text(
                            text = msg,
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = vm::retryConnect) {
                            Text(stringResource(R.string.action_retry))
                        }
                        TextButton(onClick = vm::clearError) {
                            Text("OK")
                        }
                    }
                }
            }

            if (state.selectedHost == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    PiCard(contentPadding = 20.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.empty_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = {
                                    prefillName = ""
                                    prefillHostname = ""
                                    prefillPort = "22"
                                    prefillHostKey = null
                                    showAddHostDialog = true
                                }) {
                                    Text(stringResource(R.string.action_add_host))
                                }
                                OutlinedButton(onClick = vm::addDemoHost) {
                                    Text(stringResource(R.string.action_try_demo))
                                }
                            }
                        }
                    }
                }
            } else when (state.activeTab) {
                NavTab.OVERVIEW -> OverviewScreen(
                    metrics = state.metrics,
                    history = state.history,
                    containers = state.containers,
                    processes = state.processes,
                    isConnecting = state.isConnecting,
                    hostname = state.selectedHost?.hostname,
                    errorMessage = state.errorMessage,
                    onRetry = vm::retryConnect,
                    onNavigateTab = vm::selectTab
                )
                NavTab.PROCESSES -> ProcessesScreen(state.processes, vm::killProcess)
                NavTab.DOCKER -> DockerScreen(
                    containers = state.containers,
                    containerHistory = state.containerHistory,
                    selectedContainerId = state.selectedContainerId,
                    selectedDetails = state.selectedContainerDetails,
                    logs = state.containerLogs,
                    logsPaused = state.logsPaused,
                    onAction = vm::performContainerAction,
                    onSelectLogs = vm::selectContainerLogs,
                    onTogglePause = vm::toggleLogsPaused
                )
                NavTab.SERVICES -> ServicesScreen(
                    services = state.services,
                    selectedUnit = state.selectedServiceUnit,
                    logs = state.serviceLogs,
                    onRefresh = vm::refreshServices,
                    onAction = vm::performServiceAction,
                    onSelectLogs = vm::selectServiceLogs
                )
                NavTab.TOOLS -> Column {
                    PrimaryTabRow(
                        selectedTabIndex = state.toolsSubTab.ordinal,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        Tab(
                            selected = state.toolsSubTab == ToolsSubTab.TERMINAL,
                            onClick = { vm.selectToolsSubTab(ToolsSubTab.TERMINAL) },
                            text = { Text(stringResource(R.string.tab_terminal)) }
                        )
                        Tab(
                            selected = state.toolsSubTab == ToolsSubTab.FILES,
                            onClick = { vm.selectToolsSubTab(ToolsSubTab.FILES) },
                            text = { Text(stringResource(R.string.tab_files)) }
                        )
                        Tab(
                            selected = state.toolsSubTab == ToolsSubTab.GPIO,
                            onClick = { vm.selectToolsSubTab(ToolsSubTab.GPIO) },
                            text = { Text(stringResource(R.string.tab_gpio)) }
                        )
                        Tab(
                            selected = state.toolsSubTab == ToolsSubTab.AGENT,
                            onClick = { vm.selectToolsSubTab(ToolsSubTab.AGENT) },
                            text = { Text(stringResource(R.string.tab_agent)) }
                        )
                    }
                    when (state.toolsSubTab) {
                        ToolsSubTab.TERMINAL -> TerminalScreen(
                            hostname = state.selectedHost?.hostname ?: "pi",
                            lines = state.terminalLines,
                            onSendCommand = vm::sendTerminalCommand,
                            onClear = vm::clearTerminal
                        )
                        ToolsSubTab.FILES -> FilesScreen(
                            currentPath = state.currentRemotePath,
                            entries = state.fileEntries,
                            selectedFile = state.selectedFileEntry,
                            selectedFileText = state.selectedFileText,
                            onLoadDirectory = vm::loadDirectory,
                            onNavigateUp = vm::navigateUpDirectory,
                            onOpenFile = vm::openFilePreview,
                            onSaveFile = vm::saveFileText,
                            onCreateFolder = vm::createFolder,
                            onDeleteEntry = vm::deleteRemoteEntry
                        )
                        ToolsSubTab.GPIO -> GpioScreen(
                            pins = state.gpioPins,
                            onRefresh = vm::refreshGpio,
                            onAction = vm::performGpioAction
                        )
                        ToolsSubTab.AGENT -> AgentScreen(
                            status = state.agentStatus,
                            isLoadingStatus = state.isLoadingAgentStatus,
                            statusError = state.agentStatusError,
                            isInstalling = state.isInstallingAgent,
                            isLoadingData = state.isLoadingAgentData,
                            history = state.agentHistory,
                            alerts = state.agentAlerts,
                            onRefreshStatus = vm::refreshAgentStatus,
                            onInstall = vm::installAgent,
                            onUninstall = vm::uninstallAgent,
                            onFetchData = vm::fetchAgentData
                        )
                    }
                }
            }
        }
    }

    state.pendingHostKeyPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = vm::dismissPendingHostKey,
            title = {
                Text(
                    stringResource(
                        if (prompt.isChanged) R.string.tofu_changed_title else R.string.tofu_unknown_title
                    )
                )
            },
            text = {
                val msg = if (prompt.expectedFingerprint != null) {
                    "${prompt.hostname} (${prompt.algorithm})\nExpected: ${prompt.expectedFingerprint}\nActual: ${prompt.fingerprint}"
                } else {
                    "${prompt.hostname} (${prompt.algorithm})\nFingerprint: ${prompt.fingerprint}"
                }
                Text(msg)
            },
            confirmButton = {
                TextButton(onClick = vm::approvePendingHostKey) {
                    Text(stringResource(R.string.tofu_trust))
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissPendingHostKey) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    state.pendingSudoAction?.let {
        var sudoPassword by remember(it) { mutableStateOf("") }
        var showSudo by remember(it) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = vm::dismissPendingSudoPrompt,
            title = { Text(stringResource(R.string.sudo_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.sudo_prompt))
                    OutlinedTextField(
                        value = sudoPassword,
                        onValueChange = { sudoPassword = it },
                        label = { Text(stringResource(R.string.sudo_password_label)) },
                        visualTransformation = if (showSudo) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password
                        ),
                        trailingIcon = {
                            TextButton(onClick = { showSudo = !showSudo }) {
                                Text(stringResource(if (showSudo) R.string.action_hide else R.string.action_show))
                            }
                        },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = sudoPassword.isNotEmpty(),
                    onClick = { vm.submitPendingSudoPassword(sudoPassword) }
                ) {
                    Text(stringResource(R.string.sudo_submit))
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissPendingSudoPrompt) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (confirmReboot) {
        val hostLabel = state.selectedHost?.hostname ?: "Host"
        AlertDialog(
            onDismissRequest = { confirmReboot = false },
            title = { Text(stringResource(R.string.action_reboot)) },
            text = { Text(stringResource(R.string.confirm_reboot_msg, hostLabel)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReboot = false
                        vm.rebootHost()
                    }
                ) { Text(stringResource(R.string.action_reboot)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReboot = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showHostSheet) {
        ModalBottomSheet(onDismissRequest = { showHostSheet = false }) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Hosts", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                    Row {
                        IconButton(onClick = { showTransferDialog = true }) {
                            Icon(Icons.Default.Share, contentDescription = "Export / Import")
                        }
                        IconButton(onClick = {
                            prefillName = ""
                            prefillHostname = ""
                            prefillPort = "22"
                            prefillHostKey = null
                            showAddHostDialog = true
                        }) {
                            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.action_add_host))
                        }
                    }
                }

                state.hosts.forEach { host ->
                    val isSelected = host.id == state.selectedHostId
                    PiCard(
                        isHighlighted = isSelected,
                        contentPadding = 12.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                vm.selectHost(host.id)
                                showHostSheet = false
                            }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                StatusDot(
                                    color = if (isSelected) PiGreen else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    size = 8.dp
                                )
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(host.name, fontWeight = FontWeight.SemiBold)
                                        if (host.mode == ConnectionMode.DEMO) {
                                            PillBadge(text = "DEMO", color = PiBlue)
                                        }
                                    }
                                    Text(
                                        host.hostname,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(onClick = { vm.removeHost(host.id) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.action_delete_host),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (state.hosts.none { it.mode == ConnectionMode.DEMO }) {
                    OutlinedButton(
                        onClick = {
                            vm.addDemoHost()
                            showHostSheet = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.action_try_demo))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.discovered_lan), style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = { vm.scanLan() }, enabled = !state.isScanningLan) {
                        Text(stringResource(if (state.isScanningLan) R.string.discovery_scanning else R.string.discovery_scan))
                    }
                }

                if (state.needsLocalNetworkPermission) {
                    OutlinedButton(
                        onClick = {
                            localNetPermissionLauncher.launch("android.permission.ACCESS_LOCAL_NETWORK")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.local_network_permission_allow))
                    }
                } else if (unsavedDiscovered.isEmpty() && !state.isScanningLan) {
                    Text(
                        stringResource(R.string.discovery_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    unsavedDiscovered.forEach { found ->
                        PiCard(
                            contentPadding = 12.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    prefillName = found.name
                                    prefillHostname = found.ip ?: found.hostname
                                    prefillPort = found.port.takeIf { it in 1..65535 }?.toString() ?: "22"
                                    prefillHostKey = found.hostname
                                    if (found.ip == null) {
                                        vm.resolveDiscoveredHost(found.hostname)
                                    }
                                    showAddHostDialog = true
                                }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(found.name, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = listOfNotNull(found.ip, found.hostname).distinct().joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = found.serviceType,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }

                Text(
                    stringResource(R.string.planned_v2),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
                )
            }
        }
    }

    if (showAddHostDialog) {
        val context = LocalContext.current
        var name by remember(prefillName) { mutableStateOf(prefillName) }
        var hostname by remember(prefillHostname) { mutableStateOf(prefillHostname) }
        var hostnameEdited by remember(prefillHostname, prefillHostKey) { mutableStateOf(false) }
        var portText by remember(prefillPort) { mutableStateOf(prefillPort) }
        var username by remember { mutableStateOf("pi") }
        var usePassword by remember { mutableStateOf(true) }
        var secret by remember { mutableStateOf("") }
        var showSecret by remember { mutableStateOf(false) }
        var privateKeyPem by remember { mutableStateOf("") }
        var keyFileName by remember { mutableStateOf<String?>(null) }
        var keyFileTooLarge by remember { mutableStateOf(false) }

        LaunchedEffect(state.discoveredHosts, prefillHostKey) {
            val key = prefillHostKey ?: return@LaunchedEffect
            if (!hostnameEdited) {
                val resolvedIp = state.discoveredHosts
                    .firstOrNull { it.hostname.equals(key, ignoreCase = true) }
                    ?.ip
                if (!resolvedIp.isNullOrBlank()) {
                    hostname = resolvedIp
                }
            }
        }

        val keyPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                val maxKeyBytes = 65_536
                var tooLarge = false
                val content = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        while (true) {
                            val n = stream.read(buf)
                            if (n <= 0) break
                            if (out.size() + n > maxKeyBytes) {
                                tooLarge = true
                                break
                            }
                            out.write(buf, 0, n)
                        }
                        if (tooLarge) null else out.toString(Charsets.UTF_8.name())
                    }
                }.getOrNull()
                if (tooLarge) {
                    keyFileTooLarge = true
                } else if (!content.isNullOrBlank()) {
                    privateKeyPem = content
                    keyFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "SSH Key"
                    keyFileTooLarge = false
                }
            }
        }

        val canSubmit = hostname.isNotBlank() && (usePassword || privateKeyPem.isNotBlank())

        AlertDialog(
            onDismissRequest = { showAddHostDialog = false },
            title = { Text(stringResource(R.string.action_add_host)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(
                        value = hostname,
                        onValueChange = {
                            hostname = it
                            hostnameEdited = true
                        },
                        label = { Text("Hostname / IP") },
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Uri
                        ),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { portText = it },
                            label = { Text("Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(0.35f)
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Username") },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Ascii
                            ),
                            singleLine = true,
                            modifier = Modifier.weight(0.65f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = usePassword,
                            onClick = {
                                usePassword = true
                                keyFileTooLarge = false
                            },
                            label = { Text("Password") }
                        )
                        FilterChip(
                            selected = !usePassword,
                            onClick = { usePassword = false },
                            label = { Text("SSH Key") }
                        )
                    }
                    if (!usePassword) {
                        OutlinedButton(
                            onClick = { keyPickerLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                keyFileName?.let { stringResource(R.string.ssh_key_loaded, it) }
                                    ?: stringResource(R.string.action_select_key_file)
                            )
                        }
                        OutlinedTextField(
                            value = privateKeyPem,
                            onValueChange = {
                                privateKeyPem = it
                                keyFileTooLarge = false
                            },
                            label = { Text(stringResource(R.string.ssh_key_placeholder)) },
                            supportingText = if (keyFileTooLarge) {
                                { Text(stringResource(R.string.ssh_key_too_large)) }
                            } else {
                                null
                            },
                            isError = keyFileTooLarge,
                            minLines = 3,
                            maxLines = 5,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                        if (privateKeyPem.isBlank() && !keyFileTooLarge) {
                            Text(
                                text = stringResource(R.string.ssh_key_required),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text(if (usePassword) "Password" else "Passphrase (optional)") },
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password
                        ),
                        trailingIcon = {
                            TextButton(onClick = { showSecret = !showSecret }) {
                                Text(stringResource(if (showSecret) R.string.action_hide else R.string.action_show))
                            }
                        },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = canSubmit,
                    onClick = {
                        if (canSubmit) {
                            val parsedPort = portText.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 22
                            val auth = if (usePassword) AuthKind.PASSWORD else AuthKind.SSH_KEY
                            vm.addHost(
                                name = name.trim(),
                                hostname = hostname.trim(),
                                port = parsedPort,
                                username = username.trim(),
                                authKind = auth,
                                secret = secret,
                                privateKeyPem = if (usePassword) "" else privateKeyPem
                            )
                            showAddHostDialog = false
                            showHostSheet = false
                        }
                    }
                ) { Text(stringResource(R.string.action_add_host)) }
            },
            dismissButton = {
                TextButton(onClick = { showAddHostDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showTransferDialog) {
        var passphrase by remember { mutableStateOf("") }
        var showPassphrase by remember { mutableStateOf(false) }
        var uriInput by remember { mutableStateOf("") }
        var feedback by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showTransferDialog = false },
            title = { Text("Encrypted Host Transfer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Passphrase (min. 8 chars)") },
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password
                        ),
                        trailingIcon = {
                            TextButton(onClick = { showPassphrase = !showPassphrase }) {
                                Text(stringResource(if (showPassphrase) R.string.action_hide else R.string.action_show))
                            }
                        },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = uriInput,
                        onValueChange = { uriInput = it },
                        label = { Text("pidesk://import?...") },
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Uri
                        ),
                        maxLines = 3
                    )
                    feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.importHostsUri(uriInput, passphrase)
                        .onSuccess { count -> feedback = "Imported $count host(s)" }
                        .onFailure { err -> feedback = err.message }
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = {
                    vm.exportHostsUri(passphrase)
                        .onSuccess { uri -> uriInput = uri; feedback = "Encrypted URI generated" }
                        .onFailure { err -> feedback = err.message }
                }) { Text("Export") }
            }
        )
    }
}
