package com.example.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import com.example.geo.GeoUtils
import com.example.model.CaptureSnapshot
import com.example.model.CoordinateFormat
import com.example.model.GeoPoint
import com.example.model.LogoPosition
import com.example.model.MiniMapPosition
import com.example.model.MiniMapStyleConfig
import com.example.model.OverlayConfig
import com.example.model.OverlayTemplate
import com.example.model.RoadSide
import com.example.model.RouteData
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

object OverlayRenderer {

    private val typefaceCache = ConcurrentHashMap<String, Typeface>()
    private val colorCache = ConcurrentHashMap<String, Int>()

    private class ReusableOverlayPaints {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            isFilterBitmap = true
            isDither = true
            hinting = Paint.HINTING_ON
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            isFilterBitmap = true
            isDither = true
            hinting = Paint.HINTING_ON
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeMiter = 4f
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val customTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val customStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeMiter = 4f
        }
        val customBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val infoBounds = RectF()
        val bgRect = RectF()
        val customBgRect = RectF()
    }

    private val reusablePaintsLocal = object : ThreadLocal<ReusableOverlayPaints>() {
        override fun initialValue(): ReusableOverlayPaints = ReusableOverlayPaints()
    }

    private fun parseColorCached(hex: String, fallback: Int): Int {
        val cached = colorCache[hex]
        if (cached != null) return cached
        val parsed = try { Color.parseColor(hex) } catch (_: Exception) { fallback }
        if (colorCache.size < 64) {
            colorCache[hex] = parsed
        }
        return parsed
    }

    /**
     * Renders permanent overlay (text block, mini-map, and optional logo) directly onto the bitmap.
     * Returns a new bitmap with the overlay drawn at native resolution.
     */
    fun renderOverlay(
        context: Context,
        sourceBitmap: Bitmap,
        snapshot: CaptureSnapshot,
        isVideoFrame: Boolean = false
    ): Bitmap {
        val resultBitmap = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(resultBitmap)
        drawOverlayOnCanvas(context, canvas, sourceBitmap.width, sourceBitmap.height, snapshot, isVideoFrame)
        return resultBitmap
    }

    /**
     * Draws permanent overlay directly onto the provided Canvas without allocating a new Bitmap copy.
     * Highly optimized for video frame transcoding and live rendering pipelines.
     */
    fun drawOverlayOnCanvas(
        context: Context,
        canvas: Canvas,
        width: Int,
        height: Int,
        snapshot: CaptureSnapshot,
        isVideoFrame: Boolean = false
    ) {
        val config = snapshot.overlayConfig
        val project = snapshot.projectProfile
        val location = snapshot.location

        // Safe scale factor relative to standard 1080p frame
        val isLandscape = width > height
        val scale = max(width, height) / 1920f
        val pxPerDp = min(width, height) / 390f

        // Apply user-configured manual 4-side padding controls (independent for photo vs video)
        val padding = config.getEffectivePadding(isVideo = isVideoFrame)
        val padLeftPx = (padding.left * pxPerDp).coerceAtLeast(6f * scale)
        val padRightPx = (padding.right * pxPerDp).coerceAtLeast(6f * scale)
        val padTopPx = (padding.top * pxPerDp).coerceAtLeast(6f * scale)
        val padBottomPx = (padding.bottom * pxPerDp).coerceAtLeast(6f * scale)

        // 1. Determine Mini-Map layout rect (independent Photo vs Video settings)
        val showMiniMap = config.isMiniMapActive(isVideo = isVideoFrame)
        val miniMapCfg = config.getEffectiveMiniMapConfig(isVideo = isVideoFrame)
        val initialMapRect: RectF? = if (showMiniMap) {
            computeMiniMapRect(
                width = width,
                height = height,
                padLeftPx = padLeftPx,
                padRightPx = padRightPx,
                padTopPx = padTopPx,
                padBottomPx = padBottomPx,
                miniMapConfig = miniMapCfg
            )
        } else null

        // 2. Render Information Block (passing 4-side padding and side-by-side map rect hint)
        val paints = reusablePaintsLocal.get() ?: ReusableOverlayPaints()
        val infoBounds = paints.infoBounds
        infoBounds.setEmpty()
        val infoBlockTopY = renderInformationBlock(
            canvas = canvas,
            width = width,
            height = height,
            scale = scale,
            padLeftPx = padLeftPx,
            padRightPx = padRightPx,
            padTopPx = padTopPx,
            padBottomPx = padBottomPx,
            snapshot = snapshot,
            mapInsetRect = if (miniMapCfg.position == MiniMapPosition.BOTTOM_LEFT) initialMapRect else null,
            outBounds = infoBounds,
            isVideoFrame = isVideoFrame,
            paints = paints
        )

        // 3. Adjust Mini-Map position if a corner preset collides with the rendered text block
        val mapRect: RectF? = if (initialMapRect != null) {
            adjustMiniMapRectForInfoBlock(
                mapRect = initialMapRect,
                infoBounds = infoBounds,
                miniMapConfig = miniMapCfg,
                height = height,
                padTopPx = padTopPx,
                padBottomPx = padBottomPx,
                gapPx = 12f * scale
            )
        } else null

        if (mapRect != null) {
            val reliableChainage = if (
                !snapshot.matchResult.isUncertain &&
                (snapshot.matchResult.isManual ||
                    snapshot.matchResult.confidence == com.example.model.MatchConfidence.HIGH ||
                    snapshot.matchResult.confidence == com.example.model.MatchConfidence.MEDIUM) &&
                snapshot.matchResult.chainage != null
            ) {
                snapshot.displayChainage
            } else {
                null
            }
            val smartDir = snapshot.matchResult.smartDirectionState
            val reliableSide = if (smartDir != null) {
                smartDir.confirmedBinarySide
            } else {
                snapshot.matchResult.detectedSide
                    .takeIf { it.equals("LHS", ignoreCase = true) || it.equals("RHS", ignoreCase = true) }
                    ?.uppercase(Locale.US)
                    ?: snapshot.projectProfile.roadSide
                        .takeIf { it == RoadSide.LHS || it == RoadSide.RHS }
                        ?.label
            }

            MiniMapRenderer.drawMiniMap(
                context = context,
                canvas = canvas,
                bounds = mapRect,
                config = miniMapCfg,
                location = snapshot.effectiveMiniMapLocation,
                isGpsRetained = snapshot.isGpsRetained,
                bearing = snapshot.effectiveMiniMapBearing,
                routeData = snapshot.activeRoute,
                chainageLabel = reliableChainage,
                sideLabel = reliableSide,
                dpScale = pxPerDp
            )
        }

        // 4. Render Logo & Additional Custom Text Watermark with 4-side padding boundaries
        if (config.showLogo || config.logoCustomTextEnabled) {
            renderLogo(
                context = context,
                canvas = canvas,
                width = width,
                height = height,
                scale = scale,
                config = config,
                padLeftPx = padLeftPx,
                padRightPx = padRightPx,
                padTopPx = padTopPx,
                padBottomPx = padBottomPx,
                infoBlockTopY = infoBlockTopY,
                mapInsetRect = mapRect,
                paints = paints
            )
        }
    }

    fun computeMiniMapRect(
        width: Int,
        height: Int,
        padLeftPx: Float,
        padRightPx: Float,
        padTopPx: Float,
        padBottomPx: Float,
        miniMapConfig: MiniMapStyleConfig
    ): RectF {
        val pxPerDp = min(width, height) / 390f
        val safeWidth = (width - padLeftPx - padRightPx).coerceAtLeast(48f)
        val safeHeight = (height - padTopPx - padBottomPx).coerceAtLeast(48f)

        val mapW = (miniMapConfig.resolveWidthDp() * pxPerDp)
            .coerceIn(40f * pxPerDp, min(safeWidth, width * 0.48f))
        val mapH = (miniMapConfig.resolveHeightDp() * pxPerDp)
            .coerceIn(40f * pxPerDp, min(safeHeight, height * 0.48f))

        val maxLeft = (width - padRightPx - mapW).coerceAtLeast(padLeftPx)
        val maxTop = (height - padBottomPx - mapH).coerceAtLeast(padTopPx)

        val (left, top) = when (miniMapConfig.position) {
            MiniMapPosition.TOP_LEFT -> Pair(padLeftPx, padTopPx)
            MiniMapPosition.TOP_RIGHT -> Pair(maxLeft, padTopPx)
            MiniMapPosition.BOTTOM_LEFT -> Pair(padLeftPx, maxTop)
            MiniMapPosition.BOTTOM_RIGHT -> Pair(maxLeft, maxTop)
            MiniMapPosition.CUSTOM -> {
                val fx = miniMapConfig.customPosXFraction.coerceIn(0f, 1f)
                val fy = miniMapConfig.customPosYFraction.coerceIn(0f, 1f)
                Pair(
                    padLeftPx + fx * (maxLeft - padLeftPx),
                    padTopPx + fy * (maxTop - padTopPx)
                )
            }
        }
        return RectF(left, top, left + mapW, top + mapH)
    }

    fun adjustMiniMapRectForInfoBlock(
        mapRect: RectF,
        infoBounds: RectF,
        miniMapConfig: MiniMapStyleConfig,
        height: Int,
        padTopPx: Float,
        padBottomPx: Float,
        gapPx: Float
    ): RectF {
        if (infoBounds.isEmpty || miniMapConfig.position == MiniMapPosition.CUSTOM) {
            return mapRect
        }
        val expandedInfo = RectF(
            infoBounds.left - gapPx * 0.5f,
            infoBounds.top - gapPx * 0.5f,
            infoBounds.right + gapPx * 0.5f,
            infoBounds.bottom + gapPx * 0.5f
        )
        if (!RectF.intersects(mapRect, expandedInfo)) {
            return mapRect
        }
        val mapH = mapRect.height()
        val isBottomPreset = miniMapConfig.position == MiniMapPosition.BOTTOM_LEFT ||
            miniMapConfig.position == MiniMapPosition.BOTTOM_RIGHT
        val adjustedTop = if (isBottomPreset) {
            (infoBounds.top - gapPx - mapH).coerceAtLeast(padTopPx)
        } else {
            (infoBounds.bottom + gapPx).coerceAtMost((height - padBottomPx - mapH).coerceAtLeast(padTopPx))
        }
        return RectF(mapRect.left, adjustedTop, mapRect.right, adjustedTop + mapH)
    }

    private fun resolveTypeface(fontFamily: String, fontStyle: String, customFontPath: String? = null): Typeface {
        val cacheKey = "${fontFamily.lowercase()}|${fontStyle.lowercase()}|${customFontPath.orEmpty()}"
        typefaceCache[cacheKey]?.let { return it }

        val resolved: Typeface = run {
            if (!customFontPath.isNullOrBlank()) {
                try {
                    val f = java.io.File(customFontPath)
                    if (f.exists() && f.canRead()) {
                        val tf = Typeface.createFromFile(f)
                        if (tf != null) {
                            val style = when (fontStyle.lowercase()) {
                                "bold" -> Typeface.BOLD
                                "italic" -> Typeface.ITALIC
                                "medium" -> Typeface.BOLD
                                else -> Typeface.NORMAL
                            }
                            return@run Typeface.create(tf, style)
                        }
                    }
                } catch (_: Exception) {
                    // fallback
                }
            }
            val style = when (fontStyle.lowercase()) {
                "bold" -> Typeface.BOLD
                "italic" -> Typeface.ITALIC
                "medium" -> Typeface.BOLD
                else -> Typeface.NORMAL
            }
            val family = when (fontFamily.lowercase()) {
                "monospace" -> Typeface.MONOSPACE
                "serif" -> Typeface.SERIF
                "cursive", "script", "dancing script" -> {
                    try {
                        Typeface.create("cursive", style)
                    } catch (_: Exception) {
                        Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
                    }
                }
                "noto sans", "source sans pro", "sans-serif", "roboto" -> Typeface.SANS_SERIF
                else -> Typeface.DEFAULT
            }
            Typeface.create(family, style)
        }
        if (typefaceCache.size < 32) {
            typefaceCache[cacheKey] = resolved
        }
        return resolved
    }

    private fun renderInformationBlock(
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        padLeftPx: Float,
        padRightPx: Float,
        padTopPx: Float,
        padBottomPx: Float,
        snapshot: CaptureSnapshot,
        mapInsetRect: RectF? = null,
        outBounds: RectF? = null,
        isVideoFrame: Boolean = false,
        paints: ReusableOverlayPaints = reusablePaintsLocal.get() ?: ReusableOverlayPaints()
    ): Float {
        val config = snapshot.overlayConfig
        val project = snapshot.projectProfile
        val location = snapshot.location
        val match = snapshot.matchResult

        val isLandscape = width > height
        // Resolution-independent typography scaling proportional to actual output resolution
        val baseFontSize = if (isLandscape) {
            (config.fontSizeSp * 1.50f * scale).coerceIn(12f * scale, 85f * scale)
        } else {
            (config.fontSizeSp * 1.65f * scale).coerceIn(14f * scale, 100f * scale)
        }

        val customTypeface = resolveTypeface(config.fontFamily, config.fontStyle, config.customFontPath)

        val posLower = config.watermarkPosition.lowercase()
        val isTop = posLower.contains("top")
        val isBottom = posLower.contains("bottom")
        val isCenterVert = !isTop && !isBottom

        val isLeft = posLower.contains("left")
        val isRight = posLower.contains("right")
        val isCenterHoriz = (!isLeft && !isRight) || posLower == "center"

        val align = when (config.textAlignment.lowercase()) {
            "left" -> Paint.Align.LEFT
            "center" -> Paint.Align.CENTER
            "right" -> Paint.Align.RIGHT
            else -> when {
                isLeft -> Paint.Align.LEFT
                isCenterHoriz -> Paint.Align.CENTER
                else -> Paint.Align.RIGHT
            }
        }

        val baseColor = parseColorCached(config.textColorHex, Color.WHITE)
        val alphaVal = (config.textOpacity.coerceIn(0.1f, 1f) * 255).toInt()
        val textColorWithAlpha = Color.argb(alphaVal, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))

        var currentFontSize = baseFontSize

        // Tabular numerals prevent horizontal jitter as chainage and clock digits change during video recording
        val featureSettings = if (isVideoFrame) "tnum" else null

        val textPaint = paints.textPaint.apply {
            color = textColorWithAlpha
            textSize = currentFontSize
            typeface = customTypeface
            textAlign = align
            letterSpacing = 0.012f
            fontFeatureSettings = featureSettings
        }

        val strokePaint = paints.strokePaint.apply {
            color = Color.argb((alphaVal * 0.85f).toInt(), 0, 0, 0)
            textSize = currentFontSize
            typeface = customTypeface
            textAlign = align
            letterSpacing = 0.012f
            fontFeatureSettings = featureSettings
            strokeWidth = (currentFontSize * (config.textStrokeWidthDp / 20f)).coerceAtLeast(1.8f * scale)
        }

        // Calculate available width for text to guarantee no clipping and no map overlap
        val minLeftBound = if (mapInsetRect != null && isBottom && !isLeft) {
            mapInsetRect.right + 20f * scale
        } else {
            padLeftPx
        }
        val maxAvailableWidth = (width - padRightPx - minLeftBound - strokePaint.strokeWidth * 2f - 4f * scale).coerceAtLeast(width * 0.35f)

        val locNameToDisplay = snapshot.locationName.ifBlank { config.lastDetectedLocationName }

        val (authSide, useAuthSide) = OverlayTextGenerator.resolveAuthoritativeCaptureSide(snapshot)

        val rawLines = OverlayTextGenerator.generateLines(
            config = config,
            project = project,
            location = location,
            accuracy = snapshot.gpsAccuracy,
            compassHeading = snapshot.compassHeading,
            speedMps = snapshot.speedMps,
            bearing = snapshot.bearing,
            chainageStr = match.displayChainage,
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = snapshot.coordinateFormat,
            is24HourFormat = snapshot.is24HourFormat,
            timestamp = snapshot.timestamp,
            isForCapture = true,
            locationName = locNameToDisplay,
            authoritativeSideOverride = authSide,
            useAuthoritativeSide = useAuthSide,
            weatherObservation = snapshot.weatherObservation,
            thermalMetadata = snapshot.thermalMetadata
        )

        if (rawLines.isEmpty()) return height - padBottomPx

        // Auto-scale font size if lines are overly wide
        var maxMeasuredWidth = 0f
        for (line in rawLines) {
            val w = textPaint.measureText(line)
            if (w > maxMeasuredWidth) maxMeasuredWidth = w
        }

        if (maxMeasuredWidth > maxAvailableWidth) {
            val shrinkRatio = (maxAvailableWidth / maxMeasuredWidth).coerceIn(0.48f, 1.0f)
            currentFontSize = (baseFontSize * shrinkRatio).coerceAtLeast(11f * scale)
            textPaint.textSize = currentFontSize
            strokePaint.textSize = currentFontSize
            strokePaint.strokeWidth = (currentFontSize * (config.textStrokeWidthDp / 20f)).coerceAtLeast(1.5f * scale)
        }

        // Dynamically wrap any line that still exceeds available width
        val lines = mutableListOf<String>()
        for (line in rawLines) {
            if (textPaint.measureText(line) <= maxAvailableWidth) {
                lines.add(line)
            } else {
                lines.addAll(wrapText(line, textPaint, maxAvailableWidth))
            }
        }

        val factor = config.lineSpacingFactor.coerceIn(0.15f, 0.60f)
        var lineSpacing = currentFontSize * factor
        var totalBlockHeight = lines.size * currentFontSize + (lines.size - 1) * lineSpacing

        // Dynamic vertical fit: ensure all lines fit comfortably without pushing lines off-screen
        val maxBlockHeight = (height - (padTopPx + padBottomPx)) * if (isLandscape) 0.44f else 0.50f
        if (totalBlockHeight > maxBlockHeight && lines.isNotEmpty()) {
            val heightRatio = (maxBlockHeight / totalBlockHeight).coerceIn(0.55f, 1.0f)
            currentFontSize = (currentFontSize * heightRatio).coerceAtLeast(10f * scale)
            textPaint.textSize = currentFontSize
            strokePaint.textSize = currentFontSize
            strokePaint.strokeWidth = (currentFontSize * (config.textStrokeWidthDp / 20f)).coerceAtLeast(1.2f * scale)
            lineSpacing = currentFontSize * (factor * 0.9f)
            totalBlockHeight = lines.size * currentFontSize + (lines.size - 1) * lineSpacing
        }

        var actualMaxLineWidth = 0f
        for (line in lines) {
            val w = textPaint.measureText(line)
            if (w > actualMaxLineWidth) actualMaxLineWidth = w
        }

        val currentStrokeWidth = strokePaint.strokeWidth
        val targetX = when (align) {
            Paint.Align.LEFT -> {
                if (isLeft) padLeftPx + currentStrokeWidth + 4f * scale
                else if (isCenterHoriz) padLeftPx + (width - padLeftPx - padRightPx - actualMaxLineWidth) / 2f
                else width - padRightPx - actualMaxLineWidth
            }
            Paint.Align.CENTER -> {
                if (isLeft) padLeftPx + actualMaxLineWidth / 2f
                else if (isCenterHoriz) (minLeftBound + (width - padRightPx)) / 2f
                else width - padRightPx - actualMaxLineWidth / 2f
            }
            Paint.Align.RIGHT -> {
                if (isLeft) padLeftPx + actualMaxLineWidth
                else if (isCenterHoriz) padLeftPx + (width - padLeftPx - padRightPx + actualMaxLineWidth) / 2f
                else width - padRightPx - currentStrokeWidth - 4f * scale
            }
        }

        // Background card panel if configured
        val showBgPanel = config.backgroundStyle != "Transparent" || config.backgroundOpacity > 0f
        val padX = 14f * scale
        val padY = 10f * scale

        val blockTopY = when {
            isTop -> padTopPx
            isCenterVert -> padTopPx + (height - padTopPx - padBottomPx - totalBlockHeight) / 2f
            else -> height - padBottomPx - totalBlockHeight
        }

        if (showBgPanel) {
            val bgAlpha = if (config.backgroundStyle == "Solid") 220 else (config.backgroundOpacity.coerceIn(0.1f, 1f) * 255).toInt()
            val bgColor = parseColorCached(config.backgroundColorHex, Color.BLACK)
            val bgPaint = paints.bgPaint.apply {
                color = Color.argb(bgAlpha, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor))
            }

            val bgLeft = when {
                isLeft -> padLeftPx - padX
                isCenterHoriz -> padLeftPx + (width - padLeftPx - padRightPx - actualMaxLineWidth) / 2f - padX
                else -> width - padRightPx - actualMaxLineWidth - padX
            }
            val bgRight = when {
                isLeft -> padLeftPx + actualMaxLineWidth + padX
                isCenterHoriz -> padLeftPx + (width - padLeftPx - padRightPx + actualMaxLineWidth) / 2f + padX
                else -> width - padRightPx + padX
            }

            paints.bgRect.set(bgLeft, blockTopY - padY, bgRight, blockTopY + totalBlockHeight + padY)
            canvas.drawRoundRect(paints.bgRect, 10f * scale, 10f * scale, bgPaint)
        }

        val blockLeft = when {
            isLeft -> padLeftPx
            isCenterHoriz -> padLeftPx + (width - padLeftPx - padRightPx - actualMaxLineWidth) / 2f
            else -> width - padRightPx - actualMaxLineWidth - currentStrokeWidth - 4f * scale
        }
        val blockRight = blockLeft + actualMaxLineWidth + currentStrokeWidth + 4f * scale
        outBounds?.set(blockLeft, blockTopY, blockRight, blockTopY + totalBlockHeight)

        val fontMetrics = textPaint.fontMetrics
        val textDescent = fontMetrics.descent

        var currentY = if (isBottom) {
            height - padBottomPx - textDescent - currentStrokeWidth
        } else {
            blockTopY + currentFontSize
        }

        if (isBottom) {
            // Draw bottom to top with font baseline compensation
            for (i in lines.indices.reversed()) {
                val line = lines[i]
                if (config.hasTextShadow) {
                    canvas.drawText(line, targetX, currentY, strokePaint)
                }
                canvas.drawText(line, targetX, currentY, textPaint)
                currentY -= (currentFontSize + lineSpacing)
            }
            return currentY
        } else {
            // Draw top to bottom
            for (line in lines) {
                if (config.hasTextShadow) {
                    canvas.drawText(line, targetX, currentY, strokePaint)
                }
                canvas.drawText(line, targetX, currentY, textPaint)
                currentY += (currentFontSize + lineSpacing)
            }
            return currentY
        }
    }

    /**
     * Intelligently wraps text into multiple lines so that no line exceeds [maxWidth].
     * Prefers splitting on " | " separator first, then by spaces, then by punctuation or characters.
     */
    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        val segments = if (text.contains(" | ")) {
            text.split(" | ")
        } else {
            listOf(text)
        }

        var currentLine = ""
        for (segment in segments) {
            val candidate = if (currentLine.isEmpty()) segment else "$currentLine | $segment"
            if (paint.measureText(candidate) <= maxWidth) {
                currentLine = candidate
            } else {
                if (currentLine.isNotEmpty()) {
                    result.add(currentLine)
                    currentLine = ""
                }
                if (paint.measureText(segment) <= maxWidth) {
                    currentLine = segment
                } else {
                    // Split segment by spaces
                    val words = segment.split(" ")
                    var subLine = ""
                    for (word in words) {
                        val wordCand = if (subLine.isEmpty()) word else "$subLine $word"
                        if (paint.measureText(wordCand) <= maxWidth) {
                            subLine = wordCand
                        } else {
                            if (subLine.isNotEmpty()) {
                                result.add(subLine)
                                subLine = ""
                            }
                            if (paint.measureText(word) <= maxWidth) {
                                subLine = word
                            } else {
                                // Break word into character chunks if a single word exceeds maxWidth
                                var chunk = ""
                                for (ch in word) {
                                    if (paint.measureText(chunk + ch) <= maxWidth) {
                                        chunk += ch
                                    } else {
                                        if (chunk.isNotEmpty()) result.add(chunk)
                                        chunk = ch.toString()
                                    }
                                }
                                if (chunk.isNotEmpty()) subLine = chunk
                            }
                        }
                    }
                    if (subLine.isNotEmpty()) currentLine = subLine
                }
            }
        }
        if (currentLine.isNotEmpty()) {
            result.add(currentLine)
        }
        return if (result.isEmpty()) listOf(text) else result
    }



    private fun renderLogo(
        context: Context,
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        config: OverlayConfig,
        padLeftPx: Float,
        padRightPx: Float,
        padTopPx: Float,
        padBottomPx: Float,
        infoBlockTopY: Float,
        mapInsetRect: RectF?,
        paints: ReusableOverlayPaints = reusablePaintsLocal.get() ?: ReusableOverlayPaints()
    ) {
        try {
            val maxLogoDim = min((width * 0.45f).toInt(), (height * 0.38f).toInt()).coerceAtLeast(60)
            val targetWidthPx = (config.logoSizeDp * 3.2f * scale).toInt().coerceIn(60, maxLogoDim)
            val processedLogo = if (config.showLogo) {
                LogoProvider.getProcessedLogo(context, config, targetWidthPx)
            } else {
                null
            }

            val logoWidth = processedLogo?.width?.toFloat() ?: 0f
            val logoHeight = processedLogo?.height?.toFloat() ?: 0f

            // Independent Custom Text Watermark (default below logo; supports Below/Above/Left/Right)
            val showCustomText = config.logoCustomTextEnabled
            val customTextLines: List<String> = if (showCustomText) {
                config.resolvedLogoCustomText()
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .ifEmpty { listOf(OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT) }
            } else {
                emptyList()
            }

            if (processedLogo == null && customTextLines.isEmpty()) return

            val textOpacity = config.logoCustomTextOpacity.coerceIn(0.10f, 1.0f)
            val textAlpha = (textOpacity * 255).toInt().coerceIn(0, 255)
            val textBaseColor = parseColorCached(config.logoCustomTextColorHex, Color.WHITE)
            val resolvedTypeface = if (customTextLines.isNotEmpty()) {
                LogoProvider.resolveCustomTextTypeface(
                    fontFamily = config.logoCustomTextFontFamily,
                    weight = config.logoCustomTextWeight,
                    italic = config.logoCustomTextItalic
                )
            } else {
                null
            }

            val shadowEnabled = config.logoCustomTextShadowEnabled && config.logoCustomTextShadowBlurDp > 0f
            val shadowBase = parseColorCached(config.logoCustomTextShadowColorHex, Color.BLACK)
            val shadowAlpha = (config.logoCustomTextShadowOpacity.coerceIn(0.05f, 1.0f) * textOpacity * 255f).toInt().coerceIn(0, 255)
            val shadowColorInt = Color.argb(shadowAlpha, Color.red(shadowBase), Color.green(shadowBase), Color.blue(shadowBase))

            val customTextPaint = if (customTextLines.isNotEmpty()) {
                paints.customTextPaint.apply {
                    color = textBaseColor
                    alpha = textAlpha
                    textSize = (config.logoCustomTextSizeSp.coerceIn(10f, 48f) * 2.4f * scale).coerceAtLeast(16f)
                    typeface = resolvedTypeface
                    // Preserve independent weight distinction even on API < 28 or single-weight device fonts
                    isFakeBoldText = config.logoCustomTextWeight >= 650 && (resolvedTypeface?.isBold != true)
                    letterSpacing = config.logoCustomTextLetterSpacingEm.coerceIn(-0.05f, 0.30f)
                    if (shadowEnabled) {
                        val blurPx = (config.logoCustomTextShadowBlurDp.coerceIn(0f, 16f) * scale).coerceAtLeast(0.5f)
                        setShadowLayer(blurPx, 0f, 1.5f * scale, shadowColorInt)
                    } else {
                        clearShadowLayer()
                    }
                }
            } else {
                null
            }

            val effectiveBorderDp = config.effectiveLogoCustomTextBorderWidthDp()
            val customStrokePaint = if (customTextPaint != null && effectiveBorderDp > 0f) {
                val borderBase = parseColorCached(config.logoCustomTextBorderColorHex, Color.BLACK)
                val borderAlpha = (config.logoCustomTextBorderOpacity.coerceIn(0.10f, 1.0f) * textOpacity * 255f).toInt().coerceIn(0, 255)
                val isSquareJoin = config.logoCustomTextBorderJoinStyle.equals("Square", ignoreCase = true)
                paints.customStrokePaint.apply {
                    set(customTextPaint)
                    style = Paint.Style.STROKE
                    strokeWidth = (effectiveBorderDp * 2.0f * scale).coerceAtLeast(1.2f)
                    strokeJoin = if (isSquareJoin) Paint.Join.MITER else Paint.Join.ROUND
                    strokeCap = if (isSquareJoin) Paint.Cap.SQUARE else Paint.Cap.ROUND
                    strokeMiter = 4f
                    color = Color.argb(borderAlpha, Color.red(borderBase), Color.green(borderBase), Color.blue(borderBase))
                    clearShadowLayer()
                }
            } else {
                null
            }

            val fm = customTextPaint?.fontMetrics
            val singleLineHeight = if (fm != null) (fm.descent - fm.ascent) else 0f
            val lineSpacingMult = config.logoCustomTextLineSpacingMultiplier.coerceIn(0.90f, 2.00f)
            val lineStepPx = if (fm != null) singleLineHeight * lineSpacingMult else 0f
            val strokePadPx = if (customStrokePaint != null) customStrokePaint.strokeWidth * 0.6f else 0f
            val maxTextLineWidth = if (customTextPaint != null) {
                (customTextLines.maxOfOrNull { customTextPaint.measureText(it) } ?: 0f) + strokePadPx * 2f
            } else {
                0f
            }
            val rawTextBlockHeight = if (customTextLines.isNotEmpty()) {
                singleLineHeight + lineStepPx * (customTextLines.size - 1) + strokePadPx * 2f
            } else {
                0f
            }

            val bgPadH = if (config.logoCustomTextBgEnabled && customTextLines.isNotEmpty()) 8f * 2.0f * scale else 0f
            val bgPadV = if (config.logoCustomTextBgEnabled && customTextLines.isNotEmpty()) 4f * 2.0f * scale else 0f
            val textBoxWidth = if (customTextLines.isNotEmpty()) maxTextLineWidth + bgPadH * 2f else 0f
            val textBoxHeight = if (customTextLines.isNotEmpty()) rawTextBlockHeight + bgPadV * 2f else 0f

            val spacingPx = if (processedLogo != null && customTextLines.isNotEmpty()) {
                config.logoCustomTextSpacingDp.coerceIn(0, 32) * 2.4f * scale
            } else {
                0f
            }

            val positionMode = config.logoCustomTextPosition.trim().lowercase()
            val isHorizontalLayout = processedLogo != null && customTextLines.isNotEmpty() &&
                (positionMode == "left" || positionMode == "right")

            val maxAvailW = (width - padLeftPx - padRightPx).coerceAtLeast(40f)
            val blockWidth = if (isHorizontalLayout) {
                (logoWidth + spacingPx + textBoxWidth).coerceAtMost(maxAvailW)
            } else {
                max(logoWidth, textBoxWidth).coerceAtMost(maxAvailW)
            }
            val blockHeight = if (isHorizontalLayout) {
                max(logoHeight, textBoxHeight)
            } else {
                logoHeight + spacingPx + textBoxHeight
            }

            val customMarginX = (config.logoMarginXDp * scale).coerceAtLeast(4f * scale)
            val customMarginY = (config.logoMarginYDp * scale).coerceAtLeast(4f * scale)

            val (rawPosX, rawPosY) = when (config.logoPosition) {
                LogoPosition.TOP_RIGHT -> {
                    Pair(width - padRightPx - customMarginX - blockWidth, padTopPx + customMarginY)
                }
                LogoPosition.TOP_LEFT -> {
                    Pair(padLeftPx + customMarginX, padTopPx + customMarginY)
                }
                LogoPosition.BOTTOM_LEFT -> {
                    val bottomY = if (mapInsetRect != null) {
                        mapInsetRect.top - customMarginY - blockHeight
                    } else {
                        height - padBottomPx - customMarginY - blockHeight
                    }
                    Pair(padLeftPx + customMarginX, bottomY.coerceAtLeast(padTopPx + customMarginY))
                }
                LogoPosition.BOTTOM_RIGHT -> {
                    Pair(width - padRightPx - customMarginX - blockWidth, height - padBottomPx - customMarginY - blockHeight)
                }
                LogoPosition.ABOVE_TEXT -> {
                    Pair(width - padRightPx - customMarginX - blockWidth, (infoBlockTopY - customMarginY - blockHeight).coerceAtLeast(padTopPx + customMarginY))
                }
                LogoPosition.TOP_CENTER -> {
                    Pair((width - blockWidth) / 2f, padTopPx + customMarginY)
                }
                LogoPosition.BOTTOM_CENTER -> {
                    Pair((width - blockWidth) / 2f, height - padBottomPx - customMarginY - blockHeight)
                }
                LogoPosition.CENTER -> {
                    Pair((width - blockWidth) / 2f, (height - blockHeight) / 2f)
                }
            }

            val maxPosX = (width - padRightPx - blockWidth).coerceAtLeast(padLeftPx)
            val maxPosY = (height - padBottomPx - blockHeight).coerceAtLeast(padTopPx)
            val blockPosX = rawPosX.coerceIn(padLeftPx, maxPosX)
            val blockPosY = rawPosY.coerceIn(padTopPx, maxPosY)

            // Resolve overall horizontal alignment of logo + text block
            val overallAlignMode = when (config.logoCustomTextOverallAlignment.trim().lowercase()) {
                "left" -> "left"
                "center" -> "center"
                "right" -> "right"
                else -> when (config.logoPosition) {
                    LogoPosition.TOP_RIGHT, LogoPosition.BOTTOM_RIGHT, LogoPosition.ABOVE_TEXT -> "right"
                    LogoPosition.TOP_LEFT, LogoPosition.BOTTOM_LEFT -> "left"
                    LogoPosition.TOP_CENTER, LogoPosition.BOTTOM_CENTER, LogoPosition.CENTER -> "center"
                }
            }

            // Compute non-overlapping logo and text box origins
            var logoDrawX = blockPosX
            var logoDrawY = blockPosY
            var textBoxLeft = blockPosX
            var textBoxTop = blockPosY

            if (isHorizontalLayout) {
                logoDrawY = blockPosY + (blockHeight - logoHeight) / 2f
                textBoxTop = blockPosY + (blockHeight - textBoxHeight) / 2f
                if (positionMode == "left") {
                    textBoxLeft = blockPosX
                    logoDrawX = blockPosX + textBoxWidth + spacingPx
                } else {
                    logoDrawX = blockPosX
                    textBoxLeft = blockPosX + logoWidth + spacingPx
                }
            } else {
                logoDrawX = when (overallAlignMode) {
                    "left" -> blockPosX
                    "right" -> blockPosX + (blockWidth - logoWidth)
                    else -> blockPosX + (blockWidth - logoWidth) / 2f
                }
                val textRefLeft = if (processedLogo != null && textBoxWidth <= logoWidth) logoDrawX else blockPosX
                val textRefWidth = if (processedLogo != null && textBoxWidth <= logoWidth) logoWidth else blockWidth
                textBoxLeft = when (config.logoCustomTextAlignment.trim().lowercase()) {
                    "left" -> textRefLeft
                    "right" -> textRefLeft + textRefWidth - textBoxWidth
                    else -> textRefLeft + (textRefWidth - textBoxWidth) / 2f
                }
                if (positionMode == "above" && processedLogo != null && customTextLines.isNotEmpty()) {
                    textBoxTop = blockPosY
                    logoDrawY = blockPosY + textBoxHeight + spacingPx
                } else {
                    logoDrawY = blockPosY
                    textBoxTop = blockPosY + logoHeight + spacingPx
                }
            }

            if (processedLogo != null) {
                val logoPaint = paints.logoPaint.apply {
                    alpha = (config.logoOpacity.coerceIn(0.1f, 1f) * 255).toInt()
                }
                val safeLogoX = logoDrawX.coerceIn(padLeftPx, (width - padRightPx - logoWidth).coerceAtLeast(padLeftPx))
                val safeLogoY = logoDrawY.coerceIn(padTopPx, (height - padBottomPx - logoHeight).coerceAtLeast(padTopPx))
                canvas.drawBitmap(processedLogo, safeLogoX, safeLogoY, logoPaint)
            }

            // Draw independent custom text watermark
            if (customTextPaint != null && fm != null && customTextLines.isNotEmpty()) {
                val safeBoxLeft = textBoxLeft.coerceIn(padLeftPx, (width - padRightPx - textBoxWidth).coerceAtLeast(padLeftPx))
                val safeBoxTop = textBoxTop.coerceIn(padTopPx, (height - padBottomPx - textBoxHeight).coerceAtLeast(padTopPx))

                // Optional solid rounded background box
                if (config.logoCustomTextBgEnabled) {
                    val bgBase = parseColorCached(config.logoCustomTextBgColorHex, Color.BLACK)
                    val bgAlpha = (config.logoCustomTextBgOpacity.coerceIn(0.05f, 1.0f) * 255f).toInt().coerceIn(0, 255)
                    val bgPaint = paints.customBgPaint.apply {
                        color = Color.argb(bgAlpha, Color.red(bgBase), Color.green(bgBase), Color.blue(bgBase))
                    }
                    val cornerPx = config.logoCustomTextBgCornerRadiusDp.coerceIn(0, 24) * 2.0f * scale
                    paints.customBgRect.set(
                        safeBoxLeft,
                        safeBoxTop,
                        safeBoxLeft + textBoxWidth,
                        safeBoxTop + textBoxHeight
                    )
                    canvas.drawRoundRect(paints.customBgRect, cornerPx, cornerPx, bgPaint)
                }

                val innerLeft = safeBoxLeft + bgPadH + strokePadPx
                val innerWidth = (textBoxWidth - bgPadH * 2f - strokePadPx * 2f).coerceAtLeast(1f)
                val innerTop = safeBoxTop + bgPadV + strokePadPx

                customTextLines.forEachIndexed { idx, line ->
                    val lineW = customTextPaint.measureText(line)
                    val rawLineX = when (config.logoCustomTextAlignment.trim().lowercase()) {
                        "left" -> innerLeft
                        "right" -> innerLeft + innerWidth - lineW
                        else -> innerLeft + (innerWidth - lineW) / 2f
                    }
                    val safeMaxLineX = (width - padRightPx - lineW).coerceAtLeast(padLeftPx)
                    val lineX = rawLineX.coerceIn(padLeftPx, safeMaxLineX)
                    val baselineY = innerTop + idx * lineStepPx - fm.ascent

                    if (customStrokePaint != null) {
                        canvas.drawText(line, lineX, baselineY, customStrokePaint)
                    }
                    canvas.drawText(line, lineX, baselineY, customTextPaint)
                }
            }
        } catch (ignored: Exception) {}
    }

    /**
     * Saves bitmap atomically to destination file and writes standard EXIF metadata.
     */
    fun saveBitmapWithExif(
        bitmap: Bitmap,
        destinationFile: File,
        snapshot: CaptureSnapshot,
        jpegQuality: Int = 95,
        context: Context? = null,
        preserveExif: Boolean = true
    ): Boolean {
        destinationFile.parentFile?.mkdirs()
        val tempFile = try {
            if (destinationFile.parentFile?.canWrite() == true) {
                File(destinationFile.parentFile, "${destinationFile.name}.tmp")
            } else {
                File.createTempFile("stamp_", ".tmp", context?.cacheDir)
            }
        } catch (e: Exception) {
            try {
                File.createTempFile("stamp_", ".tmp", context?.cacheDir)
            } catch (e2: Exception) {
                File(destinationFile.absolutePath + ".tmp")
            }
        }

        try {
            FileOutputStream(tempFile).use { out ->
                val compressed = bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(50, 100), out)
                out.flush()
                if (!compressed) {
                    throw java.io.IOException("Bitmap JPEG compression returned false")
                }
            }
            if (!tempFile.exists() || tempFile.length() <= 0L) {
                throw java.io.IOException("Encoded JPEG file is empty")
            }

            // Write EXIF tags (or only upright orientation when user disabled EXIF metadata)
            try {
                val exif = ExifInterface(tempFile.absolutePath)
                // Orientation metadata: since the bitmap itself is already upright, tag as NORMAL
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())

                if (preserveExif) {
                    // Preserve original camera optical/exposure EXIF tags (FNumber, ExposureTime, ISO, FocalLength, etc.)
                    for ((tag, value) in snapshot.cameraExifMetadata) {
                        if (value.isNotBlank()) {
                            try {
                                exif.setAttribute(tag, value)
                            } catch (ignored: Exception) {}
                        }
                    }

                    val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                    val dateStr = sdf.format(Date(snapshot.timestamp))
                    exif.setAttribute(ExifInterface.TAG_DATETIME, dateStr)
                    exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, dateStr)
                    exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, dateStr)

                    val loc = snapshot.location
                    if (loc != null) {
                        setGpsExif(exif, loc)
                    }

                    exif.setAttribute(ExifInterface.TAG_MAKE, android.os.Build.MANUFACTURER)
                    exif.setAttribute(ExifInterface.TAG_MODEL, android.os.Build.MODEL)
                    exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Highway Timestamp Camera Pro")

                    if (snapshot.compassAzimuth > 0f) {
                        exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION, "${snapshot.compassAzimuth.toInt()}/1")
                        exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION_REF, "M")
                    }

                    val (exifSide, useExifSide) = OverlayTextGenerator.resolveAuthoritativeCaptureSide(snapshot)
                    val resolvedExifSide = if (useExifSide) exifSide else snapshot.projectProfile.roadSide.label

                    val locName = snapshot.locationName
                        .ifBlank { snapshot.weatherObservation?.locationName.orEmpty() }
                        .ifBlank { snapshot.overlayConfig.lastDetectedLocationName }
                        .trim()
                    val weather = snapshot.weatherObservation
                    val weatherSummary = weather?.let { w ->
                        val obsTimeStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(w.observedAtMs))
                        "Weather: ${w.formatTemperature()} ${w.conditionLabel}, Humidity: ${w.formatHumidity()}, Wind: ${w.formatWindSpeed()} ${w.windDirectionCompass} (${w.source} @ $obsTimeStr)"
                    }

                    val match = snapshot.matchResult
                    val calibrationSummary = when {
                        match.isManual && match.manualChainageMode != null -> {
                            val parts = mutableListOf<String>()
                            parts.add("Mode: ${match.manualChainageMode.displayLabel}")
                            val refMm = match.calibrationReferenceMillimetres
                                ?: match.manualCalibrationAnchorMetres?.times(com.example.model.Chainage.MILLIMETRES_PER_METRE)
                            refMm?.let {
                                parts.add("Ref: ${com.example.model.Chainage.formatStandardFromMillimetres(it)}")
                            }
                            match.manualCalibrationOffsetMetres?.let { offset ->
                                parts.add("Offset: ${com.example.model.Chainage.formatOffsetMetresStandard(offset * com.example.model.Chainage.MILLIMETRES_PER_METRE)}")
                            }
                            if (match.travelDirection == com.example.model.TravelChainageDirection.FORWARD ||
                                match.travelDirection == com.example.model.TravelChainageDirection.REVERSE
                            ) {
                                parts.add("Travel: ${match.travelDirection.label}")
                            }
                            parts.joinToString(", ")
                        }
                        match.source == com.example.model.ChainageSource.CUSTOM_CORRECTION -> {
                            val parts = mutableListOf<String>("KMZ Calibrated")
                            match.calibrationCode?.takeIf { it.isNotBlank() }?.let {
                                parts.add("Cal: $it")
                            }
                            val refMm = match.calibrationReferenceMillimetres
                                ?: match.manualCalibrationAnchorMetres?.times(com.example.model.Chainage.MILLIMETRES_PER_METRE)
                            refMm?.let {
                                parts.add("Ref: ${com.example.model.Chainage.formatStandardFromMillimetres(it)}")
                            }
                            val preciseMm = match.effectivePreciseMillimetres
                            val rawPreciseMm = match.effectiveRawPreciseMillimetres
                            val offsetMm = if (preciseMm != null && rawPreciseMm != null) {
                                preciseMm - rawPreciseMm
                            } else {
                                match.manualCalibrationOffsetMetres?.times(com.example.model.Chainage.MILLIMETRES_PER_METRE)
                            }
                            offsetMm?.let {
                                parts.add("Offset: ${com.example.model.Chainage.formatOffsetMetresStandard(it)}")
                            }
                            val origText = match.displayRawChainage.takeIf { it != "---" }
                                ?: match.rawUncorrectedChainage?.format()
                            origText?.let { parts.add("Orig: $it") }
                            parts.joinToString(", ")
                        }
                        else -> null
                    }

                    val descParts = mutableListOf<String>()
                    if (locName.isNotBlank() && !locName.equals("None", ignoreCase = true)) {
                        descParts.add(locName)
                    }
                    descParts.add("Chainage: ${snapshot.displayChainage}")
                    resolvedExifSide
                        ?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }
                        ?.let { descParts.add("Side: $it") }
                    if (snapshot.projectProfile.projectId.isNotBlank() &&
                        !snapshot.projectProfile.projectId.equals(snapshot.projectProfile.highwayId, ignoreCase = true)
                    ) {
                        descParts.add("Project ID: ${snapshot.projectProfile.projectId}")
                    }
                    if (snapshot.projectProfile.highwayId.isNotBlank()) {
                        descParts.add("Project: ${snapshot.projectProfile.highwayId}")
                    }
                    if (calibrationSummary != null) {
                        descParts.add(calibrationSummary)
                    }
                    if (weatherSummary != null) {
                        descParts.add(weatherSummary)
                    }
                    val thermalSummary = snapshot.thermalMetadata
                        ?.takeIf { it.isFresh(snapshot.timestamp) }
                        ?.formatExifSummary()
                        ?.takeIf { it.isNotBlank() }
                    if (thermalSummary != null) {
                        descParts.add(thermalSummary)
                    }
                    if (descParts.isNotEmpty()) {
                        exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, descParts.joinToString(" | "))
                    }

                    val userComment = listOfNotNull(
                        snapshot.projectProfile.projectId.takeIf {
                            it.isNotBlank() && !it.equals(snapshot.projectProfile.highwayId, ignoreCase = true)
                        }?.let { "ID:$it" },
                        snapshot.projectProfile.highwayId.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) },
                        snapshot.projectProfile.packageSection.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) },
                        snapshot.displayChainage.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) },
                        resolvedExifSide?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) },
                        snapshot.projectProfile.lane.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) },
                        snapshot.projectProfile.activity.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) },
                        snapshot.projectProfile.subActivity.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }?.let { "($it)" },
                        calibrationSummary,
                        if (locName.isNotBlank() && !locName.equals("None", ignoreCase = true)) locName else null,
                        weatherSummary,
                        thermalSummary
                    ).joinToString(" | ")
                    exif.setAttribute(ExifInterface.TAG_USER_COMMENT, userComment)
                }

                exif.saveAttributes()
            } catch (ignored: Exception) {}

            // Atomic rename or copy
            if (tempFile.renameTo(destinationFile)) {
                return destinationFile.exists() && destinationFile.length() > 0L
            } else {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
                return destinationFile.exists() && destinationFile.length() > 0L
            }
        } catch (e: Exception) {
            try { tempFile.delete() } catch (ignored: Exception) {}
            return false
        }
    }

    private fun setGpsExif(exif: ExifInterface, loc: GeoPoint) {
        val lat = loc.latitude
        val lng = loc.longitude

        val latRef = if (lat >= 0) "N" else "S"
        val lngRef = if (lng >= 0) "E" else "W"

        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, latRef)
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, lngRef)
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, decimalToDms(abs(lat)))
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, decimalToDms(abs(lng)))

        if (loc.altitude != 0.0) {
            val altRef = if (loc.altitude >= 0) "0" else "1"
            exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, altRef)
            exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, "${abs(loc.altitude.toInt())}/1")
        }
    }

    private fun decimalToDms(coord: Double): String {
        val degrees = coord.toInt()
        val minutesDouble = (coord - degrees) * 60.0
        val minutes = minutesDouble.toInt()
        val seconds = (minutesDouble - minutes) * 60.0 * 1000.0
        return "$degrees/1,$minutes/1,${seconds.toInt()}/1000"
    }
}
