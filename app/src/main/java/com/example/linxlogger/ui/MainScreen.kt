package com.example.linxlogger.ui

import com.example.linxlogger.container

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.painterResource
import com.example.linxlogger.MainViewModel
import com.example.linxlogger.R
import androidx.lifecycle.repeatOnLifecycle
import com.example.linxlogger.ui.theme.OnTitleBar
import com.example.linxlogger.ui.theme.TitleBar

/** Bottom tabs. Settings is no tab since 2026-12-17 (user): a gear at the top right opens it as its own page. Notes = second tab (2026-12-17). */
private enum class Tab(val label: String) { GLUCOSE("Glucose"), NOTES("Notes"), STATS("Stats") }

/** App shell: bottom navigation with Glucose (default) · Stats (sub-tabs AGP · TIR · Variability · GMI) · Settings (sensor + event log inside). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit
) {
    // One state per tab (M15 item 17); the Glucose state also drives the top-bar colour.
    val glucose by viewModel.glucoseUi.collectAsState()
    val stats by viewModel.statsUi.collectAsState()
    val summaries by viewModel.summary.collectAsState()
    val foods by viewModel.foods.collectAsState()
    val settings by viewModel.settingsUi.collectAsState()
    val log by viewModel.log.collectAsState()
    val device by viewModel.device.collectAsState()
    val showPicker by viewModel.showPicker.collectAsState()
    val candidates by viewModel.candidates.collectAsState()
    val scanning by viewModel.scanning.collectAsState()
    val powerStatus = rememberPowerStatus()
    val watchConnected by viewModel.watchConnected.collectAsState()
    val notes by viewModel.notes.collectAsState()
    // The note window: open with a draft (chart "+", a note, or "New note"); a delete offers Undo.
    var noteDraft by remember { mutableStateOf<NoteDraft?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val alarmPermissions = rememberAlarmPermissions { ctx ->
        val app = ctx.container
        AlarmPermissions(app.alarms.canNotify(), app.alarms.canUseFullScreen())
    }
    // Current measurement colour: value card and top bar (all tabs) share it.
    val measurement = rememberMeasurementStyle(glucose.readings, glucose.session)

    var tab by rememberSaveable { mutableStateOf(Tab.GLUCOSE) }
    // Chart range button (2 / 8 / 24 h), kept while switching tabs.
    var chartHours by rememberSaveable { mutableIntStateOf(24) }
    // Variability tab: period and trend length, kept while switching tabs.
    var cvPeriod by rememberSaveable { mutableIntStateOf(14) }
    var cvTrend by rememberSaveable { mutableIntStateOf(30) }
    var gmiPeriod by rememberSaveable { mutableIntStateOf(14) }  // same start as AGP/Variability
    var agpPeriod by rememberSaveable { mutableIntStateOf(14) }
    var tirPeriod by rememberSaveable { mutableIntStateOf(14) }
    var summaryPeriod by rememberSaveable { mutableIntStateOf(com.example.linxlogger.stats.Summary.DEFAULT_DAYS) }
    // Visible chart window (range button or pinched / dragged), shared by the normal and the full-screen chart
    // so the zoom survives switching (2026-12-24); saveable, because a turn of the phone recreates the activity.
    var chartViewport by rememberSaveable(stateSaver = ChartViewportSaver) { mutableStateOf(ChartViewport.preset(chartHours)) }
    // Moved back past the 14 days in memory: once the chart has stopped moving for a moment, load the readings there
    // (the drawn window, forecast strip included; 2026-12-30).
    LaunchedEffect(chartViewport) {
        kotlinx.coroutines.delay(250)
        val now = System.currentTimeMillis()
        viewModel.showChartWindow(chartViewport.start(now), chartViewport.end(now) + chartViewport.aheadMs)
    }
    // Full-screen chart (design C), opened from the chart card.
    var chartFullScreen by rememberSaveable { mutableStateOf(false) }
    // Landscape: side rail instead of title bar + bottom tabs (design A, 2026-12-24).
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Stats sub-page, kept while switching tabs.
    var statsPage by rememberSaveable { mutableStateOf(StatsPage.SUMMARY) }
    // M22: the summary is computed when its page is shown (and again after 5 min).
    LaunchedEffect(tab, statsPage, summaryPeriod) {
        if (tab == Tab.STATS && statsPage == StatsPage.SUMMARY) viewModel.loadSummary(summaryPeriod)
        if (tab == Tab.STATS && (statsPage == StatsPage.SUMMARY || statsPage == StatsPage.FOODS)) viewModel.refreshMeals()
    }
    // Settings → Event log: full screen with a back arrow.
    var showLog by rememberSaveable { mutableStateOf(false) }
    // Settings sub-page (option B): full screen with a back arrow, null = the Settings menu.
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // Settings page (gear at the top right), over the current tab; Back returns to that tab.
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // Settings page of this build only (mock build: "Mock data", M19).
    var flavorPage by rememberSaveable { mutableStateOf(false) }

    // M17: while paused and the app is on screen, check every 30 s whether the Linx app has
    // connected a new sensor (resumes by itself; nothing runs while the app is closed).
    val paused = settings.pausedSince != null
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(paused) {
        if (!paused) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                viewModel.checkResume()
                kotlinx.coroutines.delay(30_000)
            }
        }
    }

    // Turning the phone sideways on the Glucose tab opens the full-screen chart; turning it back closes it
    // again if the turn opened it (user, 2026-12-24). Only from the main Glucose view: not over Settings,
    // the event log, the picker or an open note, and only with readings to show. Saveable: the activity is recreated on a turn.
    var wasLandscape by rememberSaveable { mutableStateOf(landscape) }
    var fullScreenByTurn by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(landscape) {
        val onGlucoseMain = tab == Tab.GLUCOSE && !showPicker && !showLog && !flavorPage &&
            settingsPage == null && !showSettings && noteDraft == null && glucose.readings.isNotEmpty()
        if (landscape && !wasLandscape && onGlucoseMain && !chartFullScreen) {
            chartFullScreen = true
            fullScreenByTurn = true
        } else if (!landscape && wasLandscape && fullScreenByTurn) {
            chartFullScreen = false
            fullScreenByTurn = false
        }
        wasLandscape = landscape
    }

    if (showPicker) {
        DevicePickerScreen(
            candidates = candidates,
            scanning = scanning,
            current = device,
            onSelect = viewModel::selectDevice,
            onRescan = viewModel::rescan,
            onClose = viewModel::closePicker,
        )
        return
    }

    if (showLog) {
        EventLogScreen(
            log = log, onBack = { showLog = false }, measurement = measurement,
            onRefresh = viewModel::refreshNow.takeIf { glucose.state is com.example.linxlogger.ble.BleState.Ready },
        )
        return
    }

    if (flavorPage) {
        com.example.linxlogger.flavor.FlavorSettingsPage(measurement, onBack = { flavorPage = false })
        return
    }

    settingsPage?.let { page ->
        SettingsSubPage(page.label, measurement, onBack = { settingsPage = null }) {
            when (page) {
                SettingsPage.ALARMS -> AlarmCard(settings.alarmSettings, alarmPermissions, viewModel::setAlarmRule) { viewModel.testAlarm() }
                SettingsPage.WATCH -> WatchAlertsCard(settings.alarmSettings, watchConnected, viewModel::setAlarmRule) { viewModel.testWatchAlert() }
                SettingsPage.SERVER -> UploadCard(settings.sync, viewModel::saveUpload, viewModel::disableUpload, viewModel::testUpload, viewModel::uploadNow)
                SettingsPage.POWER -> PowerCard(powerStatus)
                SettingsPage.PAUSE -> PauseCard(settings.pauseAfterDays, settings.pausedSince, viewModel::setPauseAfterDays)
                SettingsPage.STORAGE -> StorageCard(settings.storage)
            }
        }
        return
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        Scaffold(
            topBar = {
                LinxTopBar(
                    title = "Settings",
                    navigationIcon = {
                        IconButton(onClick = { showSettings = false }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    containerColor = measurement.container ?: TitleBar,
                    contentColor = measurement.content ?: OnTitleBar,
                )
            },
        ) { padding ->
            SettingsScreen(
                sensor = {
                    SensorSection(
                        ui = settings,
                        onConnect = onConnectClick,
                        onDisconnect = onDisconnectClick,
                        onChangeSensor = viewModel::openPicker,
                        onOpenLog = { showLog = true },
                    )
                },
                ui = settings,
                powerStatus = powerStatus,
                alarmPermissions = alarmPermissions,
                onOpen = { settingsPage = it },
                modifier = Modifier.fillMaxSize().padding(padding),
                extraRows = { com.example.linxlogger.flavor.FlavorSettingsRows(onOpen = { flavorPage = true }) },
            )
        }
        return
    }

    noteDraft?.let { draft -> key(draft) {
        NoteSheet(
            draft = draft,
            glucoseAt = viewModel::glucoseAt,
            onSave = { id, t, text, cat, bg -> viewModel.saveNote(id, t, text, cat, bg); noteDraft = null },
            onDelete = { id ->
                noteDraft = null
                scope.launch {
                    val copy = viewModel.deleteNote(id) ?: return@launch
                    val r = snackbar.showSnackbar("Note deleted", actionLabel = "Undo", duration = SnackbarDuration.Short)
                    if (r == SnackbarResult.ActionPerformed) viewModel.undoDelete(copy)
                }
            },
            onDismiss = { noteDraft = null },
        )
    } }

    if (chartFullScreen && tab == Tab.GLUCOSE) {
        FullScreenChart(
            glucose, chartHours, { chartHours = it }, chartViewport, { chartViewport = it }, notes,
            onAddNote = { t -> noteDraft = NoteDraft(null, t) },
            onEditNote = { row -> noteDraft = NoteDraft.of(row.note) },
            snackbar = snackbar,
            onClose = { chartFullScreen = false; fullScreenByTurn = false },
        )
        return
    }

    // Back from another tab returns to the glucose screen before leaving the app.
    BackHandler(enabled = tab != Tab.GLUCOSE) { tab = Tab.GLUCOSE }

    // Scrolling up pushes the title bar off the top, scrolling down brings it back (user, 2026-12-24).
    // A new tab or stats page starts with it shown, so the gear is never stuck out of reach.
    val barScroll = TopAppBarDefaults.enterAlwaysScrollBehavior()
    // Also on every turn: in landscape there is no bar (crash 2026-12-24, see below).
    LaunchedEffect(tab, statsPage, landscape) {
        barScroll.state.heightOffset = 0f
        barScroll.state.contentOffset = 0f
    }

    val tabIcon: @Composable (Tab) -> Unit = { t ->
        when (t) {
            Tab.GLUCOSE -> Icon(painterResource(R.drawable.ic_stat_glucose), contentDescription = null)
            Tab.NOTES -> Icon(painterResource(R.drawable.ic_nav_notes), contentDescription = null)
            Tab.STATS -> Icon(painterResource(R.drawable.ic_nav_stats), contentDescription = null)
        }
    }
    val settingsButton: @Composable () -> Unit = {
        // Red dot while Android may stop the app in the background (was on the Settings tab).
        IconButton(onClick = { showSettings = true }) {
            BadgedBox(badge = { if (!powerStatus.androidOk) Badge() }) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings")
            }
        }
    }

    Scaffold(
        // Portrait only. In landscape the bar is never measured, so its hide limit stays unset and scrolling
        // pushed heightOffset to e.g. −879 px; turning back drew the bar with a negative height and crashed
        // ("Size(1080 x -879) is out of range", 2026-12-24).
        modifier = if (landscape) Modifier else Modifier.nestedScroll(barScroll.nestedScrollConnection),
        // Landscape: the rail and the page handle the system bars themselves.
        contentWindowInsets = if (landscape) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        topBar = { if (!landscape) {
            LinxTopBar(
                title = when (tab) {
                    // "LinxLogger Mock" in the mock build (M19), so the two are never confused.
                    Tab.GLUCOSE -> androidx.compose.ui.res.stringResource(com.example.linxlogger.R.string.app_name)
                    Tab.NOTES -> "Notes"
                    Tab.STATS -> statsPage.label
                },
                actions = { settingsButton() },
                containerColor = measurement.container ?: TitleBar,
                contentColor = measurement.content ?: OnTitleBar,
                scrollBehavior = barScroll,
            )
        } },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = { if (tab == Tab.NOTES) NewNoteButton { noteDraft = NoteDraft(null, System.currentTimeMillis()) } },
        bottomBar = { if (!landscape) {
            NavigationBar {
                for (t in Tab.entries) {
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        label = { Text(t.label) },
                        icon = { tabIcon(t) }
                    )
                }
            }
        } }
    ) { padding ->
        val tabContent: @Composable (Modifier) -> Unit = { modifier -> when (tab) {
            Tab.GLUCOSE -> GlucoseScreen(
                glucose, measurement, chartHours, { chartHours = it }, chartViewport, { chartViewport = it }, modifier, notes,
                onAddNote = { t -> noteDraft = NoteDraft(null, t) },
                onEditNote = { row -> noteDraft = NoteDraft.of(row.note) },
                onFullScreen = { chartFullScreen = true },
            )
            Tab.NOTES -> NotesScreen(
                notes,
                onOpen = { row -> noteDraft = NoteDraft.of(row.note) },
                modifier = modifier,
            )
            Tab.STATS -> StatsScreen(statsPage, { statsPage = it }, { page ->
                val m = Modifier.fillMaxSize()
                when (page) {
                    StatsPage.VARIABILITY -> VariabilityScreen(stats.variability, cvPeriod, { cvPeriod = it }, cvTrend, { cvTrend = it }, m)
                    StatsPage.GMI -> GmiScreen(stats.variability, gmiPeriod, { gmiPeriod = it }, m)
                    StatsPage.AGP -> AgpScreen(stats.agp, agpPeriod, { agpPeriod = it }, m)
                    StatsPage.TIR -> TirScreen(stats.tir, tirPeriod, { tirPeriod = it }, m)
                    StatsPage.FOODS -> FoodsScreen(foods, m)
                    StatsPage.SUMMARY -> SummaryScreen(summaries[summaryPeriod], summaryPeriod, m) { summaryPeriod = it }
                }
            }, modifier)
        } }
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                LandscapeRail(
                    tab = tab,
                    onTab = { tab = it },
                    tabIcon = tabIcon,
                    settingsButton = settingsButton,
                    container = measurement.container ?: TitleBar,
                    content = measurement.content ?: OnTitleBar,
                )
                tabContent(
                    Modifier.weight(1f).fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                )
            }
        } else {
            tabContent(Modifier.fillMaxSize().padding(padding))
        }
    }
}

/**
 * Landscape navigation (design A, 2026-12-24): the three tabs in a rail on the left, in the title bar's range
 * colour, the gear at its bottom; no title bar or bottom tabs, so the page gets the full height.
 */
@Composable
private fun LandscapeRail(
    tab: Tab,
    onTab: (Tab) -> Unit,
    tabIcon: @Composable (Tab) -> Unit,
    settingsButton: @Composable () -> Unit,
    container: androidx.compose.ui.graphics.Color,
    content: androidx.compose.ui.graphics.Color,
) {
    val rail by androidx.compose.animation.animateColorAsState(container, androidx.compose.animation.core.tween(600), label = "rail")
    val onRail by androidx.compose.animation.animateColorAsState(content, androidx.compose.animation.core.tween(600), label = "onRail")
    // The status bar is over the dark page in landscape: light icons.
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
    }
    NavigationRail(containerColor = rail, contentColor = onRail) {
        Spacer(Modifier.height(8.dp))
        for (t in Tab.entries) {
            NavigationRailItem(
                selected = tab == t,
                onClick = { onTab(t) },
                icon = { tabIcon(t) },
                label = { Text(t.label) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = onRail,
                    selectedTextColor = onRail,
                    unselectedIconColor = onRail.copy(alpha = 0.72f),
                    unselectedTextColor = onRail.copy(alpha = 0.72f),
                    indicatorColor = onRail.copy(alpha = 0.16f),
                ),
            )
        }
        Spacer(Modifier.weight(1f))
        settingsButton()
        Spacer(Modifier.height(8.dp))
    }
}

/** Saves a [ChartViewport] as (span, end or −1 for live). */
private val ChartViewportSaver = androidx.compose.runtime.saveable.listSaver<ChartViewport, Long>(
    save = { listOf(it.spanMs, it.endMs ?: -1L) },
    restore = { ChartViewport(it[0], it[1].takeIf { end -> end >= 0 }) },
)
