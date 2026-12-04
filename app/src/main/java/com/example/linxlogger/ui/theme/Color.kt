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

/** Chart target range (3.9–10.0 mmol/L), drawn with low alpha. */
val TargetBand = Color(0xFFA9C4B0)

// Measurement card by glucose range (chosen 2026-12-04): family "A — Pastel", with the
// in-range green from "B — Clear", mixed at 74 % over the card colour. Text is dark on
// all range colours; stale / faulty readings use grey with light text.
val RangeVeryLow = Color(0xFF7F91B6)    // < 3.0   blue
val RangeLow = Color(0xFF77A5A1)        // 3.0–3.9 turquoise
val RangeInRange = Color(0xFF669664)    // 3.9–10  green
val RangeHigh = Color(0xFFB5A671)       // 10–13   yellow
val RangeVeryHigh = Color(0xFFB57B7C)   // > 13    red
val RangeStale = Color(0xFF736C74)      // old or unreliable reading
val OnRange = Color(0xFF1E1A1C)
val OnStale = Color(0xFFF4EEF0)

// Chart line by glucose range: the same hues as the card, at full strength (the base colours
// the card tints were mixed from) so a thin line stays visible on the dark chart.
val LineVeryLow = Color(0xFF9EB8E8)    // blue
val LineLow = Color(0xFF94D3CC)        // turquoise
val LineInRange = Color(0xFF7DBF7A)    // green
val LineHigh = Color(0xFFE8D58C)       // yellow
val LineVeryHigh = Color(0xFFE89A9A)   // red
