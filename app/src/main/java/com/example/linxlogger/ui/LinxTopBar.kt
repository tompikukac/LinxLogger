package com.example.linxlogger.ui

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import com.example.linxlogger.R
import com.example.linxlogger.ui.theme.OnTitleBar
import com.example.linxlogger.ui.theme.TitleBar

/** Top bar with the notification's drop icon, shared by all screens. Burgundy by default; the main
 * screens pass the current measurement colour (see [MeasurementStyle]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinxTopBar(
    title: String,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    containerColor: Color = TitleBar,
    contentColor: Color = OnTitleBar,
    /** Scrolls the bar off the top with the content (main tabs, 2026-12-24); the status-bar strip stays. */
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    // Fade between range colours instead of jumping.
    val container by animateColorAsState(containerColor, tween(600), label = "topBar")
    val content by animateColorAsState(contentColor, tween(600), label = "topBarContent")

    // The bar extends under the status bar: dark clock/battery icons on light bar colours.
    val view = LocalView.current
    // Scrolled away, the dark page shows behind the status bar: light icons then.
    val barShown = (scrollBehavior?.state?.collapsedFraction ?: 0f) < 0.5f
    val darkIcons = barShown && contentColor.luminance() < 0.5f
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = darkIcons
        }
    }

    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(R.drawable.ic_stat_glucose), contentDescription = null, modifier = Modifier.size(22.dp))
                Text(title)
            }
        },
        navigationIcon = navigationIcon,
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = container,
            titleContentColor = content,
            navigationIconContentColor = content,
            actionIconContentColor = content,
            scrolledContainerColor = container,
        ),
        scrollBehavior = scrollBehavior,
    )
}
