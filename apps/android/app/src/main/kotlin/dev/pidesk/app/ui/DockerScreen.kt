package dev.pidesk.app.ui

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import dev.pidesk.app.ui.components.PiSearchBar
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.components.formatBytesShort
import dev.pidesk.app.ui.components.formatRateAuto
import dev.pidesk.app.ui.theme.PiDeskThemeDefaults
import dev.pidesk.app.ui.theme.TerminalBg
import dev.pidesk.app.ui.theme.TerminalError
import dev.pidesk.app.ui.theme.TerminalHeaderBg
import dev.pidesk.app.ui.theme.TerminalText
import dev.pidesk.app.ui.theme.TerminalTimestamp
import dev.pidesk.app.ui.theme.TerminalWarn
import dev.pidesk.app.ui.theme.tabularMono
import kotlinx.coroutines.launch
import java.util.Locale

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
    onTogglePause: () -> Unit,
    bottomContentPadding: Dp = 16.dp
) {
    val semantic = PiDeskThemeDefaults.semantic
    var containerQuery by remember { mutableStateOf("") }
    var logFilter by remember { mutableStateOf("") }
    var detailTab by remember { mutableIntStateOf(0) }

    AnimatedContent(
        targetState = selectedContainerId,
        transitionSpec = {
            fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(120))
        },
        label = "docker_nav"
    ) { activeId ->
        if (activeId != null) {
            BackHandler { onSelectLogs(null) }
            val activeContainer = containers.firstOrNull { it.id == activeId }
            DockerDetailScreen(
                containerId = activeId,
                container = activeContainer,
                details = selectedDetails,
                history = containerHistory[activeId] ?: emptyList(),
                logs = logs,
                logsPaused = logsPaused,
                logFilter = logFilter,
                detailTab = detailTab,
                onLogFilterChange = { logFilter = it },
                onDetailTabChange = { detailTab = it },
                onBack = { onSelectLogs(null) },
                onAction = { action -> onAction(activeId, action) },
                onTogglePause = onTogglePause
            )
        } else {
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
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PiSearchBar(
                        query = containerQuery,
                        onQueryChange = { containerQuery = it },
                        placeholder = stringResource(R.string.docker_search),
                        modifier = Modifier.weight(1f)
                    )
                    PillBadge(
                        text = "$runningCount / ${containers.size}",
                        color = if (runningCount > 0) semantic.ok else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = bottomContentPadding),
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
    val semantic = PiDeskThemeDefaults.semantic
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
                StatusDot(
                    color = if (isRunning) semantic.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                    size = 9.dp
                )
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
                PillBadge(text = label, color = MaterialTheme.colorScheme.primary)
            }
            HealthBadge(container.health)
            container.restartCount?.takeIf { it > 0 }?.let { r ->
                PillBadge(text = "↻ $r", color = semantic.accentOrange)
            }
            if (container.oomKilled) {
                PillBadge(text = "OOM", color = semantic.critical)
            }
            container.pids?.takeIf { it > 0 }?.let { pids ->
                PillBadge(text = "$pids PIDs", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val last = history.lastOrNull()
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniSparklineTile(
                title = "CPU",
                value = container.cpuPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—",
                values = history.map { it.cpuPercent },
                min = 0f,
                max = 100f,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            MiniSparklineTile(
                title = "RAM",
                value = container.memoryBytes?.let { formatBytesShort(it) } ?: "—",
                values = history.map { it.memoryPercent },
                min = 0f,
                max = 100f,
                color = MaterialTheme.colorScheme.tertiary,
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
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f)
            )
            val diskValues = history.map { ((it.blockReadPerSec + it.blockWritePerSec) / 1024.0).toFloat() }
            MiniSparklineTile(
                title = "Disk I/O",
                value = last?.let { "R:${formatRateAuto(it.blockReadPerSec)}" } ?: "—",
                values = diskValues,
                min = 0f,
                max = (diskValues.maxOrNull() ?: 16f).coerceAtLeast(16f),
                color = semantic.accentOrange,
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
                FilledTonalButton(
                    onClick = { onAction(ContainerAction.STOP) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Text(stringResource(R.string.action_stop))
                }
            } else {
                FilledTonalButton(onClick = { onAction(ContainerAction.START) }) {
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
    val semantic = PiDeskThemeDefaults.semantic
    val isRunning = container?.state == ContainerState.RUNNING
    val displayName = container?.name ?: details?.name ?: containerId

    Column(modifier = Modifier.fillMaxSize()) {
        // Container Header
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                    StatusDot(
                        color = if (isRunning) semantic.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                        size = 9.dp
                    )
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
                        PillBadge(text = label, color = MaterialTheme.colorScheme.primary)
                    }
                    container?.health?.let { HealthBadge(it) }
                    if (container?.oomKilled == true) {
                        PillBadge(text = "OOM", color = semantic.critical)
                    }
                }
            }
        }

        val tabs = listOf(
            R.string.docker_metrics,
            R.string.action_logs,
            R.string.docker_details
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            tabs.forEachIndexed { index, labelRes ->
                SegmentedButton(
                    selected = detailTab == index,
                    onClick = { onDetailTabChange(index) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                    label = { Text(stringResource(labelRes), maxLines = 1) }
                )
            }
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
    val semantic = PiDeskThemeDefaults.semantic
    when (health) {
        ContainerHealth.HEALTHY -> PillBadge(text = "Healthy", color = semantic.ok)
        ContainerHealth.UNHEALTHY -> PillBadge(text = "Unhealthy", color = semantic.critical)
        ContainerHealth.STARTING -> PillBadge(text = "Starting", color = semantic.accentOrange)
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
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    value,
                    style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontWeight = FontWeight.SemiBold),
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
    val semantic = PiDeskThemeDefaults.semantic
    val last = history.lastOrNull()
    val timestamps = history.map { it.timestampMs }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MetricDetailCard(
            title = "CPU (%)",
            value = container?.cpuPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—",
            values = history.map { it.cpuPercent },
            min = 0f,
            max = 100f,
            color = MaterialTheme.colorScheme.primary,
            timestampsMs = timestamps,
            minLabel = "0%",
            maxLabel = "100%"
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
            color = MaterialTheme.colorScheme.tertiary,
            timestampsMs = timestamps,
            minLabel = "0%",
            maxLabel = "100%"
        )
        val netValues = history.map { ((it.netRxPerSec + it.netTxPerSec) / 1024.0).toFloat() }
        val netPeakKb = (netValues.maxOrNull() ?: 32f).coerceAtLeast(32f)
        MetricDetailCard(
            title = "Network I/O",
            value = last?.let { "↓ ${formatRateAuto(it.netRxPerSec)} · ↑ ${formatRateAuto(it.netTxPerSec)}" } ?: "—",
            values = netValues,
            min = 0f,
            max = netPeakKb,
            color = MaterialTheme.colorScheme.secondary,
            timestampsMs = timestamps,
            minLabel = "0",
            maxLabel = formatRateAuto(netPeakKb * 1024.0)
        )
        val diskValues = history.map { ((it.blockReadPerSec + it.blockWritePerSec) / 1024.0).toFloat() }
        val diskPeakKb = (diskValues.maxOrNull() ?: 32f).coerceAtLeast(32f)
        MetricDetailCard(
            title = "Disk / Block I/O",
            value = last?.let { "R ${formatRateAuto(it.blockReadPerSec)} · W ${formatRateAuto(it.blockWritePerSec)}" } ?: "—",
            values = diskValues,
            min = 0f,
            max = diskPeakKb,
            color = semantic.accentOrange,
            timestampsMs = timestamps,
            minLabel = "0",
            maxLabel = formatRateAuto(diskPeakKb * 1024.0)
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
    color: Color,
    timestampsMs: List<Long> = emptyList(),
    minLabel: String? = null,
    maxLabel: String? = null
) {
    PiCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall.tabularMono().copy(fontWeight = FontWeight.Bold))
        }
        GradientAreaSparkline(
            values = values,
            min = min,
            max = max,
            lineColor = color,
            height = 104.dp,
            showGridLines = true,
            timestampsMs = timestampsMs,
            minLabel = minLabel,
            maxLabel = maxLabel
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
    val semantic = PiDeskThemeDefaults.semantic
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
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
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PiSearchBar(
                query = logFilter,
                onQueryChange = onLogFilterChange,
                placeholder = stringResource(R.string.search_logs),
                modifier = Modifier.weight(1f)
            )
            FilledTonalIconButton(onClick = onTogglePause) {
                Icon(
                    painter = painterResource(if (logsPaused) R.drawable.ic_play else R.drawable.ic_pause),
                    contentDescription = stringResource(if (logsPaused) R.string.action_resume else R.string.action_pause)
                )
            }
            FilledTonalIconButton(onClick = {
                val text = filtered.joinToString("\n") { listOfNotNull(it.timestamp, it.message).joinToString(" ") }
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("logs", text)))
                }
            }) {
                Icon(
                    painter = painterResource(R.drawable.ic_copy),
                    contentDescription = stringResource(R.string.action_copy)
                )
            }
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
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
                        StatusDot(color = if (logsPaused) semantic.accentOrange else semantic.ok, size = 7.dp)
                        Text(
                            text = stringResource(if (logsPaused) R.string.docker_paused else R.string.docker_live),
                            color = TerminalText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                    Text(
                        text = "${filtered.size} ${stringResource(R.string.docker_lines)}",
                        color = TerminalTimestamp,
                        style = MaterialTheme.typography.labelSmall.tabularMono()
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
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(vertical = 6.dp)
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
    val semantic = PiDeskThemeDefaults.semantic
    if (details == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Loading details…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Lifecycle Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.docker_lifecycle),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (details.oomKilled) {
                    PillBadge(text = "OOM Killed", color = semantic.critical)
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
                    valueColor = if (details.exitCode == 0) semantic.ok else semantic.warn,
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
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        ) {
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
                        PillBadge(
                            text = if (m.readOnly) "RO" else "RW",
                            color = if (m.readOnly) semantic.accentOrange else semantic.ok
                        )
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
                            modifier = Modifier
                                .weight(0.45f)
                                .padding(end = 8.dp),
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
                                    tint = semantic.accentOrange,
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
