package com.example.linxlogger.ui.theme

import androidx.compose.ui.graphics.Color

// "Muted Wine" — dark, pastel palette built around a muted burgundy (chosen 2026-12-04).
// The ongoing notification keeps the stronger #800020 (res/values/colors.xml).

/** Top app bar on every screen. */
val TitleBar = Color(0xFF5E1A2C)
val OnTitleBar = Color(0xFFF1E2E6)

val Background = Color(0xFF121013)
val SurfaceLow = Color(0xFF1B181C)      // bottom navigation
val Card = Color(0xFF252126)            // cards
val CardHigh = Color(0xFF2E2930)
val Outline = Color(0xFF6E6368)
val OutlineVariant = Color(0xFF403A41)  // grid lines, dividers

val TextPrimary = Color(0xFFE9E2E5)
val TextSecondary = Color(0xFFADA2A8)

/** Dusty mauve accent: buttons, links, chart line, selected tab. */
val Mauve = Color(0xFFD7B4C4)
val OnMauve = Color(0xFF36202B)
val MauveContainer = Color(0xFF3E2B34)  // selected-tab pill
val OnMauveContainer = Color(0xFFF1E2E6)

/** Pastel amber for "in progress" states (connecting, reconnecting). */
val Amber = Color(0xFFE3C9A0)
val OnAmber = Color(0xFF3A2A12)

/** Pastel coral for warnings, errors and Disconnect. */
val Coral = Color(0xFFE2A6A6)
val OnCoral = Color(0xFF3A1616)
val CoralContainer = Color(0xFF4A2426)
val OnCoralContainer = Color(0xFFF4D3D3)

/** Chart target range, drawn with low alpha: 3.9–7.8 stronger, 7.8–10.0 lighter. */
val TargetBand = Color(0xFFA9C4B0)

// Measurement card by glucose range (chosen 2026-12-04, six bands since 2026-12-05):
// pastel family mixed at 74 % over the card colour; > 13.0 is a deliberately alarming,
// saturated red ("B — Bright signal red"). Dark text on the pastels, white on the alarming
// red; stale / faulty readings use grey with light text.
val RangeVeryLow = Color(0xFF7F91B6)    // < 3.0      blue
val RangeLow = Color(0xFF77A5A1)        // 3.0–3.9    turquoise
val RangeInRange = Color(0xFF669664)    // 3.9–7.8    green
val RangeUpper = Color(0xFFB5A671)      // 7.8–10     yellow
val RangeHigh = Color(0xFFB57B7C)       // 10–13      red
val RangeVeryHigh = Color(0xFFE0353F)   // > 13       alarming red
val RangeStale = Color(0xFF736C74)      // old or unreliable reading
val OnRange = Color(0xFF1E1A1C)
val OnRangeAlarming = Color(0xFFFFFFFF)
val OnStale = Color(0xFFF4EEF0)

// Chart line by glucose range: the same hues as the card, at full strength (the base colours
// the card tints were mixed from) so a thin line stays visible on the dark chart.
val LineVeryLow = Color(0xFF9EB8E8)    // blue
val LineLow = Color(0xFF94D3CC)        // turquoise
val LineInRange = Color(0xFF7DBF7A)    // green
val LineUpper = Color(0xFFE8D58C)      // yellow
val LineHigh = Color(0xFFE89A9A)       // red
val LineVeryHigh = Color(0xFFFF4D55)   // alarming red

// Variability tab: CV traffic light (green < 36 % · yellow 36–40 % · red > 40 %), 2026-12-06.
// Glucose forecast on the chart (design B, 2026-12-24): dashed line + widening band, neutral so it
// never reads as one of the range colours.
val ForecastLine = Color(0xFFE9E2E5)
val ForecastBand = Color(0x2EADA2A8)   // TextSecondary at 18 %

val CvGood = Color(0xFF7DBF7A)
val CvBorderline = Color(0xFFE8D58C)
val CvHigh = Color(0xFFF0646C)

// AGP tab (2026-12-06): percentile bands in the app's blue, the five consensus TIR bands.
val AgpMedian = Color(0xFF9EB8E8)
val AgpBand = Color(0xFF6F8BC4)
val TirVeryHigh = Color(0xFFFF8A5C)   // orange
val TirHigh = Color(0xFFE8D58C)       // yellow
val TirInRange = Color(0xFF7DBF7A)    // green
val TirLow = Color(0xFFF0646C)        // red
val TirVeryLow = Color(0xFFB0303F)    // dark red
// 15-min change on the glucose card (plan B4, 2026-12-06): number in the card's text colour,
// colour only on the small bar.
val ChangeStable = Color(0xFF7DBF7A)     // green
val ChangeChanging = Color(0xFFE8D58C)   // yellow
val ChangeFast = Color(0xFFFF8A5C)       // orange
val ChangeVeryFast = Color(0xFFF0646C)   // red
// Change bar (value card + notification, 2026-12-17): design D look (green→red gradient, black level + pointer,
// white zero line) on the design E stretched-middle scale (stats/ChangeBarScale).
// Design G1 (user 2026-12-17, canvas "G colours"): square bar, 1 dp white border, no pointer; softer mint → brick red.
val ChangeBarGreen = Color(0xFFA8D8A2)
val ChangeBarRed = Color(0xFFC2454E)
val ChangeBarBorder = Color(0xFFFFFFFF)
val ChangeLevel = Color(0xFF000000)
val ChangeZeroLine = Color(0xFFFFFFFF)
// Small ticks at the band limits on the stretched bar (design E, 2026-12-17; app and notification).
val ChangeTick = Color(0x731E1A1C)
val NightZone = Color(0xFF8F9BEA)
val MealZone = Color(0xFFE3C9A0)
