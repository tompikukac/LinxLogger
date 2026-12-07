package com.example.linxlogger

import com.example.linxlogger.ble.Trend
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.data.Retention
import com.example.linxlogger.upload.SyncState
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText
import com.example.linxlogger.upload.UploadBatch
import com.example.linxlogger.upload.UploadConfig
import com.example.linxlogger.upload.InfluxLine
import com.example.linxlogger.upload.InfluxUploader
import com.example.linxlogger.upload.UploadHttp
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
        val (ok, none) = UploadSettings.validate("192.168.1.20:8086", " home ", " linxlogger ", " tok-123== ", " Alice ")
        assertEquals(UploadConfig("http://192.168.1.20:8086/", "home", "linxlogger", "tok-123==", "Alice"), ok)
        assertTrue(none.isEmpty())
        val (bad, errors) = UploadSettings.validate("http://example.com", "", "_monitoring", "a b", "")
        assertNull(bad)
        assertEquals(setOf("url", "org", "bucket", "token", "name"), errors.keys)
    }

    @Test fun tokenNeverPrinted() {
        val c = UploadConfig("http://10.0.0.2:8086/", "home", "linxlogger", "SECRET-TOKEN", "Alice")
        assertFalse(c.toString().contains("SECRET"))
        assertFalse(c.fingerprint.contains("SECRET"))
    }

    @Test fun sameTargetIgnoresTokenAndName() {
        val c = UploadConfig("http://10.0.0.2:8086/", "home", "linxlogger", "t1", "Alice")
        assertTrue(c.sameTarget(c.copy(token = "t2", userName = "Bob")))
        assertFalse(c.sameTarget(c.copy(bucket = "other")))
        assertFalse(c.sameTarget(c.copy(organisation = "other")))
        assertFalse(c.sameTarget(c.copy(serverUrl = "http://10.0.0.3:8086/")))
        assertFalse(c.sameTarget(null))
        assertTrue(c.fingerprint != c.copy(token = "t2").fingerprint)
    }
}

class InfluxLineTest {
    private val t = 1_764_799_358_000L

    @Test fun pointMatchesTheServerSchema() = assertEquals(
        "glucose,user=Alice sgv_mgdl=92i,mmol=5.1,direction=\"Flat\",status=0i,warning=0i 1764799358000",
        InfluxLine.point(UploadItem(t, 92.0, Trend.STEADY), "Alice"),
    )

    @Test fun mmolIsTheDisplayedValue() {
        // 127 mg/dL = 7.048 → 7.0 (as on the phone), 70 → 3.885 → 3.9
        assertTrue(InfluxLine.point(UploadItem(t, 127.0, Trend.UNKNOWN), "A").contains("mmol=7.0,"))
        assertTrue(InfluxLine.point(UploadItem(t, 70.0, Trend.UNKNOWN), "A").contains("mmol=3.9,"))
        assertTrue(InfluxLine.point(UploadItem(t, 70.0, Trend.UNKNOWN), "A").contains("direction=\"None\""))
    }

    @Test fun statusOctetsAreWritten() =
        assertTrue(InfluxLine.point(UploadItem(t, 100.0, Trend.RISING, status = 2, warning = 64), "A")
            .contains("direction=\"SingleUp\",status=2i,warning=64i "))

    @Test fun tagEscaping() {
        assertEquals("Anna\\ M\\,x\\=1", InfluxLine.escapeTag("Anna M,x=1"))
        assertTrue(InfluxLine.point(UploadItem(t, 92.0, Trend.STEADY), "Anna Mária").startsWith("glucose,user=Anna\\ Mária sgv"))
        assertEquals("a\\\"b\\\\", InfluxLine.escapeString("a\"b\\"))
    }

    @Test fun bodyIsOneLinePerReading() =
        assertEquals(2, InfluxLine.body(listOf(UploadItem(t, 90.0, Trend.STEADY), UploadItem(t + 60_000, 91.0, Trend.STEADY)), "A").lines().size)

    @Test fun writeUrl() = assertEquals(
        "http://10.0.0.2:8086/api/v2/write?org=my%20home&bucket=linxlogger&precision=ms",
        InfluxLine.writeUrl(UploadConfig("http://10.0.0.2:8086/", "my home", "linxlogger", "t", "A")),
    )

    @Test fun writeResults() {
        assertEquals(UploadResult.Success, InfluxLine.resultFor(204))
        for (c in listOf(400, 401, 403, 404)) assertTrue("$c", InfluxLine.resultFor(c) is UploadResult.PermanentError)
        for (c in listOf(413, 429, 500, 503)) assertTrue("$c", InfluxLine.resultFor(c) is UploadResult.RetryableError)
        assertTrue((InfluxLine.resultFor(404) as UploadResult.PermanentError).message.contains("bucket"))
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
    private val cfg = UploadConfig("http://192.168.1.20:8086/", "home", "linxlogger", "token", "Alice")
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

class InfluxUploaderTest {
    private val cfg = UploadConfig("http://10.0.0.2:8086/", "home", "linxlogger", "tok", "Alice")
    private val items = (0 until 10).map { UploadItem(1_764_799_358_000L + it * 60_000L, 100.0, Trend.STEADY) }

    /** Fake server: answers [codeFor] for each request body, records the bodies and auth headers. */
    private class Fake(val codeFor: (lines: Int) -> Int) : okhttp3.Interceptor {
        val bodies = mutableListOf<String>(); val auth = mutableListOf<String?>()
        override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
            val buf = okio.Buffer(); chain.request().body?.writeTo(buf)
            val body = buf.readUtf8(); bodies += body; auth += chain.request().header("Authorization")
            val lines = if (body.isEmpty()) 0 else body.lines().size
            return okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(codeFor(lines)).message("x").body(okhttp3.ResponseBody.create(null, "")).build()
        }
    }
    private fun client(f: Fake) = okhttp3.OkHttpClient.Builder().addInterceptor(f).build()

    @Test fun writesOneBatchWithTheToken() = kotlinx.coroutines.runBlocking {
        val f = Fake { 204 }
        assertEquals(UploadResult.Success, InfluxUploader(cfg, client(f)).upload(items))
        assertEquals(1, f.bodies.size)
        assertEquals("Token tok", f.auth.single())
    }

    @Test fun tooLargeIsSplitInHalves() = kotlinx.coroutines.runBlocking {
        val f = Fake { lines -> if (lines > 3) 413 else 204 }
        assertEquals(UploadResult.Success, InfluxUploader(cfg, client(f)).upload(items))
        assertEquals(10, f.bodies.filter { it.lines().size <= 3 }.sumOf { it.lines().size })
    }

    @Test fun permanentErrorStopsTheSplit() = kotlinx.coroutines.runBlocking {
        val f = Fake { 401 }
        assertTrue(InfluxUploader(cfg, client(f)).upload(items) is UploadResult.PermanentError)
        assertEquals(1, f.bodies.size)
    }

    @Test fun testConnectionIsAnEmptyWrite() = kotlinx.coroutines.runBlocking {
        val f = Fake { 204 }
        assertEquals(UploadResult.Success, InfluxUploader(cfg, client(f)).test())
        assertEquals("", f.bodies.single())
    }
}
