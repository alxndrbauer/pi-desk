package dev.pidesk.app.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pidesk.app.R
import dev.pidesk.app.model.ChartSample
import dev.pidesk.app.model.HistoryRange
import dev.pidesk.app.model.bucketTimeSeries
import dev.pidesk.app.ui.theme.tabularMono
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun PiCard(
    modifier: Modifier = Modifier,
    isHighlighted: Boolean = false,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = if (isHighlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (isHighlighted) 1.5.dp else 0.5.dp,
            color = if (isHighlighted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

@Composable
fun StatusDot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun PillBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun RingGauge(
    progress: Float,
    label: String,
    color: Color,
    size: Dp = 54.dp,
    modifier: Modifier = Modifier
) {
    val clamped = progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = clamped,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "ring_gauge_progress"
    )
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val strokeWidth = 5.5.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(this.size.width - strokeWidth, this.size.height - strokeWidth)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 360f * animatedProgress,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabularMono().copy(
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1
        )
    }
}

@Composable
fun GradientAreaSparkline(
    values: List<Float>,
    min: Float,
    max: Float,
    lineColor: Color,
    height: Dp = 76.dp,
    showGridLines: Boolean = true,
    timestampsMs: List<Long> = emptyList(),
    minLabel: String? = null,
    maxLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
                clipRect {
                    if (showGridLines) {
                        val levels = listOf(0.12f, 0.5f, 0.88f)
                        levels.forEach { frac ->
                            val y = size.height * frac
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 1f
                            )
                        }
                    }
                    if (values.isEmpty()) return@clipRect

                    val range = (max - min).coerceAtLeast(1f)
                    if (values.size == 1) {
                        val norm = ((values.first() - min) / range).coerceIn(0f, 1f)
                        val y = size.height - norm * size.height
                        val dotX = (size.width - 6.dp.toPx()).coerceAtLeast(0f)
                        drawLine(
                            color = lineColor.copy(alpha = 0.35f),
                            start = Offset(0f, y),
                            end = Offset(dotX, y),
                            strokeWidth = 2f,
                            cap = StrokeCap.Round
                        )
                        val pt = Offset(dotX, y)
                        drawCircle(
                            color = lineColor.copy(alpha = 0.22f),
                            radius = 9f,
                            center = pt
                        )
                        drawCircle(
                            color = lineColor,
                            radius = 4.5f,
                            center = pt
                        )
                        return@clipRect
                    }

                    val stepX = size.width / (values.size - 1).coerceAtLeast(1)
                    val points = values.mapIndexed { idx, v ->
                        val x = idx * stepX
                        val norm = ((v - min) / range).coerceIn(0f, 1f)
                        Offset(x, size.height - norm * size.height)
                    }

                    val linePath = Path()
                    val fillPath = Path()

                    linePath.moveTo(points.first().x, points.first().y)
                    fillPath.moveTo(points.first().x, size.height)
                    fillPath.lineTo(points.first().x, points.first().y)

                    for (i in 0 until points.lastIndex) {
                        val p0 = points[i]
                        val p1 = points[i + 1]
                        val midX = (p0.x + p1.x) / 2f
                        linePath.cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                        fillPath.cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                    }
                    fillPath.lineTo(points.last().x, size.height)
                    fillPath.close()

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
                            startY = 0f,
                            endY = size.height
                        )
                    )
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                    )
                    val last = points.last()
                    drawCircle(
                        color = lineColor.copy(alpha = 0.22f),
                        radius = 9f,
                        center = last
                    )
                    drawCircle(
                        color = lineColor,
                        radius = 4.5f,
                        center = last
                    )
                }
            }

            if (maxLabel != null) {
                Text(
                    text = maxLabel,
                    style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 2.dp, top = 1.dp)
                )
            }
            if (minLabel != null) {
                Text(
                    text = minLabel,
                    style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 2.dp, bottom = 1.dp)
                )
            }
        }

        if (timestampsMs.isNotEmpty()) {
            val spanSec = ((timestampsMs.last() - timestampsMs.first()).coerceAtLeast(0L)) / 1000L
            val windowText = if (timestampsMs.size < 2 || spanSec == 0L) {
                stringResource(R.string.chart_collecting)
            } else {
                formatDurationWindow(spanSec)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatClockTime(timestampsMs.first()),
                    style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = windowText,
                    style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = stringResource(R.string.chart_now),
                    style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

private val clockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private fun formatClockTime(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()
        .format(clockFormatter)

private fun formatDurationWindow(totalSeconds: Long): String {
    val hours = totalSeconds / 3600L
    val mins = (totalSeconds % 3600L) / 60L
    val secs = totalSeconds % 60L
    return when {
        hours > 0 -> if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
        mins > 0 -> if (secs > 0) "${mins}m ${secs}s" else "${mins}m"
        else -> "${secs}s"
    }
}

@Composable
fun HistoryAreaChart(
    samples: List<ChartSample>,
    range: HistoryRange,
    min: Float,
    max: Float,
    lineColor: Color,
    minLabel: String,
    maxLabel: String,
    height: Dp = 88.dp,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val nowMs = samples.maxOfOrNull { it.timestampMs } ?: System.currentTimeMillis()
    val segments = bucketTimeSeries(samples = samples, nowMs = nowMs, range = range)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
                clipRect {
                    listOf(0.12f, 0.5f, 0.88f).forEach { frac ->
                        val y = size.height * frac
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1f
                        )
                    }
                    // Midpoint vertical guide matching midTickLabel
                    drawLine(
                        color = gridColor.copy(alpha = 0.25f),
                        start = Offset(size.width * 0.5f, 0f),
                        end = Offset(size.width * 0.5f, size.height),
                        strokeWidth = 1f
                    )

                    if (segments.isEmpty()) return@clipRect

                    val dataRange = (max - min).coerceAtLeast(1f)
                    val lastSegIdx = segments.lastIndex

                    segments.forEachIndexed { segIdx, seg ->
                        val offsets = seg.map { pt ->
                            val x = pt.normalizedX * size.width
                            val norm = ((pt.value - min) / dataRange).coerceIn(0f, 1f)
                            val y = size.height - norm * size.height
                            Offset(x, y)
                        }

                        if (offsets.size == 1) {
                            val pt = offsets.first()
                            drawCircle(
                                color = lineColor.copy(alpha = 0.22f),
                                radius = if (segIdx == lastSegIdx) 9f else 6f,
                                center = pt
                            )
                            drawCircle(
                                color = lineColor,
                                radius = if (segIdx == lastSegIdx) 4.5f else 3f,
                                center = pt
                            )
                        } else {
                            val linePath = Path()
                            val fillPath = Path()
                            linePath.moveTo(offsets.first().x, offsets.first().y)
                            fillPath.moveTo(offsets.first().x, size.height)
                            fillPath.lineTo(offsets.first().x, offsets.first().y)

                            for (i in 0 until offsets.lastIndex) {
                                val p0 = offsets[i]
                                val p1 = offsets[i + 1]
                                val midX = (p0.x + p1.x) / 2f
                                linePath.cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                                fillPath.cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                            }
                            fillPath.lineTo(offsets.last().x, size.height)
                            fillPath.close()

                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
                                    startY = 0f,
                                    endY = size.height
                                )
                            )
                            drawPath(
                                path = linePath,
                                color = lineColor,
                                style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                            )

                            if (segIdx == lastSegIdx) {
                                val last = offsets.last()
                                drawCircle(
                                    color = lineColor.copy(alpha = 0.22f),
                                    radius = 9f,
                                    center = last
                                )
                                drawCircle(
                                    color = lineColor,
                                    radius = 4.5f,
                                    center = last
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = maxLabel,
                style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 2.dp, top = 1.dp)
            )
            Text(
                text = minLabel,
                style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 2.dp, bottom = 1.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = range.startTickLabel,
                style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = range.midTickLabel,
                style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = stringResource(R.string.chart_now),
                style = MaterialTheme.typography.labelSmall.tabularMono().copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
fun MetadataTile(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.tabularMono().copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PiSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.height(48.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions.Default,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_clear_search),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun PiStatusBanner(
    message: String,
    containerColor: Color,
    contentColor: Color,
    icon: ImageVector? = null,
    iconTint: Color = contentColor,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = message,
                color = contentColor,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                content = actions
            )
        }
    }
}

fun formatBytesGb(bytes: Long): String = String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)

fun formatBytesShort(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> String.format(Locale.US, "%.0f MB", bytes / 1_048_576.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "${bytes} B"
}

fun formatRateAuto(bytesPerSec: Double): String = when {
    bytesPerSec >= 1_048_576.0 -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1_048_576.0)
    bytesPerSec >= 1024.0 -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
    else -> String.format(Locale.US, "%.0f B/s", bytesPerSec.coerceAtLeast(0.0))
}

fun formatUptime(seconds: Long): String {
    val days = seconds / 86_400
    val hours = (seconds % 86_400) / 3_600
    val mins = (seconds % 3_600) / 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${mins}m"
        else -> "${mins}m"
    }
}
