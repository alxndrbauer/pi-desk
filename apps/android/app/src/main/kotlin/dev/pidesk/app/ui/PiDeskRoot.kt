package dev.pidesk.app.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pidesk.app.R
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.ui.components.FloatingNavDock
import dev.pidesk.app.ui.components.FloatingNavDockClearance
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PiStatusBanner
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.theme.PiDeskThemeDefaults
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PiDeskRoot(vm: PiDeskViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    val semantic = PiDeskThemeDefaults.semantic
    var showHostSheet by remember { mutableStateOf(false) }
    var showAppearanceSheet by remember { mutableStateOf(false) }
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

    val isDetailOpen = (state.activeTab == NavTab.DOCKER && state.selectedContainerId != null) ||
        (state.activeTab == NavTab.SERVICES && state.selectedServiceUnit != null) ||
        (state.activeTab == NavTab.TOOLS && state.toolsSubTab == ToolsSubTab.FILES && state.selectedFileEntry != null)
    val isImeVisible = WindowInsets.isImeVisible
    val showFloatingDock = state.selectedHost != null && !isDetailOpen && !isImeVisible

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomClearance = if (showFloatingDock) {
        FloatingNavDockClearance + navBarBottom
    } else {
        navBarBottom + 16.dp
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    title = {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.action_switch_host),
                                    onClick = { showHostSheet = true }
                                )
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusDot(
                                color = if (state.metrics != null) semantic.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                                size = 9.dp
                            )
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = state.selectedHost?.name ?: stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (state.selectedHost?.mode == ConnectionMode.DEMO) {
                                        PillBadge(text = "DEMO", color = MaterialTheme.colorScheme.primary)
                                    }
                                    Icon(
                                        painter = painterResource(R.drawable.ic_chevron_down),
                                        contentDescription = stringResource(R.string.action_switch_host),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                state.selectedHost?.hostname?.takeIf { it.isNotBlank() }?.let { hostAddr ->
                                    Text(
                                        text = hostAddr,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        state.metrics?.let { m ->
                            val tempStr = m.socTempCelsius?.let { String.format(Locale.US, " · %.0f°C", it) } ?: ""
                            val chipColor = when {
                                m.cpuTotalPercent >= 90f -> semantic.critical
                                m.cpuTotalPercent >= 70f -> semantic.warn
                                else -> semantic.ok
                            }
                            PillBadge(
                                text = "${m.cpuTotalPercent.roundToInt()}%$tempStr",
                                color = chipColor,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { vm.selectTab(NavTab.OVERVIEW) }
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        IconButton(onClick = { showAppearanceSheet = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_palette),
                                contentDescription = stringResource(R.string.action_appearance)
                            )
                        }
                        if (state.selectedHost != null) {
                            IconButton(onClick = { confirmReboot = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_power_restart),
                                    contentDescription = stringResource(R.string.action_reboot)
                                )
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
            ) {
                if (state.needsLocalNetworkPermission) {
                    PiStatusBanner(
                        message = stringResource(R.string.local_network_permission_banner),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        TextButton(onClick = {
                            localNetPermissionLauncher.launch("android.permission.ACCESS_LOCAL_NETWORK")
                        }) {
                            Text(stringResource(R.string.local_network_permission_allow))
                        }
                    }
                }

                state.availableUpdate?.let { update ->
                    val uriHandler = LocalUriHandler.current
                    PiStatusBanner(
                        message = stringResource(R.string.update_available, update.version),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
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

                state.errorMessage?.let { msg ->
                    PiStatusBanner(
                        message = msg,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        TextButton(onClick = vm::retryConnect) {
                            Text(stringResource(R.string.action_retry))
                        }
                        TextButton(onClick = vm::clearError) {
                            Text("OK")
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
                        PiCard(contentPadding = 24.dp, modifier = Modifier.fillMaxWidth()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.empty_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(R.string.empty_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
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
                } else {
                    AnimatedContent(
                        targetState = state.activeTab,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(120))
                        },
                        modifier = Modifier.weight(1f),
                        label = "tab_content"
                    ) { tab ->
                        when (tab) {
                            NavTab.OVERVIEW -> OverviewScreen(
                                metrics = state.metrics,
                                history = state.history,
                                containers = state.containers,
                                processes = state.processes,
                                isConnecting = state.isConnecting,
                                hostname = state.selectedHost?.hostname,
                                errorMessage = state.errorMessage,
                                onRetry = vm::retryConnect,
                                onNavigateTab = vm::selectTab,
                                historyRange = state.historyRange,
                                onSelectHistoryRange = vm::selectHistoryRange,
                                showAgentHistoryHint = state.selectedHost?.mode != ConnectionMode.DEMO && !state.hasAgentHistory,
                                onOpenAgentTab = {
                                    vm.selectTab(NavTab.TOOLS)
                                    vm.selectToolsSubTab(ToolsSubTab.AGENT)
                                },
                                bottomContentPadding = bottomClearance
                            )
                            NavTab.PROCESSES -> ProcessesScreen(
                                processes = state.processes,
                                onKill = vm::killProcess,
                                bottomContentPadding = bottomClearance
                            )
                            NavTab.DOCKER -> DockerScreen(
                                containers = state.containers,
                                containerHistory = state.containerHistory,
                                selectedContainerId = state.selectedContainerId,
                                selectedDetails = state.selectedContainerDetails,
                                logs = state.containerLogs,
                                logsPaused = state.logsPaused,
                                onAction = vm::performContainerAction,
                                onSelectLogs = vm::selectContainerLogs,
                                onTogglePause = vm::toggleLogsPaused,
                                bottomContentPadding = bottomClearance
                            )
                            NavTab.SERVICES -> ServicesScreen(
                                services = state.services,
                                selectedUnit = state.selectedServiceUnit,
                                logs = state.serviceLogs,
                                onRefresh = vm::refreshServices,
                                onAction = vm::performServiceAction,
                                onSelectLogs = vm::selectServiceLogs,
                                bottomContentPadding = bottomClearance
                            )
                            NavTab.TOOLS -> Column(modifier = Modifier.fillMaxSize()) {
                                val subTabs = listOf(
                                    ToolsSubTab.TERMINAL to R.string.tab_terminal,
                                    ToolsSubTab.FILES to R.string.tab_files,
                                    ToolsSubTab.GPIO to R.string.tab_gpio,
                                    ToolsSubTab.AGENT to R.string.tab_agent
                                )
                                if (!(state.toolsSubTab == ToolsSubTab.FILES && state.selectedFileEntry != null)) {
                                    SingleChoiceSegmentedButtonRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp)
                                    ) {
                                        subTabs.forEachIndexed { index, (subTab, labelRes) ->
                                            SegmentedButton(
                                                selected = state.toolsSubTab == subTab,
                                                onClick = { vm.selectToolsSubTab(subTab) },
                                                shape = SegmentedButtonDefaults.itemShape(
                                                    index = index,
                                                    count = subTabs.size
                                                ),
                                                label = { Text(stringResource(labelRes), maxLines = 1) }
                                            )
                                        }
                                    }
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    when (state.toolsSubTab) {
                                        ToolsSubTab.TERMINAL -> TerminalScreen(
                                            hostname = state.selectedHost?.hostname ?: "pi",
                                            lines = state.terminalLines,
                                            onSendCommand = vm::sendTerminalCommand,
                                            onClear = vm::clearTerminal,
                                            bottomContentPadding = bottomClearance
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
                                            onDeleteEntry = vm::deleteRemoteEntry,
                                            bottomContentPadding = bottomClearance
                                        )
                                        ToolsSubTab.GPIO -> GpioScreen(
                                            pins = state.gpioPins,
                                            onRefresh = vm::refreshGpio,
                                            onAction = vm::performGpioAction,
                                            bottomContentPadding = bottomClearance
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
                                            onFetchData = vm::fetchAgentData,
                                            bottomContentPadding = bottomClearance
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showFloatingDock,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            FloatingNavDock(
                activeTab = state.activeTab,
                processCount = state.processes.size,
                containerCount = state.containers.size,
                onSelectTab = vm::selectTab
            )
        }
    }

    state.pendingHostKeyPrompt?.let { prompt ->
        HostKeyPromptDialog(
            prompt = prompt,
            onApprove = vm::approvePendingHostKey,
            onDismiss = vm::dismissPendingHostKey
        )
    }

    state.pendingSudoAction?.let { action ->
        SudoPromptDialog(
            action = action,
            onSubmit = vm::submitPendingSudoPassword,
            onDismiss = vm::dismissPendingSudoPrompt
        )
    }

    if (confirmReboot) {
        RebootConfirmDialog(
            hostLabel = state.selectedHost?.hostname ?: "Host",
            onConfirm = {
                confirmReboot = false
                vm.rebootHost()
            },
            onDismiss = { confirmReboot = false }
        )
    }

    if (showAppearanceSheet) {
        AppearanceSheet(
            themeMode = state.themeMode,
            dynamicColor = state.dynamicColor,
            onSelectThemeMode = vm::setThemeMode,
            onToggleDynamicColor = vm::setDynamicColor,
            onDismiss = { showAppearanceSheet = false }
        )
    }

    if (showHostSheet) {
        HostsBottomSheet(
            hosts = state.hosts,
            selectedHostId = state.selectedHostId,
            unsavedDiscovered = unsavedDiscovered,
            isScanningLan = state.isScanningLan,
            needsLocalNetworkPermission = state.needsLocalNetworkPermission,
            onSelectHost = vm::selectHost,
            onRemoveHost = vm::removeHost,
            onAddDemoHost = vm::addDemoHost,
            onScanLan = vm::scanLan,
            onRequestLocalNetPermission = {
                localNetPermissionLauncher.launch("android.permission.ACCESS_LOCAL_NETWORK")
            },
            onOpenTransfer = { showTransferDialog = true },
            onOpenAddHost = {
                prefillName = ""
                prefillHostname = ""
                prefillPort = "22"
                prefillHostKey = null
                showAddHostDialog = true
            },
            onSelectDiscovered = { found ->
                prefillName = found.name
                prefillHostname = found.ip ?: found.hostname
                prefillPort = found.port.takeIf { it in 1..65535 }?.toString() ?: "22"
                prefillHostKey = found.hostname
                if (found.ip == null) {
                    vm.resolveDiscoveredHost(found.hostname)
                }
                showAddHostDialog = true
            },
            onDismiss = { showHostSheet = false }
        )
    }

    if (showAddHostDialog) {
        AddHostDialog(
            prefillName = prefillName,
            prefillHostname = prefillHostname,
            prefillPort = prefillPort,
            prefillHostKey = prefillHostKey,
            discoveredHosts = state.discoveredHosts,
            onAddHost = { name, hostname, port, username, authKind, secret, privateKeyPem ->
                vm.addHost(
                    name = name,
                    hostname = hostname,
                    port = port,
                    username = username,
                    authKind = authKind,
                    secret = secret,
                    privateKeyPem = privateKeyPem
                )
                showAddHostDialog = false
                showHostSheet = false
            },
            onDismiss = { showAddHostDialog = false }
        )
    }

    if (showTransferDialog) {
        TransferHostsDialog(
            onImportUri = vm::importHostsUri,
            onExportUri = vm::exportHostsUri,
            onDismiss = { showTransferDialog = false }
        )
    }
}
