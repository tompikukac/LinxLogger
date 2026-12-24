package com.example.linxlogger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Small segmented buttons (chart range 2/8/24 h, variability periods); [selected] null = none highlighted. */
@Composable
fun <T> SegmentedChoice(options: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit) =
    SegmentedChoice(options, selected, label, 10.dp, onSelect)

/** As above with narrower choices: [itemPadding] left/right (the chart's range buttons, which share a row). */
@Composable
fun <T> SegmentedChoice(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    itemPadding: androidx.compose.ui.unit.Dp,
    onSelect: (T) -> Unit,
) {
    // Narrow form: each choice only as wide as its text (Material's 48 dp minimum made the chart's five range
    // buttons ~250 dp, too wide next to list + share + full screen, 2026-12-24); taller instead, so a choice
    // is still ~40 × 32 dp to tap.
    val narrow = itemPadding < 10.dp
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides if (narrow) 0.dp else 48.dp) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (o in options) {
                val isSelected = o == selected
                Surface(
                    onClick = { onSelect(o) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                ) {
                    Text(
                        label(o),
                        Modifier.padding(horizontal = itemPadding, vertical = if (narrow) 8.dp else 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
}
