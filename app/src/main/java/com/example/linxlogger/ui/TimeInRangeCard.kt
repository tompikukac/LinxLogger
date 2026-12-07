package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.example.linxlogger.stats.GlucoseAverages
import com.example.linxlogger.stats.TimeInRange
import com.example.linxlogger.stats.TirLayout
import com.example.linxlogger.ui.theme.RangeHigh
import com.example.linxlogger.ui.theme.RangeInRange
import com.example.linxlogger.ui.theme.RangeLow
import com.example.linxlogger.ui.theme.RangeUpper
import com.example.linxlogger.ui.theme.TargetBand
import java.util.Locale
import kotlin.math.roundToInt

private const val BAR_H = 92f       // dp
private const val BAR_W = 26f
private const val LABEL_GAP = 15f   // min distance between label centres
private const val MIN_SEGMENT = 5f
private const val LEFT_W = 116f     // name + range column
private const val MAX_SCALE = 1.3f  // largest font scale the fixed layout fits

private data class Band(val name: String, val range: String, val color: Color)

private val BANDS = listOf(   // top → bottom, like a glucose axis
    Band("high", "> 10.0", RangeHigh),
    Band("mid-high", "7.8–10.0", RangeUpper),
    Band("mid", "3.9–7.8", RangeInRange),
    Band("low", "< 3.9", RangeLow),
)

/** Percent text: whole numbers, one decimal below 10 % (0.6 %, 5.5 %, 78 %). */
private fun pct(f: Double): String {
    val p = f * 100
    return if (p > 0 && p < 9.95) String.format(Locale.US, "%.1f %%", p) else "${p.roundToInt()} %"
}

/**
 * Vertical time-in-range bar for the last 24 h (layout chosen 2026-12-06): four bands,
 * name + range on the left and % on the right, each level with its segment; a bracket on the
 * right sums mid + mid-high = in range 3.9–10.0.
 */
@Composable
fun TimeInRangeCard(averages: GlucoseAverages) {
    val tir = averages.timeInRange
    // The layout is drawn at fixed positions: it grows with the font size up to 1.3× (more would
    // not fit the width), and larger system fonts are capped at 1.3× inside this card.
    val density = LocalDensity.current
    val fs = density.fontScale.coerceIn(1f, MAX_SCALE)
    CompositionLocalProvider(LocalDensity provides Density(density.density, fs)) { TirCardBody(tir, averages, fs) }
}

@Composable
private fun TirCardBody(tir: TimeInRange?, averages: GlucoseAverages, s: Float) {
    val barH = BAR_H * s
    val gapH = LABEL_GAP * s
    val leftW = LEFT_W * s
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Time in range · last 24 h", style = MaterialTheme.typography.labelLarge)
            if (tir == null) {
                Text(
                    if (averages.computed) "not enough data yet" else "…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                return@Column
            }
            val fractions = listOf(tir.high, tir.midHigh, tir.mid, tir.low)
            val segs = TirLayout.segments(fractions, barH, MIN_SEGMENT * s)
            val tops = segs.runningFold(0f) { a, h -> a + h }
            val mids = segs.indices.map { tops[it] + segs[it] / 2 }
            val labelY = TirLayout.spread(mids, gapH, barH)
            val secondary = MaterialTheme.colorScheme.onSurfaceVariant
            val faint = MaterialTheme.colorScheme.outline
            val onSurface = MaterialTheme.colorScheme.onSurface

            Box(Modifier.fillMaxWidth().height(barH.dp)) {
                // Left: name + range, right-aligned against the bar.
                for ((i, band) in BANDS.withIndex()) {
                    Row(
                        Modifier.width(leftW.dp).height(gapH.dp).offset(y = (labelY[i] - gapH / 2).dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(band.name, fontSize = 11.sp, color = faint, lineHeight = LABEL_GAP.sp, maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                        Text(band.range, fontSize = 11.sp, color = secondary, lineHeight = LABEL_GAP.sp, maxLines = 1)
                    }
                }
                // The bar.
                Canvas(Modifier.offset(x = (leftW + 10).dp).size(BAR_W.dp, barH.dp)) {
                    val r = 6.dp.toPx()
                    val clip = Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
                    }
                    clipPath(clip) {
                        var y = 0f
                        for ((i, h) in segs.withIndex()) {
                            val hp = h.dp.toPx()
                            if (hp > 0f) drawRect(BANDS[i].color, Offset(0f, y), Size(size.width, hp))
                            y += hp
                        }
                    }
                }
                // Right: percentages.
                val pctX = leftW + 10 + BAR_W + 10
                for ((i, band) in BANDS.withIndex()) {
                    Text(
                        pct(fractions[i]),
                        Modifier.offset(x = pctX.dp, y = (labelY[i] - gapH / 2).dp).width((48 * s).dp),
                        fontSize = if (band.name == "mid") 14.sp else 12.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = LABEL_GAP.sp,
                        color = onSurface,
                    )
                }
                // Bracket over mid-high + mid (= in range 3.9–10.0) and its sum.
                val bracketTop = tops[1]
                val bracketH = segs[1] + segs[2]
                val bx = pctX + 50 * s
                Canvas(Modifier.offset(x = bx.dp, y = bracketTop.dp).size(10.dp, bracketH.dp)) {
                    val w = 2.dp.toPx()
                    val path = Path().apply {
                        moveTo(0f, w / 2)
                        lineTo(size.width - w, w / 2)
                        lineTo(size.width - w, size.height - w / 2)
                        lineTo(0f, size.height - w / 2)
                    }
                    drawPath(path, onSurface, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                Column(Modifier.offset(x = (bx + 16).dp, y = (bracketTop + bracketH / 2 - 15 * s).dp)) {
                    Text(pct(tir.inRange), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 17.sp, color = onSurface)
                    Text("3.9–10.0", fontSize = 9.sp, lineHeight = 11.sp, color = TargetBand, textAlign = TextAlign.Start)
                }
            }
        }
    }
}
