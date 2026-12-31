package com.example.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Centralized compact spacing tokens for CTECS across all 5 themes
 * (System, Light, Dark, Pencil Art Light, Pencil Art Dark).
 *
 * Keeps vertical rhythm tight, balanced, and readable while eliminating
 * oversized empty gaps and maximizing usable screen space.
 */
object CtecsSpacing {
    val None: Dp = 0.dp
    val Hairline: Dp = 2.dp
    val XXS: Dp = 3.dp
    val XS: Dp = 4.dp
    val SM: Dp = 6.dp
    val MD: Dp = 8.dp
    val LG: Dp = 10.dp
    val XL: Dp = 12.dp
    val XXL: Dp = 14.dp

    // Semantic layout tokens
    val ScreenHorizontal: Dp = 12.dp
    val ScreenVerticalCompact: Dp = 4.dp
    val SectionGap: Dp = 8.dp
    val CardGap: Dp = 6.dp
    val CardPaddingHorizontal: Dp = 12.dp
    val CardPaddingVertical: Dp = 10.dp
    val HeaderPaddingHorizontal: Dp = 8.dp
    val HeaderPaddingVertical: Dp = 4.dp
    val DialogPadding: Dp = 14.dp
    val DialogGap: Dp = 8.dp
    val DividerHeight: Dp = 6.dp
    val RulerStripGap: Dp = 2.dp
}
