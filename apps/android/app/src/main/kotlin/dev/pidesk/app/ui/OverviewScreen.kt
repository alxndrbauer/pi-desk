package dev.pidesk.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.ContainerState
import dev.pidesk.app.model.DockerContainer
import dev.pidesk.app.model.ProcessInfo
import dev.pidesk.app.model.SystemMetrics
import dev.pidesk.app.ui.components.GradientAreaSparkline
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.RingGauge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.components.formatBytesGb
import dev.pidesk.app.ui.components.formatBytesShort
import dev.pidesk.app.ui.components.formatRateAuto
import dev.pidesk.app.ui.components.formatUptime
import dev.pidesk.app.ui.theme.PiAmber
import dev.pidesk.app.ui.theme.PiBlue
import dev.pidesk.app.ui.theme.PiGreen
import dev.pidesk.app.ui.theme.PiPurple
import dev.pidesk.app.ui.theme.PiRed
import dev.pidesk.app.ui.theme.PiTeal
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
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
    onNavigateTab: (NavTab) -> Unit = {}
) {
    if (metrics == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (isConnecting) {
                CircularProgressIndicator()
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // System Info Strip
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PillBadge(text = metrics.osPrettyName, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PillBadge(text = metrics.architecture, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PillBadge(text = "Up ${formatUptime(metrics.uptimeSeconds)}", color = PiGreen)
            PillBadge(
                text = String.format("Load %.2f · %.2f · %.2f", metrics.loadAvg1m, metrics.loadAvg5m, metrics.loadAvg15m),
                color = PiBlue
            )
        }

        // CPU Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            val cpuColor = thresholdColor(metrics.cpuTotalPercent, warn = 70f, crit = 90f, base = PiBlue)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(stringResource(R.string.metric_cpu), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = String.format("%.1f%%", metrics.cpuTotalPercent),
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "${metrics.cpuPerCorePercent.size} Cores · Load ${String.format("%.2f", metrics.loadAvg1m)}",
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

            GradientAreaSparkline(
                values = history.map { it.cpuTotalPercent },
                min = 0f,
                max = 100f,
                lineColor = cpuColor,
                height = 76.dp
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                metrics.cpuPerCorePercent.forEachIndexed { idx, value ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = "C$idx ${value.roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // SoC Temperature + Throttling Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            val temp = metrics.socTempCelsius ?: 0f
            val tempColor = thresholdColor(temp, warn = 65f, crit = 78f, base = PiGreen)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.metric_temp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = metrics.socTempCelsius?.let { String.format("%.1f °C", it) } ?: "N/A",
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    )
                    val healthy = metrics.throttling?.isHealthy ?: true
                    PillBadge(
                        text = if (healthy) stringResource(R.string.status_healthy) else stringResource(R.string.status_throttled),
                        color = if (healthy) PiGreen else PiRed
                    )
                }
                RingGauge(
                    progress = ((temp - 25f) / 60f).coerceIn(0f, 1f),
                    label = "${temp.roundToInt()}°",
                    color = tempColor
                )
            }

            GradientAreaSparkline(
                values = history.mapNotNull { it.socTempCelsius },
                min = 30f,
                max = 85f,
                lineColor = tempColor,
                height = 76.dp
            )
        }

        // Memory (RAM) & Storage Card
        PiCard(modifier = Modifier.fillMaxWidth()) {
            val ramPct = if (metrics.ramTotalBytes > 0) (metrics.ramUsedBytes.toFloat() / metrics.ramTotalBytes.toFloat()) else 0f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(stringResource(R.string.metric_ram), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "${formatBytesGb(metrics.ramUsedBytes)} / ${formatBytesGb(metrics.ramTotalBytes)}",
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    )
                }
                RingGauge(
                    progress = ramPct,
                    label = "${(ramPct * 100f).roundToInt()}%",
                    color = PiPurple
                )
            }
            LinearProgressIndicator(
                progress = { ramPct },
                color = PiPurple,
                modifier = Modifier.fillMaxWidth()
            )

            metrics.disks.firstOrNull()?.let { disk ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${stringResource(R.string.metric_disk)} (${disk.mountPoint})", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "${formatBytesGb(disk.usedBytes)} / ${formatBytesGb(disk.totalBytes)} · ${disk.usedPercent.roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                    )
                }
                LinearProgressIndicator(
                    progress = { (disk.usedPercent / 100f).coerceIn(0f, 1f) },
                    color = PiBlue,
                    modifier = Modifier.fillMaxWidth()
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
                        Text(stringResource(R.string.metric_network), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = "↓ ${formatRateAuto(net.rxBytesPerSec)} · ↑ ${formatRateAuto(net.txBytesPerSec)}",
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        )
                    }
                    PillBadge(text = net.iface, color = PiTeal)
                }
                val rxKbValues = history.mapNotNull { it.network.firstOrNull()?.rxBytesPerSec?.toFloat()?.div(1024f) }
                val peakKb = (rxKbValues.maxOrNull() ?: 64f).coerceAtLeast(64f)
                GradientAreaSparkline(
                    values = rxKbValues,
                    min = 0f,
                    max = peakKb,
                    lineColor = PiTeal,
                    height = 68.dp
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "RX: ${formatBytesShort(net.rxBytesTotal)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "TX: ${formatBytesShort(net.txBytesTotal)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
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
                    Text(stringResource(R.string.tab_docker), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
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
                            StatusDot(color = if (c.state == ContainerState.RUNNING) PiGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        }
                        Text(
                            text = c.cpuPercent?.let { String.format("%.1f%%", it) } ?: "—",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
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
                    Text(stringResource(R.string.tab_processes), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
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
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        }
                        Text(
                            text = String.format("%.1f%% · %s", p.cpuPercent, formatBytesShort(p.memoryBytes)),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private fun thresholdColor(value: Float, warn: Float, crit: Float, base: Color): Color = when {
    value >= crit -> PiRed
    value >= warn -> PiAmber
    else -> base
}
