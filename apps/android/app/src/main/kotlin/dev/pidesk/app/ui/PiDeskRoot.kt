package dev.pidesk.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pidesk.app.R
import dev.pidesk.app.model.AuthKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiDeskRoot(vm: PiDeskViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    var showHostSheet by remember { mutableStateOf(false) }
    var showAddHostDialog by remember { mutableStateOf(false) }
    var prefillHostname by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.selectedHost?.name ?: stringResource(R.string.app_name))
                        Text(
                            state.selectedHost?.hostname ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { showHostSheet = true }) {
                        Text("Hosts (${state.hosts.size})")
                    }
                    IconButton(onClick = { vm.rebootHost() }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_reboot))
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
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
                    label = { Text(stringResource(R.string.tab_processes)) }
                )
                NavigationBarItem(
                    selected = state.activeTab == NavTab.DOCKER,
                    onClick = { vm.selectTab(NavTab.DOCKER) },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_docker)) }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            state.errorMessage?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            when (state.activeTab) {
                NavTab.OVERVIEW -> OverviewScreen(state.metrics, state.history)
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
            }
        }
    }

    if (showHostSheet) {
        ModalBottomSheet(onDismissRequest = { showHostSheet = false }) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Hosts", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = {
                        prefillHostname = ""
                        showAddHostDialog = true
                    }) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.action_add_host))
                    }
                }
                state.hosts.forEach { host ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                vm.selectHost(host.id)
                                showHostSheet = false
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("${host.name} (${host.hostname})")
                        }
                        if (host.id != "demo-pi5") {
                            TextButton(onClick = { vm.removeHost(host.id) }) {
                                Text(stringResource(R.string.action_delete_host))
                            }
                        }
                    }
                }
                if (state.discoveredHosts.isNotEmpty()) {
                    Text(stringResource(R.string.discovered_lan), style = MaterialTheme.typography.labelLarge)
                    state.discoveredHosts.forEach { found ->
                        OutlinedButton(
                            onClick = {
                                prefillHostname = found.hostname
                                showAddHostDialog = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("+ ${found.name} (${found.hostname})")
                        }
                    }
                }
                Text(
                    stringResource(R.string.planned_v2),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showAddHostDialog) {
        var name by remember { mutableStateOf("") }
        var hostname by remember { mutableStateOf(prefillHostname) }
        var username by remember { mutableStateOf("pi") }

        AlertDialog(
            onDismissRequest = { showAddHostDialog = false },
            title = { Text(stringResource(R.string.action_add_host)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
                    OutlinedTextField(value = hostname, onValueChange = { hostname = it }, label = { Text("Hostname / IP") })
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username") })
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (hostname.isNotBlank()) {
                            vm.addHost(name, hostname.trim(), 22, username.trim(), AuthKind.SSH_KEY)
                            showAddHostDialog = false
                            showHostSheet = false
                        }
                    }
                ) { Text(stringResource(R.string.action_add_host)) }
            },
            dismissButton = {
                TextButton(onClick = { showAddHostDialog = false }) { Text("Cancel") }
            }
        )
    }
}
