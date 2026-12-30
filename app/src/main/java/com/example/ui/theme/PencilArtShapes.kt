package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Minimalist drafted shapes for Pencil Art – Graphite Sketch.
 * Uses crisp, restrained corner radii (2dp–8dp) resembling hand-cut sketchbook panels
 * instead of oversized modern rounded pills.
 */
val PencilArtShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(10.dp)
)
