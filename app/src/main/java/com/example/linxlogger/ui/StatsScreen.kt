package com.example.linxlogger.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/** The sub-pages of the Stats tab, in order. */
/** Summary first (M22, 2026-12-30): the overview, then the detailed pages. */
enum class StatsPage(val label: String) { SUMMARY("Összegzés"), FOODS("Ételek"), AGP("AGP"), TIR("TIR"), VARIABILITY("Variability"), GMI("GMI") }

/**
 * Stats tab (2026-12-06, layout A): sub-tabs AGP · TIR · Variability · GMI under the title bar (AGP first since 2026-12-06); tap a
 * sub-tab or swipe sideways between the pages. [page] is kept by the caller across tab switches.
 */
@Composable
fun StatsScreen(
    page: StatsPage,
    onPage: (StatsPage) -> Unit,
    content: @Composable (StatsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pages = StatsPage.entries
    val pager = rememberPagerState(initialPage = page.ordinal) { pages.size }
    val scope = rememberCoroutineScope()
    // Report swipes back to the caller (title bar + remembered page).
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect { onPage(pages[it]) }
    }
    Column(modifier) {
        // Six pages since M22 (2026-12-31): scrollable, so every label keeps its width.
        ScrollableTabRow(
            selectedTabIndex = pager.currentPage,
            containerColor = MaterialTheme.colorScheme.background,
            edgePadding = 0.dp,
        ) {
            pages.forEachIndexed { i, p ->
                // Own content (no 16 dp side padding) and one line, so "Variability" fits at large
                // font sizes too; above 1.3× the label stops growing (4 tabs share the width).
                Tab(
                    selected = pager.currentPage == i,
                    onClick = { scope.launch { pager.animateScrollToPage(i) } },
                    modifier = Modifier.height(48.dp).padding(horizontal = 14.dp),
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    val fs = LocalDensity.current.fontScale
                    val size = MaterialTheme.typography.titleSmall.fontSize * (minOf(fs, 1.3f) / fs)
                    Text(p.label, fontSize = size, maxLines = 1, softWrap = false,
                        style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 0) { i ->
            content(pages[i])
        }
    }
}
