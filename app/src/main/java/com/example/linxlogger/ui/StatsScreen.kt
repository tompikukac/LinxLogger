package com.example.linxlogger.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/** The sub-pages of the Stats tab, in order. */
enum class StatsPage(val label: String) { AGP("AGP"), TIR("TIR"), VARIABILITY("Variability"), GMI("GMI") }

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
        TabRow(
            selectedTabIndex = pager.currentPage,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            pages.forEachIndexed { i, p ->
                Tab(
                    selected = pager.currentPage == i,
                    onClick = { scope.launch { pager.animateScrollToPage(i) } },
                    text = { Text(p.label) },
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 0) { i ->
            content(pages[i])
        }
    }
}
