package com.example.linxlogger.mock

import android.content.Context
import com.example.linxlogger.ble.android.AndroidScheduler

/** The process-wide simulated sensor of the mock build, on the main thread. */
object MockRuntime {
    @Volatile private var instance: MockCgm? = null

    fun cgm(context: Context): MockCgm = instance ?: synchronized(this) {
        instance ?: MockCgm(AndroidScheduler(), PrefsMockStore(context.applicationContext)).also { instance = it }
    }
}

/** Keeps the running scenario across process restarts (the clock does the rest). */
private class PrefsMockStore(context: Context) : MockStore {
    private val prefs = context.getSharedPreferences("mock_sensor", Context.MODE_PRIVATE)

    override fun load(): MockSession? {
        if (!prefs.contains("start")) return null
        val scenario = runCatching { Scenario.valueOf(prefs.getString("scenario", "")!!) }.getOrNull() ?: return null
        return MockSession(
            scenario = scenario,
            seed = prefs.getInt("seed", 1),
            speed = prefs.getInt("speed", 60),
            sensorIndex = prefs.getInt("sensor", 1),
            startMillis = prefs.getLong("start", 0),
            runTimeHours = prefs.getInt("runTime", ScenarioEngine.RUN_TIME_HOURS),
            replayFrom = prefs.getInt("replayFrom", 0),
            startedAt = prefs.getLong("startedAt", 0),
            stopAt = prefs.getInt("stopAt", -1).takeIf { it >= 0 },
        )
    }

    override fun save(session: MockSession) {
        prefs.edit()
            .putString("scenario", session.scenario.name)
            .putInt("seed", session.seed)
            .putInt("speed", session.speed)
            .putInt("sensor", session.sensorIndex)
            .putLong("start", session.startMillis)
            .putInt("runTime", session.runTimeHours)
            .putInt("replayFrom", session.replayFrom)
            .putLong("startedAt", session.startedAt)
            .putInt("stopAt", session.stopAt ?: -1)
            .apply()
    }
}
