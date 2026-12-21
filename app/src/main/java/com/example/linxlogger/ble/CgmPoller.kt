package com.example.linxlogger.ble

/**
 * Pulls records from the CGM via RACP (the CGM never pushes 0x2AA7 on its own): once a minute,
 * a few seconds after each record is due, triggered by the Linx app's F003 tick when the
 * screen is off. Resumes after the newest stored offset. Read-only: only RACP *report* requests.
 *
 * Scheduler thread. Owned by [CgmConnection], which tells it when the link is ready.
 */
class CgmPoller(
    private val scheduler: Scheduler,
    private val wakeLock: WakeLock,
    private val log: EventLog,
    private val session: SessionTracker,
    /** The GATT client while Ready, else null. */
    private val client: () -> GattClient?,
    private val isReady: () -> Boolean,
    /** Sensor MAC of the current connection. */
    private val sensorMac: () -> String?,
) {
    /** Receives every new CRC-valid record with its session and sensor (persisted by the owner). */
    /** Called when an RACP round has finished (the link is free for a moment). */
    var onRoundDone: (() -> Unit)? = null
    var recordSink: ((session: SessionStart, sensorMac: String, records: List<CgmRecord>) -> Unit)? = null

    /** Looks up the newest stored offset of a session (any thread) — polling waits for it. */
    var storedOffsetLookup: ((sessionStartMillis: Long, done: (Int?) -> Unit) -> Unit)? = null

    /** Newest time offset we have for the current session (memory or database). */
    var lastKnownOffset: Int? = null
        private set

    /** When the link went down (for the "back after N min" log); null while online. */
    var offlineSince: Long? = null

    private var lookupStartedAt = 0L
    private var deferred = false
    private var busy = false
    /** An RACP round is running (don't pull the client away under it). */
    val isBusy get() = busy
    private var received = 0
    private var lastPollStartedAt = 0L
    /** Warm-up end already logged (once per session). */
    private var warmUpLoggedFor = 0L

    /** First offset requested by the running round. */
    private var roundFrom = 0
    /** Oldest offset this round dropped for a bad CRC — the resume point stays before it. */
    private var roundHole: Int? = null
    /** The hole of the previous rounds and how often it was asked for again. */
    private var lastHole: Int? = null
    private var holeRetries = 0

    private val pollTask = Runnable { poll() }
    private val timeoutTask = Runnable {
        diagnosing = false
        log.add("RACP: no response in ${RACP_TIMEOUT_MS / 1000}s, giving up on this round")
        busy = false
        wakeLock.release()
        scheduleNext(gotNew = false)
    }

    fun start() {
        scheduler.cancel(pollTask)
        scheduler.post(pollTask)
    }

    fun stop() {
        scheduler.cancel(pollTask)
        scheduler.cancel(timeoutTask)
        busy = false
        wakeLock.release()
    }

    /** Fetch new records right now. */
    fun pollNow() = scheduler.post { poll() }

    /** Diagnostics in progress: count all records, then report all (no offset filter). */
    private var diagnosing = false

    /**
     * Debug: ask the sensor how many records it holds (`04 01`), then for all of them (`01 01`)
     * — both read-only report requests, like the normal poll. Records that arrive are stored as
     * usual. Ignores the warm-up rule (that's the point: does the sensor hold anything?).
     */
    /** Debug: one plain "records ≥ [from]" request, outside the schedule (stored as usual). */
    fun diagnoseFrom(from: Int) = scheduler.post {
        val c = client() ?: return@post log.add("Diagnose: not connected (state must be Ready)")
        if (busy) return@post log.add("Diagnose: a request is running — try again in a few seconds")
        busy = true
        received = 0
        lastPollStartedAt = scheduler.now()
        wakeLock.acquire(WAKE_LOCK_MAX_MS)
        scheduler.postDelayed(timeoutTask, RACP_TIMEOUT_MS)
        log.add("Diagnose ⇒ RACP: records ≥ $from: ${Racp.reportFrom(from).toHex()}")
        c.write(BleConstants.RECORD_ACCESS_CP, Racp.reportFrom(from), "RACP: records ≥ $from")
    }

    fun diagnose() = scheduler.post {
        val c = client() ?: return@post log.add("Diagnose: not connected (state must be Ready)")
        if (busy) return@post log.add("Diagnose: a request is running — try again in a few seconds")
        diagnosing = true
        busy = true
        received = 0
        lastPollStartedAt = scheduler.now()
        wakeLock.acquire(WAKE_LOCK_MAX_MS)
        scheduler.postDelayed(timeoutTask, RACP_TIMEOUT_MS)
        log.add("Diagnose ⇒ RACP: number of all stored records: 04 01")
        c.write(BleConstants.RECORD_ACCESS_CP, Racp.countAll(), "RACP: count all")
    }

    /** Forget the session's resume point (sensor switched). */
    fun reset() {
        lastKnownOffset = null
        lookupStartedAt = 0L
        deferred = false
        clearHole()
    }

    /** A new session started: drop the old resume point. */
    fun onNewSession() {
        lastKnownOffset = null
        clearHole()
    }

    private fun clearHole() {
        roundHole = null
        lastHole = null
        holeRetries = 0
    }

    /** Ask the database where this session's history ends (if we don't know yet); polling waits. */
    fun onSessionStart(s: SessionStart) {
        if (lastKnownOffset != null) return
        val lookup = storedOffsetLookup ?: return
        lookupStartedAt = scheduler.now()
        lookup(s.epochMillis) { offset ->
            scheduler.post {
                if (session.start != s || lookupStartedAt == 0L) return@post  // stale or timed out
                lookupStartedAt = 0L
                if (offset != null) seedLastOffset(s.epochMillis, offset)
                if (deferred) {
                    deferred = false
                    start()
                }
            }
        }
    }

    /** The newest offset already stored for [sessionStartMillis]; ignored for another session. */
    fun seedLastOffset(sessionStartMillis: Long, offset: Int) {
        if (session.start?.epochMillis != sessionStartMillis) return
        val known = lastKnownOffset
        if (known == null || offset > known) {
            log.debug("Resuming after stored offset $offset")
            lastKnownOffset = offset
        }
    }

    /**
     * The Linx app's F003 notification arrives every minute right after the sensor stores a
     * record and wakes the CPU — poll now instead of waiting for a timer frozen in deep sleep.
     * The wake lock was already taken on the binder thread.
     */
    fun onTick() {
        val skip = !isReady() || busy || scheduler.now() - lastPollStartedAt < TICK_MIN_GAP_MS || warmUpEndsAt() != null
        if (skip) {
            if (!busy) wakeLock.release()  // a running poll owns the lock otherwise
            return
        }
        log.debug("F003 tick → poll")
        poll()
    }

    /** Doze-safe watchdog (~5 min): reset a stuck round, poll if polling stalled. */
    fun onWatchdog() {
        wakeLock.acquire(WAKE_LOCK_MAX_MS)
        val now = scheduler.now()
        if (busy && now - lastPollStartedAt > RACP_TIMEOUT_MS) {
            log.add("Watchdog: RACP round stuck — resetting")
            scheduler.cancel(timeoutTask)
            busy = false
        }
        if (!busy && warmUpEndsAt() == null && now - lastPollStartedAt > WATCHDOG_STALE_MS) {
            log.add("Watchdog: no poll for ${(now - lastPollStartedAt) / 60_000} min — polling")
            return poll()  // poll owns the wake lock now
        }
        if (!busy) wakeLock.release()
    }

    /**
     * While a new session is in its warm-up (no record yet, less than [SensorPhase.WARM_UP_MS]
     * since the start) the sensor stores nothing — don't ask. Returns when the warm-up ends.
     */
    private fun warmUpEndsAt(): Long? {
        if (lastKnownOffset != null) return null
        val start = session.start ?: return null
        val end = start.epochMillis + SensorPhase.WARM_UP_MS
        return end.takeIf { scheduler.now() < it }
    }

    private fun poll() {
        // Watchdog: normally replaced by scheduleNext() when the RACP round ends.
        scheduler.cancel(pollTask)
        scheduler.postDelayed(pollTask, POLL_INTERVAL_MS)

        if (busy) return log.add("RACP: previous request still running, skipping")
        warmUpEndsAt()?.let { end ->
            // First request a few seconds after the warm-up hour, nothing before.
            scheduler.cancel(pollTask)
            scheduler.postDelayed(pollTask, end - scheduler.now() + POLL_SLACK_MS)
            if (warmUpLoggedFor != end) {
                warmUpLoggedFor = end
                log.add("Sensor warming up — first request at ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(end + POLL_SLACK_MS))}")
            }
            wakeLock.release()   // an F003 tick may have taken it
            return
        }
        if (lookupStartedAt != 0L) {
            if (scheduler.now() - lookupStartedAt < LOOKUP_TIMEOUT_MS) {
                log.debug("Poll deferred — waiting for stored history lookup")
                deferred = true
                return
            }
            log.add("Stored history lookup timed out — polling without it")
            lookupStartedAt = 0L
        }
        val c = client() ?: return
        if (!c.hasCharacteristic(BleConstants.RECORD_ACCESS_CP)) return log.add("RACP (0x2A52) not found")

        // Refresh sensor status (battery low, malfunction, …) alongside the data.
        c.read(BleConstants.CGM_STATUS)

        // Resume after the newest record we have; with no history, backfill a few hours.
        val from = Backfill.from(lastKnownOffset, session.currentOffset)
        val cmd = Racp.reportFrom(from)
        wakeLock.acquire(WAKE_LOCK_MAX_MS)
        lastPollStartedAt = scheduler.now()
        busy = true
        received = 0
        roundFrom = from
        roundHole = null
        scheduler.postDelayed(timeoutTask, RACP_TIMEOUT_MS)
        val label = "RACP: records ≥ $from"
        log.add("⇒ $label: ${cmd.toHex()}")
        c.write(BleConstants.RECORD_ACCESS_CP, cmd, label)
    }

    fun onRacpResponse(v: ByteArray) {
        log.add("RACP: ${Racp.describe(v)}")
        val count = Racp.count(v)
        if (count != null && diagnosing) {
            log.add("Diagnose: the sensor holds $count record(s) ⇒ RACP: report all: 01 01")
            scheduler.cancel(timeoutTask)
            scheduler.postDelayed(timeoutTask, RACP_TIMEOUT_MS)
            val c = client() ?: run { diagnosing = false; busy = false; wakeLock.release(); return }
            c.write(BleConstants.RECORD_ACCESS_CP, Racp.reportAll(), "RACP: report all")
            return
        }
        if (diagnosing && Racp.responseCode(v) != null) {
            diagnosing = false
            log.add("Diagnose: report all finished — ${received} record(s) received")
        }
        val code = Racp.responseCode(v) ?: return
        scheduler.cancel(timeoutTask)
        busy = false
        wakeLock.release()
        if (code == Racp.CODE_SUCCESS) log.add("RACP: received $received new record(s)")
        offlineSince?.let { since ->
            val min = (scheduler.now() - since) / 60_000
            log.add("Back online after $min min — $received reading(s) backfilled")
            offlineSince = null
        }
        scheduleNext(gotNew = received > 0)
        onRoundDone?.invoke()
    }

    /** The RACP write failed — typically 0xFE "procedure already in progress" (Linx app busy). Retry soon. */
    fun onRacpWriteFailed() {
        scheduler.cancel(timeoutTask)
        busy = false
        wakeLock.release()
        scheduler.cancel(pollTask)
        scheduler.postDelayed(pollTask, RACP_RETRY_MS)
    }

    fun onMeasurement(value: ByteArray) {
        val parsed = CgmParser.parseMeasurements(value)
        if (parsed.isEmpty()) return log.add("⇐ 2AA7: unparsed ${value.toHex()}")
        val bad = parsed.filter { !it.crcOk }
        if (bad.isNotEmpty()) {
            log.add("✗ 2AA7: ${bad.size} record(s) failed CRC, dropped")
            bad.forEach { noteHole(it.timeOffsetMin) }
        }
        val good = parsed.filter { it.crcOk }
        if (good.isEmpty()) return holdBeforeHole()
        // Only advance the resume point past records we actually hand on for storage —
        // dropped ones must be requested again by the next poll.
        val s = session.start ?: return log.add("✗ 2AA7: records before session start is known, dropped (will re-request)")
        val mac = sensorMac() ?: return log.add("✗ 2AA7: records without a selected sensor, dropped (will re-request)")
        received += good.size
        lastKnownOffset = maxOf(lastKnownOffset ?: -1, good.maxOf { it.timeOffsetMin })
        holdBeforeHole()
        recordSink?.invoke(s, mac, good)
    }

    /**
     * A record of this round failed its CRC. Records after it in the same answer are stored,
     * but the resume point must stay before it, or it would never be asked for again (a
     * permanent 1-min gap). Its offset comes from the broken bytes, so it is only trusted
     * inside what this round asked for; otherwise the whole round is asked for again
     * (records already stored are ignored by the database). A record that stays broken is
     * given up after [MAX_HOLE_RETRIES] tries so polling can't loop on it.
     */
    private fun noteHole(parsedOffset: Int) {
        val current = session.currentOffset
        val plausible = parsedOffset >= roundFrom && (current == null || parsedOffset <= current + 1)
        val hole = if (plausible) parsedOffset else roundFrom
        if (roundHole?.let { it <= hole } == true) return
        if (hole == lastHole) {
            if (holeRetries >= MAX_HOLE_RETRIES) {
                log.add("✗ 2AA7: record ≥ $hole still broken after $holeRetries retries — giving up (1-min gap)")
                return
            }
        } else {
            lastHole = hole
            holeRetries = 0
        }
        holeRetries++
        roundHole = hole
        log.add("2AA7: will ask again from offset $hole")
    }

    private fun holdBeforeHole() {
        val hole = roundHole ?: return
        val known = lastKnownOffset
        if (known == null || known >= hole) lastKnownOffset = hole - 1
    }

    /**
     * Records are stamped at session start + N minutes (a fixed second of each minute).
     * Poll a few seconds after the next one is due; retry sooner if nothing came.
     */
    private fun scheduleNext(gotNew: Boolean) {
        val start = session.start
        val latest = lastKnownOffset
        val delay = if (!gotNew && start != null && latest == null) {
            // New session past its warm-up, still no first record: once a minute is enough.
            POLL_INTERVAL_MS
        } else if (!gotNew || start == null || latest == null) {
            POLL_RETRY_EMPTY_MS
        } else {
            start.epochMillis + (latest + 1) * 60_000L + POLL_SLACK_MS - scheduler.now()
        }.coerceIn(POLL_MIN_MS, POLL_INTERVAL_MS)
        scheduler.cancel(pollTask)
        scheduler.postDelayed(pollTask, delay)
        log.debug("Next poll in ${delay / 1000}s")
    }

    companion object {
        /** Upper bound between polls; also the watchdog if a round never completes. */
        const val POLL_INTERVAL_MS = 60_000L
        /** Poll this long after a record is due (the CGM needs a moment to store it). */
        const val POLL_SLACK_MS = 5_000L
        /** Retry delay when a round brought nothing new. */
        const val POLL_RETRY_EMPTY_MS = 15_000L
        const val POLL_MIN_MS = 3_000L
        /** Safety cap on the per-poll wake lock. */
        const val WAKE_LOCK_MAX_MS = 15_000L
        /** Ignore an F003 tick if we polled less than this long ago. */
        const val TICK_MIN_GAP_MS = 20_000L
        /** Poll without the stored offset if the database hasn't answered by then. */
        const val LOOKUP_TIMEOUT_MS = 10_000L
        /** Watchdog polls if the last poll is older than this (normal cadence is 1/min). */
        const val WATCHDOG_STALE_MS = 150_000L
        const val RACP_RETRY_MS = 5_000L
        const val RACP_TIMEOUT_MS = 30_000L
        /** How often a record dropped for a bad CRC is asked for again. */
        const val MAX_HOLE_RETRIES = 3
    }
}
