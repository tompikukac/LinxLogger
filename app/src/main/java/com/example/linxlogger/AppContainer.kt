package com.example.linxlogger

import android.content.Context
import com.example.linxlogger.alarm.AlarmNotifier
import com.example.linxlogger.alarm.AlarmSettingsStore
import com.example.linxlogger.alarm.GlucoseAlarms
import com.example.linxlogger.ble.BleManager
import com.example.linxlogger.data.AppDatabase
import com.example.linxlogger.device.DeviceStore
import com.example.linxlogger.flavor.Flavor
import com.example.linxlogger.upload.UploadRepository
import com.example.linxlogger.upload.UploadStore
import com.example.linxlogger.watch.WatchSync
import kotlinx.coroutines.flow.map

/**
 * The one place that builds the app's long-lived objects (M14 step 4, small manual DI).
 * Held by [LinxApp]; everything else gets its dependencies through constructors or via
 * [Context.container] (Android entry points: activities, services, receivers, workers).
 * All lazy: a receiver or worker in a fresh process only builds what it uses.
 */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    val database: AppDatabase by lazy { AppDatabase.get(appContext) }
    /** M22: meal responses, kept beyond the 90 days of raw readings. */
    val meals: com.example.linxlogger.data.meals.MealsDatabase by lazy { com.example.linxlogger.data.meals.MealsDatabase.get(appContext) }
    val mealJob: com.example.linxlogger.data.meals.MealResponseJob by lazy {
        com.example.linxlogger.data.meals.MealResponseJob(database.noteDao(), database.retentionDao(), meals.dao())
    }
    val deviceStore: DeviceStore by lazy { DeviceStore(appContext) }
    val uploadStore: UploadStore by lazy { UploadStore(appContext) }
    val alarmSettingsStore: AlarmSettingsStore by lazy { AlarmSettingsStore(appContext) }

    /** M10b: upload settings, status and actions. */
    val upload: UploadRepository by lazy { UploadRepository(appContext, uploadStore, database.readingDao(), deviceStore.pausedSince.map { it != null }, database.noteDao()) }
    val notes: com.example.linxlogger.notes.NotesRepository by lazy {
        com.example.linxlogger.notes.NotesRepository(database.noteDao(), database.readingDao()) { upload.onNotesChanged() }
    }

    /** Process-wide owner of the sensor connection. */
    val controller: SensorController by lazy {
        SensorController(
            ble = BleManager(appContext),
            deviceStore = deviceStore,
            scanner = Flavor.devices(appContext),
            database = database,
            upload = upload,
        )
    }

    /** M11: low/high alarms; started and stopped with the foreground service. */
    val alarms: GlucoseAlarms by lazy {
        GlucoseAlarms(alarmSettingsStore, AlarmNotifier(appContext), { controller }) { watch }
    }

    /** M20a: pushes the glucose text to the watch complication; started with the foreground service. */
    val watch: WatchSync by lazy { WatchSync(appContext) { controller } }
}

/** The app's [AppContainer], from any context. */
val Context.container: AppContainer get() = (applicationContext as LinxApp).container
