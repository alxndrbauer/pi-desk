package dev.pidesk.app.model

enum class HistoryRange(
    val label: String,
    val durationMs: Long,
    val bucketCount: Int,
    val startTickLabel: String,
    val midTickLabel: String
) {
    M15("15m", 15 * 60_000L, 30, "-15m", "-7m"),
    H1("1h", 60 * 60_000L, 48, "-1h", "-30m"),
    H6("6h", 6 * 3600_000L, 48, "-6h", "-3h"),
    H24("24h", 24 * 3600_000L, 48, "-24h", "-12h")
}

data class ChartSample(
    val timestampMs: Long,
    val value: Float
)

data class ChartBucketPoint(
    val normalizedX: Float,
    val value: Float,
    val bucketIndex: Int
)

fun bucketTimeSeries(
    samples: List<ChartSample>,
    nowMs: Long,
    range: HistoryRange
): List<List<ChartBucketPoint>> {
    if (samples.isEmpty()) return emptyList()

    val windowStartMs = nowMs - range.durationMs
    val bucketMs = (range.durationMs / range.bucketCount).coerceAtLeast(1L)

    val buckets = sortedMapOf<Int, MutableList<ChartSample>>()
    for (sample in samples) {
        if (sample.timestampMs < windowStartMs || sample.timestampMs > nowMs) continue
        val idx = ((sample.timestampMs - windowStartMs) / bucketMs)
            .toInt()
            .coerceIn(0, range.bucketCount - 1)
        buckets.getOrPut(idx) { mutableListOf() }.add(sample)
    }

    if (buckets.isEmpty()) return emptyList()

    val maxBucketIdx = buckets.lastKey()
    val segments = mutableListOf<MutableList<ChartBucketPoint>>()
    var prevIdx: Int? = null

    for ((idx, list) in buckets) {
        val avg = list.map { it.value }.average().toFloat()
        val rawX = if (idx == maxBucketIdx) {
            val latestTs = list.maxOf { it.timestampMs }
            if (nowMs - latestTs <= bucketMs) {
                1f
            } else {
                ((latestTs - windowStartMs).toFloat() / range.durationMs.toFloat()).coerceIn(0f, 1f)
            }
        } else {
            val centerMs = windowStartMs + idx * bucketMs + bucketMs / 2L
            ((centerMs - windowStartMs).toFloat() / range.durationMs.toFloat()).coerceIn(0f, 1f)
        }

        val point = ChartBucketPoint(
            normalizedX = rawX,
            value = avg,
            bucketIndex = idx
        )

        if (prevIdx == null || idx - prevIdx > 2) {
            segments.add(mutableListOf(point))
        } else {
            segments.last().add(point)
        }
        prevIdx = idx
    }

    return segments
}

fun mergeSystemMetricsHistory(
    vararg sources: List<SystemMetrics>,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = 7L * 24 * 3600_000L
): List<SystemMetrics> {
    val cutoff = nowMs - maxAgeMs
    val combined = sources
        .asSequence()
        .flatMap { it.asSequence() }
        .filter { it.timestampUnixMs in cutoff..(nowMs + 60_000L) }
        .sortedBy { it.timestampUnixMs }
        .toList()

    if (combined.isEmpty()) return emptyList()

    val deduped = ArrayList<SystemMetrics>(combined.size)
    for (item in combined) {
        val last = deduped.lastOrNull()
        if (last != null && item.timestampUnixMs - last.timestampUnixMs < 1_500L) {
            deduped[deduped.lastIndex] = item
        } else {
            deduped.add(item)
        }
    }
    return deduped
}

fun compactSystemMetricsForMemory(
    samples: List<SystemMetrics>,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = 24L * 3600_000L
): List<SystemMetrics> {
    val cutoff = nowMs - maxAgeMs
    val fineCutoff = nowMs - 10 * 60_000L
    val out = ArrayList<SystemMetrics>(samples.size.coerceAtMost(2000))
    var lastCoarseMinute = Long.MIN_VALUE

    for (m in samples) {
        if (m.timestampUnixMs < cutoff) continue
        if (m.timestampUnixMs >= fineCutoff) {
            out.add(m)
        } else {
            val minuteBucket = m.timestampUnixMs / 60_000L
            if (minuteBucket != lastCoarseMinute) {
                out.add(m)
                lastCoarseMinute = minuteBucket
            } else if (out.isNotEmpty()) {
                out[out.lastIndex] = m
            }
        }
    }
    return out
}
