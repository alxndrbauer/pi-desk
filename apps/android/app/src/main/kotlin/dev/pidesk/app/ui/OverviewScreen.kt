package dev.pidesk.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.ChartSample
import dev.pidesk.app.model.ContainerState
import dev.pidesk.app.model.DockerContainer
import dev.pidesk.app.model.HistoryRange
import dev.pidesk.app.model.ProcessInfo
import dev.pidesk.app.model.SystemMetrics
import dev.pidesk.app.ui.components.HistoryAreaChart
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.RingGauge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.components.formatBytesGb
import dev.pidesk.app.ui.components.formatBytesShort
import dev.pidesk.app.ui.components.formatRateAuto
import dev.pidesk.app.ui.components.formatUptime
import dev.pidesk.app.ui.theme.PiDeskThemeDefaults
import dev.pidesk.app.ui.theme.tabularMono
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OverviewScreen(
    metrics: SystemMetrics?,
    history: List<SystemMetrics>,
    containers: List<DockerContainer> = emptyList(),
    processes: List<ProcessInfo> = emptyList(),
    isConnecting: Boolean = false,
    hostname: String? = null,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
    onNavigateTab: (NavTab) -> Unit = {},
    historyRange: HistoryRange = HistoryRange.H1,
    onSelectHistoryRange: (HistoryRange) -> Unit = {},
    showAgentHistoryHint: Boolean = false,
    onOpenAgentTab: () -> Unit = {},
    bottomContentPadding: Dp = 16.dp
) {
    val semantic = PiDeskThemeDefaults.semantic

    if (metrics == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (isConnecting) {
                ContainedLoadingIndicator()
                Text(
                    text = stringResource(R.string.status_connecting, hostname ?: "Host"),
                    style = MaterialTheme.typography.bodyLarge
                )
            } else {
                Text(
                    text = errorMessage ?: "Waiting for telemetry…",
                    style = MaterialTheme.typography.bodyLarge
                )
                Button(onClick = onRetry) {
                    Text(stringResource(R.string.action_retry))
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // System Info Strip
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PillBadge(text = metrics.osPrettyName, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PillBadge(text = metrics.architecture, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PillBadge(text = "Up ${formatUptime(metrics.uptimeSeconds)}", color = semantic.ok)
            PillBadge(
                text = String.format(Locale.US, "Load %.2f · %.2f · %.2f", metrics.loadAvg1m, metrics.loadAvg5m, metrics.loadAvg15m),
                color = MaterialTheme.colorScheme.primary
            )
        }

        // History Range Selector
        val ranges = HistoryRange.entries
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            ranges.forEachIndexed { index, range ->
                SegmentedButton(
                    selected = historyRange == range,
                    onClick = { onSelectHistoryRange(range) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = ranges.size),
                    label = { Text(range.label, maxLines = 1) }
                )
            }
        }

        if (showAgentHistoryHint) {
            val oldestTs = history.firstOrNull()?.timestampUnixMs
            val latestTs = history.lastOrNull()?.timestampUnixMs
            val spanMs = if (oldestTs != null && latestTs != null) latestTs - oldestTs else 0L
            if (spanMs < historyRange.durationMs / 2L) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenAgentTab),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = stringResource(R.string.history_live_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // CPU Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            val cpuColor = thresholdColor(
                value = metrics.cpuTotalPercent,
                warn = 70f,
                crit = 90f,
                base = MaterialTheme.colorScheme.primary,
                warnColor = semantic.warn,
                critColor = semantic.critical
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.metric_cpu),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f%%", metrics.cpuTotalPercent),
                        style = MaterialTheme.typography.headlineMedium.tabularMono().copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "${metrics.cpuPerCorePercent.size} Cores · Load ${String.format(Locale.US, "%.2f", metrics.loadAvg1m)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                RingGauge(
                    progress = metrics.cpuTotalPercent / 100f,
                    label = "${metrics.cpuTotalPercent.roundToInt()}%",
                    color = cpuColor
                )
            }

            HistoryAreaChart(
                samples = history.map { ChartSample(it.timestampUnixMs, it.cpuTotalPercent) },
                range = historyRange,
                min = 0f,
                max = 100f,
                lineColor = cpuColor,
                minLabel = "0%",
                maxLabel = "100%",
                height = 88.dp
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                metrics.cpuPerCorePercent.forEachIndexed { idx, value ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "C$idx ${value.roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall.tabularMono(),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // SoC Temperature + Throttling Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            val temp = metrics.socTempCelsius ?: 0f
            val tempColor = thresholdColor(
                value = temp,
                warn = 65f,
                crit = 78f,
                base = semantic.ok,
                warnColor = semantic.warn,
                critColor = semantic.critical
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.metric_temp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = metrics.socTempCelsius?.let { String.format(Locale.US, "%.1f °C", it) } ?: "N/A",
                        style = MaterialTheme.typography.headlineMedium.tabularMono().copy(fontWeight = FontWeight.Bold)
                    )
                    val healthy = metrics.throttling?.isHealthy ?: true
                    PillBadge(
                        text = if (healthy) stringResource(R.string.status_healthy) else stringResource(R.string.status_throttled),
                        color = if (healthy) semantic.ok else semantic.critical
                    )
                }
                RingGauge(
                    progress = ((temp - 25f) / 60f).coerceIn(0f, 1f),
                    label = "${temp.roundToInt()}°",
                    color = tempColor
                )
            }

            val tempSamples = history.mapNotNull { m ->
                m.socTempCelsius?.let { ChartSample(m.timestampUnixMs, it) }
            }
            HistoryAreaChart(
                samples = tempSamples,
                range = historyRange,
                min = 30f,
                max = 85f,
                lineColor = tempColor,
                minLabel = "30°C",
                maxLabel = "85°C",
                height = 88.dp
            )
        }

        // Memory (RAM) & Storage Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            val ramPct = if (metrics.ramTotalBytes > 0) (metrics.ramUsedBytes.toFloat() / metrics.ramTotalBytes.toFloat()) else 0f
            val animatedRam by animateFloatAsState(
                targetValue = ramPct.coerceIn(0f, 1f),
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "ram_bar"
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.metric_ram),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${formatBytesGb(metrics.ramUsedBytes)} / ${formatBytesGb(metrics.ramTotalBytes)}",
                        style = MaterialTheme.typography.titleLarge.tabularMono().copy(fontWeight = FontWeight.Bold)
                    )
                }
                RingGauge(
                    progress = ramPct,
                    label = "${(ramPct * 100f).roundToInt()}%",
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            LinearProgressIndicator(
                progress = { animatedRam },
                color = MaterialTheme.colorScheme.tertiary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
            )

            metrics.disks.firstOrNull()?.let { disk ->
                val animatedDisk by animateFloatAsState(
                    targetValue = (disk.usedPercent / 100f).coerceIn(0f, 1f),
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "disk_bar"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${stringResource(R.string.metric_disk)} (${disk.mountPoint})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${formatBytesGb(disk.usedBytes)} / ${formatBytesGb(disk.totalBytes)} · ${disk.usedPercent.roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium.tabularMono()
                    )
                }
                LinearProgressIndicator(
                    progress = { animatedDisk },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                )
            }
        }

        // Network Card
        metrics.network.firstOrNull()?.let { net ->
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.metric_network),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "↓ ${formatRateAuto(net.rxBytesPerSec)} · ↑ ${formatRateAuto(net.txBytesPerSec)}",
                            style = MaterialTheme.typography.titleMedium.tabularMono().copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    PillBadge(text = net.iface, color = MaterialTheme.colorScheme.secondary)
                }
                val netSamples = history.mapNotNull { m ->
                    m.network.firstOrNull()?.rxBytesPerSec?.toFloat()?.div(1024f)?.let {
                        ChartSample(m.timestampUnixMs, it)
                    }
                }
                val latestNetTs = netSamples.maxOfOrNull { it.timestampMs } ?: System.currentTimeMillis()
                val windowStartTs = latestNetTs - historyRange.durationMs
                val peakKb = (netSamples.filter { it.timestampMs >= windowStartTs }.maxOfOrNull { it.value } ?: 64f).coerceAtLeast(64f)
                HistoryAreaChart(
                    samples = netSamples,
                    range = historyRange,
                    min = 0f,
                    max = peakKb,
                    lineColor = MaterialTheme.colorScheme.secondary,
                    minLabel = "0",
                    maxLabel = formatRateAuto(peakKb * 1024.0),
                    height = 80.dp
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "RX: ${formatBytesShort(net.rxBytesTotal)}",
                        style = MaterialTheme.typography.labelSmall.tabularMono(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "TX: ${formatBytesShort(net.txBytesTotal)}",
                        style = MaterialTheme.typography.labelSmall.tabularMono(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Quick Docker Summary Card
        if (containers.isNotEmpty()) {
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.tab_docker),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                    )
                    TextButton(onClick = { onNavigateTab(NavTab.DOCKER) }) {
                        Text("${stringResource(R.string.overview_view_all)} (${containers.size}) →")
                    }
                }
                containers.take(4).forEach { c ->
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
                                color = if (c.state == ContainerState.RUNNING) semantic.ok else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        }
                        Text(
                            text = c.cpuPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—",
                            style = MaterialTheme.typography.labelMedium.tabularMono(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Top Processes Summary Card
        if (processes.isNotEmpty()) {
            PiCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.tab_processes),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                    )
                    TextButton(onClick = { onNavigateTab(NavTab.PROCESSES) }) {
                        Text("${stringResource(R.string.overview_view_all)} (${processes.size}) →")
                    }
                }
                processes.take(4).forEach { p ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = p.pid.toString(),
                                style = MaterialTheme.typography.labelSmall.tabularMono(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        }
                        Text(
                            text = String.format(Locale.US, "%.1f%% · %s", p.cpuPercent, formatBytesShort(p.memoryBytes)),
                            style = MaterialTheme.typography.labelSmall.tabularMono(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private fun thresholdColor(
    value: Float,
    warn: Float,
    crit: Float,
    base: Color,
    warnColor: Color,
    critColor: Color
): Color = when {
    value >= crit -> critColor
    value >= warn -> warnColor
    else -> base
}
