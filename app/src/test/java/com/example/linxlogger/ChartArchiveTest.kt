package com.example.linxlogger

import com.example.linxlogger.ui.ChartArchive
import com.example.linxlogger.ui.ChartBucket
import com.example.linxlogger.ui.ChartMath
import com.example.linxlogger.ui.ChartViewport
import com.example.linxlogger.ui.ChartViewport.Companion.HOUR_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Scrolling the chart back past the 14 days in memory (2026-12-30). */
class ChartArchiveTest {
    private val now = 1_765_000_000_000L
    private val day = 24 * HOUR_MS
    private val historyFrom = now - 14 * day

    private fun archive(from: Long, to: Long, bucket: Long, buckets: List<ChartBucket> = emptyList(), hourlyUntil: Long? = null) =
        ChartArchive(from, to, bucket, buckets, hourlyUntil)

    // ── what to load ─────────────────────────────────────────────────────
    @Test fun nothingWithinTheFourteenDays() {
        assertNull(ChartArchive.request(now - 2 * HOUR_MS, now, historyFrom, null))
        assertNull(ChartArchive.request(historyFrom, historyFrom + 14 * day, historyFrom, null))
    }

    @Test fun loadsTheWindowPlusOneWidthEachSideButNotIntoTheHistory() {
        val start = now - 30 * day
        val req = ChartArchive.request(start, start + 2 * HOUR_MS, historyFrom, null)!!
        assertEquals(start - 2 * HOUR_MS, req.fromMs)
        assertEquals(start + 4 * HOUR_MS, req.toMs)
        assertEquals(60_000L, req.bucketMs)                       // ≤ 24 h: every reading
        // A window across the 14-day edge stops at the history.
        val across = ChartArchive.request(historyFrom - day, historyFrom + day, historyFrom, null)!!
        assertEquals(historyFrom, across.toMs)
        assertEquals(2 * 60_000L, across.bucketMs)               // 2 days: 2-minute buckets
    }

    @Test fun noReloadWhileTheLoadedPartCoversTheWindowFinelyEnough() {
        val start = now - 30 * day
        val loaded = archive(start - 2 * HOUR_MS, start + 4 * HOUR_MS, 60_000L)
        assertNull(ChartArchive.request(start + HOUR_MS, start + 3 * HOUR_MS, historyFrom, loaded))   // short pan
        assertNotNull(ChartArchive.request(start + 3 * HOUR_MS, start + 5 * HOUR_MS, historyFrom, loaded)) // past its end
        // Zoomed out from a 14-day load at 5-min buckets to … still fine; zoomed in to 2 h needs every reading.
        val wide = archive(start - 14 * day, start + 14 * day, 5 * 60_000L)
        assertNull(ChartArchive.request(start, start + 7 * day, historyFrom, wide))
        assertNotNull(ChartArchive.request(start, start + 2 * HOUR_MS, historyFrom, wide))
    }

    // ── how far back ─────────────────────────────────────────────────────
    @Test fun scrollsBackToTheOldestReading() {
        val oldest = now - 60 * day
        val far = ChartViewport.clamp(2 * HOUR_MS, now - 100 * day, now, oldest)
        assertEquals(oldest + 2 * HOUR_MS, far.end(now))
        // Unknown oldest, or data younger than 14 days: the 14 days stay reachable.
        assertEquals(historyFrom + 2 * HOUR_MS, ChartViewport.clamp(2 * HOUR_MS, now - 100 * day, now, null).end(now))
        assertEquals(historyFrom + 2 * HOUR_MS, ChartViewport.clamp(2 * HOUR_MS, now - 100 * day, now, now - day).end(now))
    }

    @Test fun panningBackKeepsGoingPastFourteenDays() {
        val vp = ChartViewport(2 * HOUR_MS, now - 20 * day)
        val moved = ChartViewport.transform(vp, 1.0, 0.5, -1.0, now, now - 60 * day)
        assertEquals(now - 20 * day - 2 * HOUR_MS, moved.end(now))
    }

    // ── merging and stats ────────────────────────────────────────────────
    @Test fun archiveOnlyInFrontOfTheHistory() {
        val older = listOf(historyFrom + 60_000L to 6.0)
        val arch = archive(0, historyFrom + day, 60_000L, listOf(
            ChartBucket(historyFrom - 60_000L, 5.0, 5.0, 5.0, 1),
            ChartBucket(historyFrom + 60_000L, 9.0, 9.0, 9.0, 1),   // overlaps the history: the history wins
        ))
        val all = ChartMath.merge(listOf(now to 7.0), older, arch)
        assertEquals(listOf(historyFrom - 60_000L to 5.0, historyFrom + 60_000L to 6.0, now to 7.0), all)
    }

    @Test fun windowStatsCountEveryReadingOfTheBuckets() {
        val t = now - 30 * day
        val arch = archive(t - day, t + day, 5 * 60_000L, listOf(
            ChartBucket(t, 4.0, 5.0, 6.0, 5),
            ChartBucket(t + 5 * 60_000L, 7.0, 8.0, 12.0, 5),
            ChartBucket(t + day / 2, 3.0, 3.0, 3.0, 1),            // outside the window
        ))
        val s = ChartMath.windowStats(emptyList(), t - HOUR_MS, t + HOUR_MS, arch)!!
        assertEquals(4.0, s.min, 1e-9)
        assertEquals(12.0, s.max, 1e-9)
        assertEquals(6.5, s.avg, 1e-9)
        assertEquals(10, s.count)
        assertNull(ChartMath.windowStats(emptyList(), t + 2 * day, t + 3 * day, arch))
    }
}
