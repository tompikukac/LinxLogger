package com.example.linxlogger

import com.example.linxlogger.ble.Trend
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.data.Retention
import com.example.linxlogger.upload.SyncState
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText
import com.example.linxlogger.upload.UploadBatch
import com.example.linxlogger.upload.UploadConfig
import com.example.linxlogger.upload.UploadHttp
import com.example.linxlogger.upload.UploadResult
import com.example.linxlogger.upload.UploadSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.util.Locale

class UploadSettingsTest {
    private fun url(s: String) = UploadSettings.normaliseUrl(s)

    @Test fun privateHttpIsAcceptedAndNormalised() =
        assertEquals("http://192.168.1.20:8086/", url(" http://192.168.1.20:8086 ").getOrThrow())

    @Test fun missingSchemeOnHomeNetworkMeansHttp() =
        assertEquals("http://192.168.1.20:8086/", url("192.168.1.20:8086").getOrThrow())

    @Test fun missingSchemeElsewhereMeansHttps() =
        assertEquals("https://ns.example.com/", url("ns.example.com").getOrThrow())

    @Test fun publicHttpIsRefused() = assertTrue(url("http://ns.example.com").isFailure)

    @Test fun tailscaleHttpsWithPathKeepsPath() =
        assertEquals("https://nas.tail1234.ts.net/ns/", url("https://NAS.tail1234.ts.net/ns/").getOrThrow())

    @Test fun otherSchemesAndQueriesAreRefused() {
        assertTrue(url("ftp://192.168.1.20").isFailure)
        assertTrue(url("http://192.168.1.20:8086/?token=x").isFailure)
        assertTrue(url("").isFailure)
    }

    @Test fun privateHosts() {
        listOf("10.0.0.5", "172.16.0.1", "172.31.255.1", "192.168.0.1", "127.0.0.1", "100.64.0.1", "100.127.1.1",
            "localhost", "nas.local", "server.lan").forEach { assertTrue(it, UploadSettings.isPrivateHost(it)) }
        listOf("172.32.0.1", "8.8.8.8", "100.128.0.1", "192.169.0.1", "example.com", "192.168.1")
            .forEach { assertFalse(it, UploadSettings.isPrivateHost(it)) }
    }

    @Test fun userNameRules() {
        assertNull(UploadSettings.userNameError("Alice"))
        assertNull(UploadSettings.userNameError("Anna-Mária_2 "))
        assertTrue(UploadSettings.userNameError("") != null)
        assertTrue(UploadSettings.userNameError("a".repeat(33)) != null)
        assertTrue(UploadSettings.userNameError("Alice; DROP") != null)
    }

    @Test fun validateReturnsTrimmedConfigOrErrors() {
        val (ok, none) = UploadSettings.validate("192.168.1.20:8086", " Alice ")
        assertEquals(UploadConfig("http://192.168.1.20:8086/", "Alice"), ok)
        assertTrue(none.isEmpty())
        val (bad, errors) = UploadSettings.validate("http://example.com", "")
        assertNull(bad)
        assertEquals(setOf("url", "name"), errors.keys)
    }
}

class UploadHttpTest {
    @Test fun directionNames() {
        val expected = mapOf(
            Trend.RISING_FAST to "DoubleUp", Trend.RISING to "SingleUp", Trend.RISING_SLOW to "FortyFiveUp",
            Trend.STEADY to "Flat", Trend.FALLING_SLOW to "FortyFiveDown", Trend.FALLING to "SingleDown",
            Trend.FALLING_FAST to "DoubleDown", Trend.UNKNOWN to "None",
        )
        Trend.entries.forEach { assertEquals(expected[it], UploadHttp.direction(it)) }
    }

    @Test fun httpCodes() {
        assertEquals(UploadResult.Success, UploadHttp.resultFor(204))
        listOf(400, 401, 403, 404).forEach { assertTrue("$it", UploadHttp.resultFor(it) is UploadResult.PermanentError) }
        listOf(429, 500, 503).forEach { assertTrue("$it", UploadHttp.resultFor(it) is UploadResult.RetryableError) }
    }

    @Test fun connectionProblemsAreUnreachableNotErrors() {
        listOf(ConnectException(), SocketTimeoutException(), UnknownHostException(), IOException())
            .forEach { assertTrue(UploadHttp.resultFor(it) is UploadResult.Unreachable) }
        assertTrue(UploadHttp.resultFor(IllegalStateException()) is UploadResult.RetryableError)
    }
}

class UploadBatchTest {
    private val session = 1_764_090_458_000L
    private fun row(offset: Int, mgdl: Double, status: Int = 0, s: Long = session) = ReadingEntity(
        sessionStartMillis = s, timeOffsetMin = offset, epochMillis = s + offset * 60_000L, mgdl = mgdl,
        status = status, calTemp = 0, warning = 0, sensorMac = "DE:AD:BE:EF:00:01", receivedAtMillis = 0,
    )

    @Test fun eachReadingGetsItsOwnHistoricalTrend() {
        // Context: steady at 100 for offsets 0..14, then rising 4 mg/dL/min from 15 on.
        val context = (0..14).map { row(it, 100.0) }
        val pending = listOf(row(15, 100.0)) + (16..40).map { row(it, 100.0 + (it - 15) * 4) }
        val b = UploadBatch.prepare(pending, context)
        assertEquals(Trend.STEADY, b.items.first().trend)          // 15 min before offset 15: flat
        assertEquals(Trend.RISING_FAST, b.items.last().trend)      // 4 mg/dL/min
        assertEquals(pending.size, b.items.size)
    }

    @Test fun tooFewPointsGiveUnknown() {
        val b = UploadBatch.prepare(listOf(row(100, 100.0)), emptyList())
        assertEquals(Trend.UNKNOWN, b.items.single().trend)
    }

    @Test fun severeReadingsAreSkippedNotSent() {
        val pending = listOf(row(1, 100.0), row(2, 400.0, status = 0x08), row(3, 101.0))
        val b = UploadBatch.prepare(pending, emptyList())
        assertEquals(listOf(1, 3), b.sent.map { it.timeOffsetMin })
        assertEquals(listOf(2), b.skipped.map { it.timeOffsetMin })
        assertEquals(2, b.items.size)
    }

    @Test fun trendStaysWithinItsSession() {
        val other = 2_000_000_000_000L
        val context = (0..14).map { row(it, 300.0, s = other) }    // another sensor, same offsets
        val pending = (0..14).map { row(it, 100.0) }
        assertEquals(Trend.STEADY, UploadBatch.prepare(pending, context).items.last().trend)
    }
}

class SyncStatusTextTest {
    private val zone = java.util.TimeZone.getTimeZone("Europe/Budapest")
    private val now = ZonedDateTime.of(2026, 12, 4, 23, 50, 0, 0, zone.toZoneId()).toInstant().toEpochMilli()
    private val cfg = UploadConfig("http://192.168.1.20:8086/", "Alice")
    private fun line(s: SyncStatus) = java.util.TimeZone.getDefault().let { old ->
        java.util.TimeZone.setDefault(zone)
        try { SyncStatusText.line(s, now, Locale.UK) } finally { java.util.TimeZone.setDefault(old) }
    }

    @Test fun off() = assertEquals("Server upload off — set it up in Settings", line(SyncStatus()))

    @Test fun synced() = assertEquals(
        "Server: synced 23:42 · 0 waiting",
        line(SyncStatus(cfg, SyncState(lastSyncedAt = now - 8 * 60_000L)))
    )

    @Test fun awayFromHome() {
        val since = ZonedDateTime.of(2026, 12, 3, 8, 0, 0, 0, zone.toZoneId()).toInstant().toEpochMilli()
        val s = SyncStatus(cfg, SyncState(lastSyncedAt = since, lastError = "Server not reachable (ConnectException)", unreachable = true), 1234, since)
        assertEquals("Server not reachable · 1,234 waiting since 3 Dec", line(s))
        assertFalse(SyncStatusText.isProblem(s))   // normal away from home — not red
    }

    @Test fun wrongTokenIsAProblem() {
        val s = SyncStatus(cfg, SyncState(lastError = "HTTP 401 — check the access token", blockedConfig = cfg.fingerprint), 12)
        assertEquals("HTTP 401 — check the access token · 12 waiting", line(s))
        assertTrue(SyncStatusText.isProblem(s))
        assertTrue(s.blocked)
    }

    @Test fun newConfigIsNotBlockedByAnOldError() {
        val other = cfg.copy(userName = "Bob")
        assertFalse(SyncStatus(other, SyncState(lastError = "HTTP 401", blockedConfig = cfg.fingerprint)).blocked)
    }

    @Test fun firstUpload() = assertEquals("Not uploaded yet · 5 waiting", line(SyncStatus(cfg, SyncState(), 5)))
}

class UploadGuardTest {
    private val now = 1_800_000_000_000L
    private val day = Retention.DAY_MS

    @Test fun uploadedHourRollsUp() = assertTrue(Retention.canRollUpHour(Retention.hourStart(now - 100 * day), false, now))

    @Test fun waitingHourStaysRawUnder180Days() =
        assertFalse(Retention.canRollUpHour(Retention.hourStart(now - 100 * day), true, now))

    @Test fun waitingHourRollsUpAfter180Days() =
        assertTrue(Retention.canRollUpHour(Retention.hourStart(now - 181 * day), true, now))
}
