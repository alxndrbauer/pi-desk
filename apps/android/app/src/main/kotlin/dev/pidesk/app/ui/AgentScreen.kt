package dev.pidesk.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.AgentStatus
import dev.pidesk.app.model.AlertEvent
import dev.pidesk.app.model.SystemMetrics
import dev.pidesk.app.ui.components.MetadataTile
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.theme.PiDeskThemeDefaults
import dev.pidesk.app.ui.theme.tabularMono
import java.util.Locale

@Composable
fun AgentScreen(
    status: AgentStatus?,
    isLoadingStatus: Boolean,
    statusError: String?,
    isInstalling: Boolean,
    isLoadingData: Boolean,
    history: List<SystemMetrics>,
    alerts: List<AlertEvent>,
    onRefreshStatus: () -> Unit,
    onInstall: (Boolean) -> Unit,
    onUninstall: () -> Unit,
    onFetchData: () -> Unit,
    bottomContentPadding: Dp = 16.dp
) {
    val semantic = PiDeskThemeDefaults.semantic
    var enableDocker by remember(status?.dockerAccess) { mutableStateOf(status?.dockerAccess ?: false) }
    var confirmUninstall by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            PiCard(contentPadding = 16.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusDot(
                                color = when {
                                    status?.running == true -> semantic.ok
                                    status?.installed == true -> semantic.warn
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                },
                                size = 10.dp
                            )
                            Text(
                                text = when {
                                    status == null && isLoadingStatus -> stringResource(R.string.agent_checking)
                                    status == null && statusError != null -> stringResource(R.string.agent_status_error)
                                    status == null -> stringResource(R.string.agent_checking)
                                    status.running -> stringResource(R.string.agent_running)
                                    status.installed -> stringResource(R.string.agent_stopped)
                                    else -> stringResource(R.string.agent_not_installed)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        TextButton(onClick = onRefreshStatus, enabled = !isInstalling) {
                            Text(stringResource(R.string.agent_refresh))
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        status?.version?.let { ver ->
                            PillBadge(text = "v$ver", color = MaterialTheme.colorScheme.primary)
                        }
                        status?.architecture?.let { arch ->
                            PillBadge(text = arch, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    status?.bindAddr?.let { bind ->
                        Text(
                            text = "$bind (${stringResource(R.string.agent_tunnel_label)})",
                            style = MaterialTheme.typography.bodySmall.tabularMono(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (status == null && statusError != null) {
                        Text(
                            text = statusError,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.warn
                        )
                    }

                    if (status != null && !status.supported) {
                        Text(
                            text = stringResource(R.string.agent_unsupported_arch, status.architecture),
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.warn
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.agent_docker_toggle),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        Switch(
                            checked = enableDocker,
                            onCheckedChange = { enableDocker = it },
                            enabled = !isInstalling
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onInstall(enableDocker) },
                            enabled = !isInstalling && status != null && status.supported
                        ) {
                            if (isInstalling) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.size(8.dp))
                                Text(stringResource(R.string.agent_installing))
                            } else {
                                Text(
                                    stringResource(
                                        if (status?.installed == true) R.string.agent_update else R.string.agent_install
                                    )
                                )
                            }
                        }
                        if (status?.installed == true) {
                            FilledTonalButton(
                                onClick = { confirmUninstall = true },
                                enabled = !isInstalling,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                            ) {
                                Text(stringResource(R.string.agent_uninstall))
                            }
                        }
                    }
                }
            }
        }

        if (status?.running == true) {
            item {
                PiCard(contentPadding = 16.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.agent_history_alerts),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            FilledTonalButton(
                                onClick = onFetchData,
                                enabled = !isLoadingData
                            ) {
                                if (isLoadingData) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Text(stringResource(R.string.agent_load_tunnel))
                                }
                            }
                        }

                        if (history.isEmpty() && alerts.isEmpty()) {
                            Text(
                                text = stringResource(R.string.agent_tunnel_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (history.isNotEmpty()) {
                            val avgCpu = history.map { it.cpuTotalPercent.toDouble() }.average()
                            val maxCpu = history.maxOf { it.cpuTotalPercent.toDouble() }
                            val maxTemp = history.mapNotNull { it.socTempCelsius?.toDouble() }.maxOrNull()
                            val tempLabel = maxTemp?.let { String.format(Locale.US, "%.1f°C", it) } ?: "n/a"
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    MetadataTile(
                                        label = stringResource(R.string.agent_samples),
                                        value = history.size.toString(),
                                        modifier = Modifier.weight(1f)
                                    )
                                    MetadataTile(
                                        label = stringResource(R.string.agent_avg_cpu),
                                        value = String.format(Locale.US, "%.1f%%", avgCpu),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    MetadataTile(
                                        label = stringResource(R.string.agent_max_cpu),
                                        value = String.format(Locale.US, "%.1f%%", maxCpu),
                                        modifier = Modifier.weight(1f)
                                    )
                                    MetadataTile(
                                        label = stringResource(R.string.agent_max_temp),
                                        value = tempLabel,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            itemsIndexed(alerts, key = { idx, alert -> "${alert.id}-$idx" }) { _, alert ->
                PiCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PillBadge(
                            text = alert.severity.uppercase(Locale.US),
                            color = if (alert.severity == "critical") semantic.critical else semantic.warn
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(alert.message, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "${alert.metric}: ${String.format(Locale.US, "%.1f", alert.value)} (${String.format(Locale.US, "%.1f", alert.threshold)})",
                                style = MaterialTheme.typography.labelSmall.tabularMono(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text(stringResource(R.string.agent_uninstall_confirm_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstall = false
                    onUninstall()
                }) {
                    Text(stringResource(R.string.agent_uninstall), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
