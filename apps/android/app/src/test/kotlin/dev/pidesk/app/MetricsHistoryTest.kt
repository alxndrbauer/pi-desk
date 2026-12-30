package dev.pidesk.app

import dev.pidesk.app.model.ChartSample
import dev.pidesk.app.model.HistoryRange
import dev.pidesk.app.model.SystemMetrics
import dev.pidesk.app.model.bucketTimeSeries
import dev.pidesk.app.model.mergeSystemMetricsHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsHistoryTest {

    private fun dummyMetric(tsMs: Long, cpu: Float) = SystemMetrics(
        timestampUnixMs = tsMs,
        cpuTotalPercent = cpu,
        cpuPerCorePercent = emptyList(),
        loadAvg1m = 0.5f,
        loadAvg5m = 0.4f,
        loadAvg15m = 0.3f,
        ramUsedBytes = 1024L,
        ramTotalBytes = 4096L,
        disks = emptyList(),
        network = emptyList(),
        socTempCelsius = 50f,
        throttling = null,
        uptimeSeconds = 100L,
        hostname = "pi",
        osPrettyName = "Debian",
        architecture = "aarch64"
    )

    @Test
    fun bucketTimeSeries_averagesWithinBucketAndFiltersOldSamples() {
        val now = 1_700_000_000_000L
        val samples = listOf(
            // Outside 1h window (ignored)
            ChartSample(now - 90 * 60_000L, 99f),
            // Two samples near -30m in same 75s bucket -> averaged to 50f
            ChartSample(now - 30 * 60_000L, 40f),
            ChartSample(now - 30 * 60_000L + 10_000L, 60f),
            // Sample near now
            ChartSample(now - 5_000L, 25f)
        )

        val segments = bucketTimeSeries(samples, nowMs = now, range = HistoryRange.H1)
        // Gap between -30m and now is ~24 buckets (> 2), so 2 segments
        assertEquals(2, segments.size)
        assertEquals(1, segments[0].size)
        assertEquals(50f, segments[0][0].value, 0.01f)
        assertTrue(segments[0][0].normalizedX in 0.45f..0.55f)

        assertEquals(1, segments[1].size)
        assertEquals(25f, segments[1][0].value, 0.01f)
        assertEquals(1f, segments[1][0].normalizedX, 0.01f)
    }

    @Test
    fun mergeSystemMetricsHistory_sortsDeduplicatesAndPrunes() {
        val now = 1_700_000_000_000L
        val stale = dummyMetric(now - 10L * 24 * 3600_000L, 10f)
        val a = dummyMetric(now - 60_000L, 20f)
        val bOld = dummyMetric(now - 30_000L, 30f)
        val bNew = dummyMetric(now - 29_500L, 35f) // within 1.5s -> replaces bOld
        val c = dummyMetric(now, 45f)

        val merged = mergeSystemMetricsHistory(
            listOf(stale, bOld, c),
            listOf(a, bNew),
            nowMs = now
        )

        assertEquals(3, merged.size)
        assertEquals(20f, merged[0].cpuTotalPercent, 0.01f)
        assertEquals(35f, merged[1].cpuTotalPercent, 0.01f)
        assertEquals(45f, merged[2].cpuTotalPercent, 0.01f)
    }
}
