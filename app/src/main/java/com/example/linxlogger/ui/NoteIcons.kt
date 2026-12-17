package com.example.linxlogger.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.example.linxlogger.notes.NoteCategory

/**
 * Note category icons (sketch Cat1, 2026-12-17): own line drawings on a 24 × 24 grid — a drop (BG check), fork and
 * knife (Meal), a runner (Exercise), a wine glass (Alcohol), the sensor disc (Sensor), three dots (Other). Drawn in
 * black; tinted where used (chips, list rows, chart markers).
 */
object NoteIcons {
    private fun icon(name: String, strokes: List<String>, fills: List<String> = emptyList()): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (d in strokes) addPath(PathParser().parsePathString(d).toNodes(), stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            for (d in fills) addPath(PathParser().parsePathString(d).toNodes(), fill = SolidColor(Color.Black))
        }.build()

    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx + r},${cy}A$r,$r 0 1 1 ${cx - r},${cy}A$r,$r 0 1 1 ${cx + r},${cy}Z"

    private val bgCheck = icon("bg_check", listOf("M12,3C15,7.5 17,10.3 17,13A5,5 0 0 1 7,13C7,10.3 9,7.5 12,3Z", "M10,14.5A2,2 0 0 0 12,16.5"))
    private val meal = icon("meal", listOf("M7,3V11", "M5,3V8A2,2 0 0 0 9,8V3", "M7,11V21", "M16,3C14,4 13.5,7 13.5,10H16V21"))
    private val exercise = icon("exercise", listOf("M8,21L11,15L14,17V21", "M11,15L12,10L16,13L19,13", "M12,10L8,11L6,14"),
        listOf(circle(14f, 4.5f, 1.8f)))
    private val alcohol = icon("alcohol", listOf("M7,3H17L16,9A4,4 0 0 1 8,9Z", "M12,13V20", "M8.5,20.5H15.5"))
    private val sensor = icon("sensor", listOf(circle(12f, 12f, 7.5f)), listOf(circle(12f, 12f, 2.2f)))
    private val other = icon("other", emptyList(), listOf(circle(6f, 12f, 1.8f), circle(12f, 12f, 1.8f), circle(18f, 12f, 1.8f)))
    /** A note without a category on the chart: a small page (three lines). */
    val plain = icon("note", listOf("M7,8H17", "M7,12H17", "M7,16H13"))

    fun of(c: NoteCategory): ImageVector = when (c) {
        NoteCategory.BG_CHECK -> bgCheck
        NoteCategory.MEAL -> meal
        NoteCategory.EXERCISE -> exercise
        NoteCategory.ALCOHOL -> alcohol
        NoteCategory.SENSOR -> sensor
        NoteCategory.OTHER -> other
    }
}
