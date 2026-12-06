package com.example.linxlogger

import com.example.linxlogger.ble.Trend
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.data.Retention
import com.example.linxlogger.upload.Nightscout
import com.example.linxlogger.upload.SyncState
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText
import com.example.linxlogger.upload.UploadBatch
import com.example.linxlogger.upload.UploadConfig
import com.example.linxlogger.upload.UploadItem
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
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class UploadSettingsTest {
    private fun url(s: String) = UploadSettings.normaliseUrl(s)

    @Test fun privateHttpIsAcceptedAndNormalised() =
        assertEquals("http://192.168.1.20:1337/", url(" http://192.168.1.20:1337 ").getOrThrow())

    @Test fun missingSchemeOnHomeNetworkMeansHttp() =
        assertEquals("http://192.168.1.20:1337/", url("192.168.1.20:1337").getOrThrow())

    @Test fun missingSchemeElsewhereMeansHttps() =
        assertEquals("https://ns.example.com/", url("ns.example.com").getOrThrow())

    @Test fun publicHttpIsRefused() = assertTrue(url("http://ns.example.com").isFailure)

    @Test fun tailscaleHttpsWithPathKeepsPath() =
        assertEquals("https://nas.tail1234.ts.net/ns/", url("https://NAS.tail1234.ts.net/ns/").getOrThrow())

    @Test fun otherSchemesAndQueriesAreRefused() {
        assertTrue(url("ftp://192.168.1.20").isFailure)
        assertTrue(url("http://192.168.1.20:1337/?token=x").isFailure)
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

    @Test fun secretNeedsTwelveCharacters() {
        assertTrue(UploadSettings.secretError("short") != null)
        assertNull(UploadSettings.secretError("twelve-chars"))
    }

    @Test fun validateReturnsTrimmedConfigOrErrors() {
        val (ok, none) = UploadSettings.validate("192.168.1.20:1337", "abcdefghijkl", " Alice ")
        assertEquals(UploadConfig("http://192.168.1.20:1337/", "abcdefghijkl", "Alice"), ok)
        assertTrue(none.isEmpty())
        val (bad, errors) = UploadSettings.validate("http://example.com", "x", "")
        assertNull(bad)
        assertEquals(setOf("url", "secret", "name"), errors.keys)
    }
}

class NightscoutTest {
    @Test fun sha1IsLowercaseHex() {
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Nightscout.sha1("abc"))
        assertEquals(40, Nightscout.sha1("my-api-secret-123").length)
    }

    @Test fun directionsMatchNightscoutStrings() {
        val expected = mapOf(
            Trend.RISING_FAST to "DoubleUp", Trend.RISING to "SingleUp", Trend.RISING_SLOW to "FortyFiveUp",
            Trend.STEADY to "Flat", Trend.FALLING_SLOW to "FortyFiveDown", Trend.FALLING to "SingleDown",
            Trend.FALLING_FAST to "DoubleDown", Trend.UNKNOWN to "None",
        )
        Trend.entries.forEach { assertEquals(expected[it], Nightscout.direction(it)) }
    }

    @Test fun entryIsMgdlWithIsoDateAndUser() {
        val zone = ZoneId.of("Europe/Budapest")
        val t = ZonedDateTime.of(2026, 12, 3, 23, 42, 38, 0, zone).toInstant().toEpochMilli()
        val e = Nightscout.entry(UploadItem(t, 91.6, Trend.STEADY), "Alice", zone)
        assertEquals("sgv", e.type)
        assertEquals(92, e.sgv)                      // rounded mg/dL, never mmol/L
        assertEquals(t, e.date)
        assertEquals("2026-12-03T23:42:38.000+01:00", e.dateString)
        assertEquals("Flat", e.direction)
        assertEquals("LinxLogger · Alice", e.device)
    }

    @Test fun summerTimeOffsetInDateString() {
        val zone = ZoneId.of("Europe/Budapest")
        val t = ZonedDateTime.of(2026, 7, 1, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("2026-07-01T12:00:00.000+02:00", Nightscout.entry(UploadItem(t, 100.0, Trend.UNKNOWN), "A", zone).dateString)
    }

    @Test fun httpCodes() {
        assertEquals(UploadResult.Success, Nightscout.resultFor(200))
        assertTrue(Nightscout.resultFor(401) is UploadResult.PermanentError)
        assertTrue(Nightscout.resultFor(403) is UploadResult.PermanentError)
        assertTrue(Nightscout.resultFor(400) is UploadResult.PermanentError)
        assertTrue(Nightscout.resultFor(404) is UploadResult.PermanentError)
        assertTrue(Nightscout.resultFor(429) is UploadResult.RetryableError)
        assertTrue(Nightscout.resultFor(500) is UploadResult.RetryableError)
        assertTrue(Nightscout.resultFor(503) is UploadResult.RetryableError)
    }

    @Test fun connectionProblemsAreUnreachableNotErrors() {
        listOf(ConnectException(), SocketTimeoutException(), UnknownHostException(), IOException())
            .forEach { assertTrue(Nightscout.resultFor(it) is UploadResult.Unreachable) }
        assertTrue(Nightscout.resultFor(IllegalStateException()) is UploadResult.RetryableError)
    }

    @Test fun errorTextNeverContainsTheSecret() {
        val secret = "my-api-secret-123"
        listOf(401, 403, 404, 500).forEach { code ->
            val msg = (Nightscout.resultFor(code) as? UploadResult.PermanentError)?.message
                ?: (Nightscout.resultFor(code) as UploadResult.RetryableError).message
            assertFalse(msg.contains(secret) || msg.contains(Nightscout.sha1(secret)))
        }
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
    private val cfg = UploadConfig("http://192.168.1.20:1337/", "abcdefghijkl", "Alice")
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

    @Test fun wrongSecretIsAProblem() {
        val s = SyncStatus(cfg, SyncState(lastError = "HTTP 401 — check the API secret", blockedConfig = cfg.fingerprint), 12)
        assertEquals("HTTP 401 — check the API secret · 12 waiting", line(s))
        assertTrue(SyncStatusText.isProblem(s))
        assertTrue(s.blocked)
    }

    @Test fun newConfigIsNotBlockedByAnOldError() {
        val other = cfg.copy(apiSecret = "another-secret-1")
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
