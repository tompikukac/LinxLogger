package com.example.linxlogger.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Explanation at the bottom of a Stats page (M15 item 10, 2026-12-06): the one-line [headline]
 * always shows, the longer [body] is folded behind "What does this mean?" (tap the card).
 * Optional [icon] (e.g. the ⚠ of the GMI disclaimer) in [iconColor].
 */
@Composable
fun ExplainCard(headline: String, body: String, icon: String? = null, iconColor: Color = Color.Unspecified) {
    var open by rememberSaveable(headline) { mutableStateOf(false) }
    Card(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp).animateContentSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (icon != null) Text(icon, fontSize = 22.sp, color = iconColor)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(headline, style = MaterialTheme.typography.titleSmall)
                if (open) Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (open) "Show less" else "What does this mean?",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(if (open) " ▴" else " ▾", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
