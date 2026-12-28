package dev.pidesk.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.ContainerAction
import dev.pidesk.app.model.ContainerHealth
import dev.pidesk.app.model.ContainerMetricPoint
import dev.pidesk.app.model.ContainerState
import dev.pidesk.app.model.DockerContainer
import dev.pidesk.app.model.DockerContainerDetails
import dev.pidesk.app.model.LogLine

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DockerScreen(
    containers: List<DockerContainer>,
    containerHistory: Map<String, List<ContainerMetricPoint>>,
    selectedContainerId: String?,
    selectedDetails: DockerContainerDetails?,
    logs: List<LogLine>,
    logsPaused: Boolean,
    onAction: (id: String, action: ContainerAction) -> Unit,
    onSelectLogs: (id: String?) -> Unit,
    onTogglePause: () -> Unit
) {
    var logFilter by remember { mutableStateOf("") }
    var drawerTab by remember { mutableIntStateOf(0) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(containers, key = { it.id }) { c ->
                val history = containerHistory[c.id] ?: emptyList()
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(c.name, fontWeight = FontWeight.SemiBold)
                                Text("${c.image} · ${c.statusText}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            c.composeProject?.let { stack ->
                                val label = c.composeService?.let { "$stack/$it" } ?: stack
                                AssistChip(onClick = {}, label = { Text(label) })
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (c.health != ContainerHealth.NONE) {
                                Text(
                                    text = c.health.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (c.health == ContainerHealth.HEALTHY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                            c.restartCount?.takeIf { it > 0 }?.let { r ->
                                Text("↻ $r", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                            if (c.oomKilled) {
                                Text("OOM", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                            }
                            c.pids?.takeIf { it > 0 }?.let { pids ->
                                Text("PIDs $pids", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }

                        // Compact CPU & RAM sparkline tiles
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiniSparklineTile(
                                title = "CPU",
                                value = c.cpuPercent?.let { String.format("%.1f%%", it) } ?: "—",
                                values = history.map { it.cpuPercent },
                                min = 0f,
                                max = 100f,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            MiniSparklineTile(
                                title = "RAM",
                                value = c.memoryBytes?.let { formatBytes(it) } ?: "—",
                                values = history.map { it.memoryPercent },
                                min = 0f,
                                max = 100f,
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (c.state == ContainerState.RUNNING) {
                                OutlinedButton(onClick = { onAction(c.id, ContainerAction.RESTART) }) {
                                    Text(stringResource(R.string.action_restart))
                                }
                                OutlinedButton(onClick = { onAction(c.id, ContainerAction.STOP) }) {
                                    Text(stringResource(R.string.action_stop))
                                }
                            } else {
                                OutlinedButton(onClick = { onAction(c.id, ContainerAction.START) }) {
                                    Text(stringResource(R.string.action_start))
                                }
                            }
                            Button(onClick = { onSelectLogs(c.id) }) {
                                Text(stringResource(R.string.action_details_logs))
                            }
                        }
                    }
                }
            }
        }

        if (selectedContainerId != null) {
            Surface(tonalElevation = 3.dp, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(selectedDetails?.name ?: selectedContainerId, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                        val clipboard = LocalClipboardManager.current
                        Row {
                            if (drawerTab == 1) {
                                TextButton(onClick = {
                                    val text = logs.joinToString("\n") { listOfNotNull(it.timestamp, it.message).joinToString(" ") }
                                    clipboard.setText(AnnotatedString(text))
                                }) { Text(stringResource(R.string.action_copy)) }
                                TextButton(onClick = onTogglePause) { Text(if (logsPaused) "Resume" else "Pause") }
                            }
                            TextButton(onClick = { onSelectLogs(null) }) { Text("Close") }
                        }
                    }

                    PrimaryTabRow(selectedTabIndex = drawerTab) {
                        Tab(selected = drawerTab == 0, onClick = { drawerTab = 0 }, text = { Text(stringResource(R.string.docker_metrics)) })
                        Tab(selected = drawerTab == 1, onClick = { drawerTab = 1 }, text = { Text(stringResource(R.string.action_logs)) })
                        Tab(selected = drawerTab == 2, onClick = { drawerTab = 2 }, text = { Text(stringResource(R.string.docker_details)) })
                    }

                    when (drawerTab) {
                        0 -> ContainerMetricsChartsPanel(
                            container = containers.firstOrNull { it.id == selectedContainerId },
                            history = containerHistory[selectedContainerId] ?: emptyList()
                        )
                        1 -> {
                            OutlinedTextField(
                                value = logFilter,
                                onValueChange = { logFilter = it },
                                placeholder = { Text(stringResource(R.string.search_logs)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val filtered = if (logFilter.isBlank()) logs else logs.filter { it.message.contains(logFilter, ignoreCase = true) }
                            val listState = rememberLazyListState()
                            LaunchedEffect(filtered.size, logsPaused) {
                                if (!logsPaused && filtered.isNotEmpty()) {
                                    listState.animateScrollToItem(filtered.size - 1)
                                }
                            }
                            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp)) {
                                items(filtered) { line ->
                                    Text(
                                        text = "${line.timestamp ?: ""} ${line.message}".trim(),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                                    )
                                }
                            }
                        }
                        else -> ContainerDetailsPanel(selectedDetails)
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniSparklineTile(
    title: String,
    value: String,
    values: List<Float>,
    min: Float,
    max: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        tonalElevation = 1.dp,
        shape = MaterialTheme.shapes.small,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            }
            DockerSparklineCanvas(values = values, min = min, max = max, lineColor = color, heightDp = 24)
        }
    }
}

@Composable
private fun ContainerMetricsChartsPanel(
    container: DockerContainer?,
    history: List<ContainerMetricPoint>
) {
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 250.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val last = history.lastOrNull()
        ChartSection(
            label = "CPU (%)",
            value = container?.cpuPercent?.let { String.format("%.1f%%", it) } ?: "—",
            values = history.map { it.cpuPercent },
            min = 0f,
            max = 100f,
            color = MaterialTheme.colorScheme.primary
        )
        ChartSection(
            label = "RAM (%)",
            value = container?.memoryBytes?.let { formatBytes(it) } ?: "—",
            values = history.map { it.memoryPercent },
            min = 0f,
            max = 100f,
            color = MaterialTheme.colorScheme.tertiary
        )
        val netValues = history.map { ((it.netRxPerSec + it.netTxPerSec) / 1024.0).toFloat() }
        ChartSection(
            label = "Network I/O (KB/s)",
            value = last?.let { String.format("↓%.0f ↑%.0f KB/s", it.netRxPerSec / 1024.0, it.netTxPerSec / 1024.0) } ?: "—",
            values = netValues,
            min = 0f,
            max = (netValues.maxOrNull() ?: 10f).coerceAtLeast(10f),
            color = MaterialTheme.colorScheme.secondary
        )
        val diskValues = history.map { ((it.blockReadPerSec + it.blockWritePerSec) / 1024.0).toFloat() }
        ChartSection(
            label = "Disk I/O (KB/s)",
            value = last?.let { String.format("R:%.0f W:%.0f KB/s", it.blockReadPerSec / 1024.0, it.blockWritePerSec / 1024.0) } ?: "—",
            values = diskValues,
            min = 0f,
            max = (diskValues.maxOrNull() ?: 10f).coerceAtLeast(10f),
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun ChartSection(
    label: String,
    value: String,
    values: List<Float>,
    min: Float,
    max: Float,
    color: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
        }
        DockerSparklineCanvas(values = values, min = min, max = max, lineColor = color, heightDp = 44)
    }
}

@Composable
private fun DockerSparklineCanvas(values: List<Float>, min: Float, max: Float, lineColor: Color, heightDp: Int) {
    Canvas(modifier = Modifier.fillMaxWidth().height(heightDp.dp)) {
        if (values.size < 2) return@Canvas
        val range = (max - min).coerceAtLeast(1f)
        val stepX = size.width / (values.size - 1).coerceAtLeast(1)
        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = ((v - min) / range).coerceIn(0f, 1f)
            val y = size.height - norm * size.height
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))
        val lastNorm = ((values.last() - min) / range).coerceIn(0f, 1f)
        drawCircle(
            color = lineColor,
            radius = 6f,
            center = Offset(size.width, size.height - lastNorm * size.height)
        )
    }
}

@Composable
private fun ContainerDetailsPanel(details: DockerContainerDetails?) {
    if (details == null) {
        Text("Loading details…", style = MaterialTheme.typography.bodySmall)
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "Policy: ${details.restartPolicy} (${details.restartCount}x) · Exit: ${details.exitCode}" +
                if (details.oomKilled) " · OOM KILLED" else "",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
        )
        details.healthLastOutput?.let {
            Text("Health: $it", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
        if (details.ports.isNotEmpty()) {
            Text("Ports: ${details.ports.joinToString(", ")}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
        if (details.networks.isNotEmpty()) {
            Text(
                "Networks: ${details.networks.joinToString { "${it.name} (${it.ipAddress})" }}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
        }
        if (details.mounts.isNotEmpty()) {
            Text("Mounts:", style = MaterialTheme.typography.labelSmall)
            details.mounts.forEach { m ->
                Text(
                    "${m.source} -> ${m.destination} [${if (m.readOnly) "ro" else "rw"}]",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            }
        }
        if (details.envMasked.isNotEmpty()) {
            Text("Env (masked):", style = MaterialTheme.typography.labelSmall)
            details.envMasked.forEach { env ->
                Text(env, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> String.format("%.1fG", bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> String.format("%.0fM", bytes / 1_048_576.0)
    bytes >= 1024L -> String.format("%.0fK", bytes / 1024.0)
    else -> "${bytes}B"
}
