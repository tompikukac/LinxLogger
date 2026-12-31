package com.example.linxlogger.ui

import com.example.linxlogger.StorageStats
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.IdlePolicy
import com.example.linxlogger.stats.AgpResult
import com.example.linxlogger.stats.GlucoseAverages
import com.example.linxlogger.stats.TirPeriod
import com.example.linxlogger.stats.VariabilityData
import com.example.linxlogger.upload.SyncStatus

/*
 * One immutable state object per tab (M15 item 17), built in MainViewModel from the controller's
 * flows. Screens take their state + callbacks instead of a dozen separate values, and previews
 * can build a state with sample data.
 */

/** Glucose tab: value card, readings chart/list, averages, time in range, server line. */
data class GlucoseUiState(
    val state: BleState = BleState.Disconnected,
    val readings: List<GlucoseReading> = emptyList(),
    val session: SessionInfo? = null,
    val storedCount: Int = 0,
    val sync: SyncStatus = SyncStatus(),
    val averages: GlucoseAverages = GlucoseAverages(),
    /** 14 days of (epoch ms, mmol/L) for the 7 d / 14 d chart; loaded only while shown. */
    val chartHistory: List<Pair<Long, Double>> = emptyList(),
    /** M17: monitoring paused, no sensor since this time (null = not paused). */
    val pausedSince: Long? = null,
    /** Readings beyond the 14 days, for the part of the past the chart shows (2026-12-30); null = none loaded. */
    val chartArchive: ChartArchive? = null,
    /** Oldest stored reading: how far back the chart can be moved; null = unknown (then 14 days). */
    val oldestReadingMs: Long? = null,
)

/** Stats tab: AGP, TIR, Variability and GMI pages. */
data class StatsUiState(
    val variability: VariabilityData = VariabilityData(),
    val agp: Map<Int, AgpResult>? = null,
    val tir: Map<Int, TirPeriod>? = null,
)

/** Settings tab: sensor section + menu summaries. */
data class SettingsUiState(
    val state: BleState = BleState.Disconnected,
    val device: CgmDevice? = null,
    val session: SessionInfo? = null,
    val storage: StorageStats = StorageStats(0, 0),
    val sync: SyncStatus = SyncStatus(),
    val alarmSettings: AlarmSettings? = null,
    val lastReadingMillis: Long? = null,
    /** Lines in the event log (shown on its row). */
    val logCount: Int = 0,
    /** M17: paused since (null = not paused) and the days without a sensor before pausing. */
    val pausedSince: Long? = null,
    val pauseAfterDays: Int = IdlePolicy.DEFAULT_DAYS,
)

/** M22 Stats › Summary for one period: the numbers, the rule-based findings and the text for "Analyse with Claude". */
data class SummaryUiState(
    val days: Int,
    val computedAtMs: Long,
    val data: com.example.linxlogger.stats.SummaryData,
    val findings: List<com.example.linxlogger.stats.Finding>,
    val shareText: String,
)
