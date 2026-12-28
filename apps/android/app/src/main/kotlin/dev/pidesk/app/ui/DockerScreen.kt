package dev.pidesk.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pidesk.app.R
import dev.pidesk.app.model.ContainerAction
import dev.pidesk.app.model.ContainerHealth
import dev.pidesk.app.model.ContainerMetricPoint
import dev.pidesk.app.model.ContainerState
import dev.pidesk.app.model.DockerContainer
import dev.pidesk.app.model.DockerContainerDetails
import dev.pidesk.app.model.LogLine
import dev.pidesk.app.ui.components.GradientAreaSparkline
import dev.pidesk.app.ui.components.MetadataTile
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.components.formatBytesShort
import dev.pidesk.app.ui.components.formatRateAuto
import dev.pidesk.app.ui.theme.PiAmber
import dev.pidesk.app.ui.theme.PiBlue
import dev.pidesk.app.ui.theme.PiGreen
import dev.pidesk.app.ui.theme.PiOrange
import dev.pidesk.app.ui.theme.PiPurple
import dev.pidesk.app.ui.theme.PiRed
import dev.pidesk.app.ui.theme.PiTeal
import dev.pidesk.app.ui.theme.TerminalBg
import dev.pidesk.app.ui.theme.TerminalError
import dev.pidesk.app.ui.theme.TerminalHeaderBg
import dev.pidesk.app.ui.theme.TerminalText
import dev.pidesk.app.ui.theme.TerminalTimestamp
import dev.pidesk.app.ui.theme.TerminalWarn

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
    var containerQuery by remember { mutableStateOf("") }
    var logFilter by remember { mutableStateOf("") }
    var detailTab by remember { mutableIntStateOf(0) }

    if (selectedContainerId != null) {
        BackHandler { onSelectLogs(null) }
        val activeContainer = containers.firstOrNull { it.id == selectedContainerId }
        DockerDetailScreen(
            containerId = selectedContainerId,
            container = activeContainer,
            details = selectedDetails,
            history = containerHistory[selectedContainerId] ?: emptyList(),
            logs = logs,
            logsPaused = logsPaused,
            logFilter = logFilter,
            detailTab = detailTab,
            onLogFilterChange = { logFilter = it },
            onDetailTabChange = { detailTab = it },
            onBack = { onSelectLogs(null) },
            onAction = { action -> onAction(selectedContainerId, action) },
            onTogglePause = onTogglePause
        )
        return
    }

    val filteredContainers = remember(containers, containerQuery) {
        val q = containerQuery.trim()
        if (q.isEmpty()) containers
        else containers.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.image.contains(q, ignoreCase = true) ||
                (it.composeProject?.contains(q, ignoreCase = true) == true)
        }
    }
    val runningCount = containers.count { it.state == ContainerState.RUNNING }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = containerQuery,
                onValueChange = { containerQuery = it },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.docker_search)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            PillBadge(
                text = "$runningCount / ${containers.size}",
                color = if (runningCount > 0) PiGreen else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filteredContainers, key = { it.id }) { c ->
                DockerContainerCard(
                    container = c,
                    history = containerHistory[c.id] ?: emptyList(),
                    onAction = { action -> onAction(c.id, action) },
                    onOpenDetails = { onSelectLogs(c.id) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DockerContainerCard(
    container: DockerContainer,
    history: List<ContainerMetricPoint>,
    onAction: (ContainerAction) -> Unit,
    onOpenDetails: () -> Unit
) {
    val isRunning = container.state == ContainerState.RUNNING
    PiCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                StatusDot(color = if (isRunning) PiGreen else MaterialTheme.colorScheme.onSurfaceVariant, size = 9.dp)
                Column {
                    Text(container.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${container.image} · ${container.statusText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            container.composeProject?.let { stack ->
                val label = container.composeService?.let { "$stack/$it" } ?: stack
                PillBadge(text = label, color = PiBlue)
            }
            HealthBadge(container.health)
            container.restartCount?.takeIf { it > 0 }?.let { r ->
                PillBadge(text = "↻ $r", color = PiOrange)
            }
            if (container.oomKilled) {
                PillBadge(text = "OOM", color = PiRed)
            }
            container.pids?.takeIf { it > 0 }?.let { pids ->
                PillBadge(text = "$pids PIDs", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val last = history.lastOrNull()
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniSparklineTile(
                title = "CPU",
                value = container.cpuPercent?.let { String.format("%.1f%%", it) } ?: "—",
                values = history.map { it.cpuPercent },
                min = 0f,
                max = 100f,
                color = PiBlue,
                modifier = Modifier.weight(1f)
            )
            MiniSparklineTile(
                title = "RAM",
                value = container.memoryBytes?.let { formatBytesShort(it) } ?: "—",
                values = history.map { it.memoryPercent },
                min = 0f,
                max = 100f,
                color = PiPurple,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val netValues = history.map { ((it.netRxPerSec + it.netTxPerSec) / 1024.0).toFloat() }
            MiniSparklineTile(
                title = "Net I/O",
                value = last?.let { "↓${formatRateAuto(it.netRxPerSec)}" } ?: "—",
                values = netValues,
                min = 0f,
                max = (netValues.maxOrNull() ?: 16f).coerceAtLeast(16f),
                color = PiTeal,
                modifier = Modifier.weight(1f)
            )
            val diskValues = history.map { ((it.blockReadPerSec + it.blockWritePerSec) / 1024.0).toFloat() }
            MiniSparklineTile(
                title = "Disk I/O",
                value = last?.let { "R:${formatRateAuto(it.blockReadPerSec)}" } ?: "—",
                values = diskValues,
                min = 0f,
                max = (diskValues.maxOrNull() ?: 16f).coerceAtLeast(16f),
                color = PiOrange,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isRunning) {
                OutlinedButton(onClick = { onAction(ContainerAction.RESTART) }) {
                    Text(stringResource(R.string.action_restart))
                }
                OutlinedButton(onClick = { onAction(ContainerAction.STOP) }) {
                    Text(stringResource(R.string.action_stop), color = PiRed)
                }
            } else {
                OutlinedButton(onClick = { onAction(ContainerAction.START) }) {
                    Text(stringResource(R.string.action_start))
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(onClick = onOpenDetails) {
                Text(stringResource(R.string.action_details_logs))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DockerDetailScreen(
    containerId: String,
    container: DockerContainer?,
    details: DockerContainerDetails?,
    history: List<ContainerMetricPoint>,
    logs: List<LogLine>,
    logsPaused: Boolean,
    logFilter: String,
    detailTab: Int,
    onLogFilterChange: (String) -> Unit,
    onDetailTabChange: (Int) -> Unit,
    onBack: () -> Unit,
    onAction: (ContainerAction) -> Unit,
    onTogglePause: () -> Unit
) {
    val isRunning = container?.state == ContainerState.RUNNING
    val displayName = container?.name ?: details?.name ?: containerId

    Column(modifier = Modifier.fillMaxSize()) {
        // Breadcrumb & Container Header
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.docker_all_containers))
                    }
                    StatusDot(color = if (isRunning) PiGreen else MaterialTheme.colorScheme.onSurfaceVariant, size = 9.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = container?.let { "${it.image} · ${it.statusText}" } ?: details?.image ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isRunning) {
                        OutlinedButton(onClick = { onAction(ContainerAction.RESTART) }) {
                            Text(stringResource(R.string.action_restart))
                        }
                    } else {
                        Button(onClick = { onAction(ContainerAction.START) }) {
                            Text(stringResource(R.string.action_start))
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(start = 12.dp)
                ) {
                    container?.composeProject?.let { stack ->
                        val label = container.composeService?.let { "$stack/$it" } ?: stack
                        PillBadge(text = label, color = PiBlue)
                    }
                    container?.health?.let { HealthBadge(it) }
                    if (container?.oomKilled == true) {
                        PillBadge(text = "OOM", color = PiRed)
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        PrimaryTabRow(
            selectedTabIndex = detailTab,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Tab(selected = detailTab == 0, onClick = { onDetailTabChange(0) }, text = { Text(stringResource(R.string.docker_metrics)) })
            Tab(selected = detailTab == 1, onClick = { onDetailTabChange(1) }, text = { Text(stringResource(R.string.action_logs)) })
            Tab(selected = detailTab == 2, onClick = { onDetailTabChange(2) }, text = { Text(stringResource(R.string.docker_details)) })
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (detailTab) {
                0 -> ContainerMetricsChartsPanel(
                    container = container,
                    history = history
                )
                1 -> ContainerLogsTerminalPanel(
                    logs = logs,
                    logsPaused = logsPaused,
                    logFilter = logFilter,
                    onLogFilterChange = onLogFilterChange,
                    onTogglePause = onTogglePause
                )
                else -> ContainerDetailsPanel(details)
            }
        }
    }
}

@Composable
private fun HealthBadge(health: ContainerHealth) {
    when (health) {
        ContainerHealth.HEALTHY -> PillBadge(text = "Healthy", color = PiGreen)
        ContainerHealth.UNHEALTHY -> PillBadge(text = "Unhealthy", color = PiRed)
        ContainerHealth.STARTING -> PillBadge(text = "Starting", color = PiOrange)
        ContainerHealth.NONE -> Unit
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
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    value,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                    maxLines = 1
                )
            }
            GradientAreaSparkline(
                values = values,
                min = min,
                max = max,
                lineColor = color,
                height = 28.dp,
                showGridLines = false
            )
        }
    }
}

@Composable
private fun ContainerMetricsChartsPanel(
    container: DockerContainer?,
    history: List<ContainerMetricPoint>
) {
    val last = history.lastOrNull()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MetricDetailCard(
            title = "CPU (%)",
            value = container?.cpuPercent?.let { String.format("%.1f%%", it) } ?: "—",
            values = history.map { it.cpuPercent },
            min = 0f,
            max = 100f,
            color = PiBlue
        )
        MetricDetailCard(
            title = "RAM (%)",
            value = container?.memoryBytes?.let { mem ->
                val used = formatBytesShort(mem)
                val lim = container.memoryLimitBytes?.let { " / ${formatBytesShort(it)}" } ?: ""
                "$used$lim"
            } ?: "—",
            values = history.map { it.memoryPercent },
            min = 0f,
            max = 100f,
            color = PiPurple
        )
        val netValues = history.map { ((it.netRxPerSec + it.netTxPerSec) / 1024.0).toFloat() }
        MetricDetailCard(
            title = "Network I/O",
            value = last?.let { "↓ ${formatRateAuto(it.netRxPerSec)} · ↑ ${formatRateAuto(it.netTxPerSec)}" } ?: "—",
            values = netValues,
            min = 0f,
            max = (netValues.maxOrNull() ?: 32f).coerceAtLeast(32f),
            color = PiTeal
        )
        val diskValues = history.map { ((it.blockReadPerSec + it.blockWritePerSec) / 1024.0).toFloat() }
        MetricDetailCard(
            title = "Disk / Block I/O",
            value = last?.let { "R ${formatRateAuto(it.blockReadPerSec)} · W ${formatRateAuto(it.blockWritePerSec)}" } ?: "—",
            values = diskValues,
            min = 0f,
            max = (diskValues.maxOrNull() ?: 32f).coerceAtLeast(32f),
            color = PiOrange
        )
    }
}

@Composable
private fun MetricDetailCard(
    title: String,
    value: String,
    values: List<Float>,
    min: Float,
    max: Float,
    color: Color
) {
    PiCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold))
        }
        GradientAreaSparkline(
            values = values,
            min = min,
            max = max,
            lineColor = color,
            height = 104.dp,
            showGridLines = true
        )
    }
}

@Composable
private fun ContainerLogsTerminalPanel(
    logs: List<LogLine>,
    logsPaused: Boolean,
    logFilter: String,
    onLogFilterChange: (String) -> Unit,
    onTogglePause: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val filtered = remember(logs, logFilter) {
        if (logFilter.isBlank()) logs
        else logs.filter { it.message.contains(logFilter, ignoreCase = true) }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(filtered.size, logsPaused) {
        if (!logsPaused && filtered.isNotEmpty()) {
            listState.animateScrollToItem(filtered.size - 1)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = logFilter,
                onValueChange = onLogFilterChange,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.search_logs)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = onTogglePause) {
                Text(stringResource(if (logsPaused) R.string.action_resume else R.string.action_pause))
            }
            OutlinedButton(onClick = {
                val text = filtered.joinToString("\n") { listOfNotNull(it.timestamp, it.message).joinToString(" ") }
                clipboard.setText(AnnotatedString(text))
            }) {
                Text(stringResource(R.string.action_copy))
            }
        }

        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = TerminalBg,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Dark Terminal Status Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TerminalHeaderBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusDot(color = if (logsPaused) PiOrange else PiGreen, size = 7.dp)
                        Text(
                            text = stringResource(if (logsPaused) R.string.docker_paused else R.string.docker_live),
                            color = TerminalText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                    Text(
                        text = "${filtered.size} ${stringResource(R.string.docker_lines)}",
                        color = TerminalTimestamp,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.docker_no_logs),
                            color = TerminalTimestamp,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    SelectionContainer {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().padding(vertical = 6.dp)
                        ) {
                            itemsIndexed(filtered) { idx, line ->
                                val stripe = if (idx % 2 == 0) Color.Transparent else Color.White.copy(alpha = 0.025f)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(stripe)
                                        .padding(horizontal = 10.dp, vertical = 3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    line.timestamp?.let { ts ->
                                        Text(
                                            text = compactLogTimestamp(ts),
                                            color = TerminalTimestamp,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.width(98.dp),
                                            maxLines = 1
                                        )
                                    }
                                    Text(
                                        text = line.message,
                                        color = logLineColor(line),
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun compactLogTimestamp(raw: String): String {
    val tIdx = raw.indexOf('T')
    return if (raw.length >= 19 && tIdx == 10) {
        "${raw.substring(5, 10)} ${raw.substring(11, 19)}"
    } else {
        raw
    }
}

private fun logLineColor(line: LogLine): Color {
    val upper = line.message.uppercase()
    return when {
        upper.contains("ERROR") || upper.contains("FATAL") || line.stream == "stderr" -> TerminalError
        upper.contains("WARN") -> TerminalWarn
        else -> TerminalText
    }
}

@Composable
private fun ContainerDetailsPanel(details: DockerContainerDetails?) {
    if (details == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Loading details…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Lifecycle Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.docker_lifecycle), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (details.oomKilled) {
                    PillBadge(text = "OOM Killed", color = PiRed)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTile(label = "Policy", value = details.restartPolicy.ifEmpty { "no" }, modifier = Modifier.weight(1f))
                MetadataTile(label = "Restarts", value = "${details.restartCount}x", modifier = Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTile(
                    label = "Exit Code",
                    value = details.exitCode.toString(),
                    valueColor = if (details.exitCode == 0) PiGreen else PiAmber,
                    modifier = Modifier.weight(1f)
                )
                MetadataTile(label = "Started", value = compactIsoDate(details.startedAt), modifier = Modifier.weight(1f))
            }
        }

        // Health Output Card
        details.healthLastOutput?.takeIf { it.isNotBlank() }?.let { healthOut ->
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Text("Health Output", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = healthOut,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        // Ports Card
        if (details.ports.isNotEmpty()) {
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.docker_ports), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                details.ports.forEach { port ->
                    Text(port, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            }
        }

        // Networks Card
        if (details.networks.isNotEmpty()) {
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.docker_networks), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                details.networks.forEach { net ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(net.name, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                        Text(
                            net.ipAddress.ifEmpty { "—" },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Mounts Card
        if (details.mounts.isNotEmpty()) {
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.docker_mounts), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                details.mounts.forEachIndexed { idx, m ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = m.destination,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = m.source,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        PillBadge(text = if (m.readOnly) "RO" else "RW", color = if (m.readOnly) PiOrange else PiGreen)
                    }
                    if (idx < details.mounts.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }

        // Environment Variables Card
        if (details.envMasked.isNotEmpty()) {
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.docker_env), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                details.envMasked.forEachIndexed { idx, env ->
                    val parts = env.split("=", limit = 2)
                    val key = parts.firstOrNull() ?: env
                    val value = parts.getOrNull(1) ?: ""
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = key,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(0.45f).padding(end = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.weight(0.55f),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (value == "••••••") {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = PiOrange,
                                    modifier = Modifier.padding(end = 4.dp)
                                )
                            }
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (idx < details.envMasked.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    }
                }
            }
        }
    }
}

private fun compactIsoDate(iso: String): String {
    val tIdx = iso.indexOf('T')
    return if (iso.length >= 16 && tIdx > 0) {
        "${iso.substring(0, tIdx)} ${iso.substring(tIdx + 1, tIdx + 6)}"
    } else {
        iso.ifEmpty { "—" }
    }
}
