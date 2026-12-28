package dev.pidesk.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.SystemMetrics
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OverviewScreen(metrics: SystemMetrics?, history: List<SystemMetrics>) {
    if (metrics == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Waiting for telemetry…", style = MaterialTheme.typography.bodyLarge)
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
        Text(
            text = "${metrics.hostname} · ${metrics.osPrettyName} (${metrics.architecture})",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // CPU Card + Live 5-min Sparkline
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.metric_cpu), style = MaterialTheme.typography.labelLarge)
                    Text(
                        "${metrics.cpuTotalPercent.roundToInt()}%",
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    )
                }
                SparklineCanvas(
                    values = history.map { it.cpuTotalPercent },
                    min = 0f,
                    max = 100f,
                    lineColor = MaterialTheme.colorScheme.primary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    metrics.cpuPerCorePercent.forEachIndexed { idx, value ->
                        AssistChip(
                            onClick = {},
                            label = { Text("C$idx: ${value.roundToInt()}%", fontFamily = FontFamily.Monospace) }
                        )
                    }
                }
            }
        }

        // SoC Temperature + Throttling Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.metric_temp), style = MaterialTheme.typography.labelLarge)
                    Text(
                        metrics.socTempCelsius?.let { String.format("%.1f °C", it) } ?: "N/A",
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    )
                }
                SparklineCanvas(
                    values = history.mapNotNull { it.socTempCelsius },
                    min = 30f,
                    max = 85f,
                    lineColor = MaterialTheme.colorScheme.tertiary
                )
                val healthy = metrics.throttling?.isHealthy ?: true
                Text(
                    text = if (healthy) stringResource(R.string.status_healthy) else stringResource(R.string.status_throttled),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (healthy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
        }

        // RAM & Disk Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val ramPct = if (metrics.ramTotalBytes > 0) (metrics.ramUsedBytes.toFloat() / metrics.ramTotalBytes.toFloat()) else 0f
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.metric_ram), style = MaterialTheme.typography.labelLarge)
                    Text(
                        "${formatGb(metrics.ramUsedBytes)} / ${formatGb(metrics.ramTotalBytes)}",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                LinearProgressIndicator(progress = { ramPct }, modifier = Modifier.fillMaxWidth())
                metrics.disks.firstOrNull()?.let { disk ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${stringResource(R.string.metric_disk)} (${disk.mountPoint})", style = MaterialTheme.typography.labelLarge)
                        Text("${disk.usedPercent.roundToInt()}%", fontFamily = FontFamily.Monospace)
                    }
                    LinearProgressIndicator(progress = { disk.usedPercent / 100f }, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        // Network Card
        metrics.network.firstOrNull()?.let { net ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${stringResource(R.string.metric_network)} (${net.iface})", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "↓ ${formatRate(net.rxBytesPerSec)} · ↑ ${formatRate(net.txBytesPerSec)}",
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                    )
                    SparklineCanvas(
                        values = history.mapNotNull { it.network.firstOrNull()?.rxBytesPerSec?.toFloat()?.div(1_048_576f) },
                        min = 0f,
                        max = 25f,
                        lineColor = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }
    }
}

@Composable
private fun SparklineCanvas(values: List<Float>, min: Float, max: Float, lineColor: Color) {
    Canvas(modifier = Modifier.fillMaxWidth().height(64.dp)) {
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
        drawPath(path = path, color = lineColor, style = Stroke(width = 5f, cap = StrokeCap.Round))
        val lastNorm = ((values.last() - min) / range).coerceIn(0f, 1f)
        drawCircle(
            color = lineColor,
            radius = 8f,
            center = Offset(size.width, size.height - lastNorm * size.height)
        )
    }
}

private fun formatGb(bytes: Long): String = String.format("%.1f GB", bytes / 1_073_741_824.0)

private fun formatRate(bytesPerSec: Double): String = String.format("%.1f MB/s", bytesPerSec / 1_048_576.0)
