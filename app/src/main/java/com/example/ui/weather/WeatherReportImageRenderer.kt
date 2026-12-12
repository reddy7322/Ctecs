package com.example.ui.weather

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.model.WeatherAlertSeverity
import com.example.model.WeatherConditionType
import com.example.model.WindSpeedUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * High-resolution 16:9 dark AMOLED report renderer for CTECS Weather Page screenshots.
 *
 * Produces crisp, anti-aliased 1920x1080 PNG-ready [Bitmap] pages directly on an Android [Canvas]
 * so typography, vector weather icons, charts, and Highway Maintenance Weather Advisories remain
 * razor-sharp without ever clipping, overlapping, or shrinking text to unreadable sizes.
 *
 * Safe to invoke off the main thread (e.g. Dispatchers.Default).
 */
object WeatherReportImageRenderer {

    const val REPORT_WIDTH = 1920
    const val REPORT_HEIGHT = 1080

    // Dark AMOLED CTECS Palette
    private val COLOR_BG = Color.parseColor("#04070D")
    private val COLOR_BG_TOP_GLOW = Color.parseColor("#0B172B")
    private val COLOR_CARD = Color.parseColor("#0B1220")
    private val COLOR_CARD_ELEVATED = Color.parseColor("#101A2D")
    private val COLOR_CARD_BORDER = Color.parseColor("#1E2D45")
    private val COLOR_ROW_ALT = Color.parseColor("#0E1728")
    private val COLOR_DIVIDER = Color.parseColor("#1A2740")

    private val COLOR_CTECS_BLUE = Color.parseColor("#2589FF")
    private val COLOR_CTECS_CYAN = Color.parseColor("#38BDF8")
    private val COLOR_TEXT_PRIMARY = Color.parseColor("#F8FAFC")
    private val COLOR_TEXT_SECONDARY = Color.parseColor("#CBD5E1")
    private val COLOR_TEXT_MUTED = Color.parseColor("#8FA3BF")

    private val COLOR_GREEN = Color.parseColor("#22C55E")
    private val COLOR_GREEN_BG = Color.parseColor("#133324")
    private val COLOR_AMBER = Color.parseColor("#F59E0B")
    private val COLOR_AMBER_BG = Color.parseColor("#35260C")
    private val COLOR_RED = Color.parseColor("#EF4444")
    private val COLOR_RED_BG = Color.parseColor("#38151A")
    private val COLOR_SLATE = Color.parseColor("#94A3B8")
    private val COLOR_SLATE_BG = Color.parseColor("#1B2638")
    private val COLOR_BLUE_BG = Color.parseColor("#112645")
    private val COLOR_TEAL = Color.parseColor("#2DD4BF")

    private val TYPEFACE_REGULAR = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    private val TYPEFACE_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val TYPEFACE_BOLD = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    /**
     * Renders 1 or 2 high-resolution 16:9 pages from a prepared [WeatherReportDataModel].
     */
    fun renderReportPages(model: WeatherReportDataModel): List<Bitmap> {
        val pages = ArrayList<Bitmap>(model.pageCount)
        pages.add(renderPageOne(model))
        if (model.pageCount >= 2) {
            pages.add(renderPageTwo(model))
        }
        return pages
    }

    // -------------------------------------------------------------------------
    // PAGE 1: Current Weather, Rain Monitoring, Sun & Atmosphere, Trend Charts, Hourly Forecast
    // -------------------------------------------------------------------------
    private fun renderPageOne(model: WeatherReportDataModel): Bitmap {
        val bitmap = Bitmap.createBitmap(REPORT_WIDTH, REPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawCanvasBackground(canvas)

        drawReportHeader(
            canvas = canvas,
            model = model,
            subtitle = "HIGHWAY WEATHER INTELLIGENCE REPORT",
            pageNumber = 1,
            totalPages = model.pageCount
        )

        // Row 1: 3 Bento Cards (y = 120..448, height = 328)
        val row1Top = 120f
        val row1Bottom = 448f
        drawCurrentWeatherCard(canvas, RectF(28f, row1Top, 770f, row1Bottom), model)
        drawRainMonitoringCard(canvas, RectF(784f, row1Top, 1366f, row1Bottom), model)
        drawSunAndAtmosphereCard(canvas, RectF(1380f, row1Top, 1892f, row1Bottom), model)

        // Row 2: 3 Trend Charts (y = 462..674, height = 212)
        val row2Top = 462f
        val row2Bottom = 674f
        drawTemperatureTrendChartCard(canvas, RectF(28f, row2Top, 640f, row2Bottom), model)
        drawWindTrendChartCard(canvas, RectF(654f, row2Top, 1266f, row2Bottom), model)
        drawHumidityCloudChartCard(canvas, RectF(1280f, row2Top, 1892f, row2Bottom), model)

        // Row 3: Detailed Hourly Forecast Table (y = 688..1014, height = 326)
        drawHourlyForecastCard(canvas, RectF(28f, 688f, 1892f, 1014f), model)

        drawReportFooter(canvas, model, pageNumber = 1, totalPages = model.pageCount)
        return bitmap
    }

    // -------------------------------------------------------------------------
    // PAGE 2: Extended Daily Forecast, Daily Comparison Chart, Project Metadata, Highway Advisory
    // -------------------------------------------------------------------------
    private fun renderPageTwo(model: WeatherReportDataModel): Bitmap {
        val bitmap = Bitmap.createBitmap(REPORT_WIDTH, REPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawCanvasBackground(canvas)

        drawReportHeader(
            canvas = canvas,
            model = model,
            subtitle = "EXTENDED FORECAST & HIGHWAY SITE WEATHER ADVISORY",
            pageNumber = 2,
            totalPages = model.pageCount
        )

        // Left Column (x = 28..958, width = 930)
        drawForecastDistinctionStrip(canvas, RectF(28f, 120f, 958f, 158f))
        drawDailyComparisonChartCard(canvas, RectF(28f, 170f, 958f, 418f), model)
        drawDailyForecastTableCard(canvas, RectF(28f, 432f, 958f, 1014f), model)

        // Right Column (x = 974..1892, width = 918)
        drawProjectAndLocationCard(canvas, RectF(974f, 120f, 1892f, 294f), model)
        drawHighwayAdvisoryCard(canvas, RectF(974f, 308f, 1892f, 922f), model)
        drawEngineeringDisclaimerCard(canvas, RectF(974f, 934f, 1892f, 1014f), model.engineeringDisclaimer)

        drawReportFooter(canvas, model, pageNumber = 2, totalPages = model.pageCount)
        return bitmap
    }

    // -------------------------------------------------------------------------
    // SHARED CHROME: Background, Header, Footer
    // -------------------------------------------------------------------------
    private fun drawCanvasBackground(canvas: Canvas) {
        canvas.drawColor(COLOR_BG)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, REPORT_HEIGHT.toFloat(),
                intArrayOf(COLOR_BG_TOP_GLOW, COLOR_BG, COLOR_BG),
                floatArrayOf(0f, 0.28f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, REPORT_WIDTH.toFloat(), REPORT_HEIGHT.toFloat(), bgPaint)

        // Subtle CTECS blue ambient aura in top-left and top-right corners
        val glowLeft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                220f, 60f, 520f,
                intArrayOf(Color.argb(38, 37, 137, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, 800f, 460f, glowLeft)

        val glowRight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                1720f, 80f, 460f,
                intArrayOf(Color.argb(28, 56, 189, 248), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(1200f, 0f, REPORT_WIDTH.toFloat(), 440f, glowRight)
    }

    private fun drawReportHeader(
        canvas: Canvas,
        model: WeatherReportDataModel,
        subtitle: String,
        pageNumber: Int,
        totalPages: Int
    ) {
        val rect = RectF(28f, 22f, 1892f, 106f)
        val headerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                Color.parseColor("#0D182C"), Color.parseColor("#091120"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, 16f, 16f, headerBg)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            color = Color.parseColor("#233A5E")
        }
        canvas.drawRoundRect(rect, 16f, 16f, borderPaint)

        // Left CTECS Blue Accent Stripe
        val accentStripe = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE }
        canvas.drawRoundRect(RectF(rect.left + 2f, rect.top + 12f, rect.left + 8f, rect.bottom - 12f), 3f, 3f, accentStripe)

        // CTECS Brand Pill
        val brandPill = RectF(rect.left + 22f, rect.top + 13f, rect.left + 122f, rect.top + 45f)
        val pillGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                brandPill.left, brandPill.top, brandPill.right, brandPill.bottom,
                COLOR_CTECS_BLUE, Color.parseColor("#1D4ED8"), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(brandPill, 8f, 8f, pillGrad)
        val brandPaint = textPaint(19f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER)
        canvas.drawText("CTECS", brandPill.centerX(), brandPill.centerY() + 6.5f, brandPaint)

        // Main Title
        val titlePaint = textPaint(22f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, subtitle, rect.left + 136f, rect.top + 37f, 960f, titlePaint)

        // Second Row: Project, Chainage, Side, Location, GPS
        val info = model.projectInfo
        val contextParts = buildList {
            if (info.projectName != "N/A") add("Project: ${info.projectName}")
            if (info.projectId != "N/A") add("ID: ${info.projectId}")
            if (info.chainageText != "N/A") {
                val side = if (info.sideText != "N/A") " (${info.sideText})" else ""
                add("CH: ${info.chainageText}$side")
            }
            if (info.locationName != "N/A") add("Loc: ${info.locationName}")
            if (info.gpsLocationText != "N/A") add("GPS: ${info.gpsLocationText}")
        }
        val metaLine = if (contextParts.isNotEmpty()) {
            contextParts.joinToString("  •  ")
        } else {
            "Location: N/A  •  Project: N/A"
        }
        val metaPaint = textPaint(13.5f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM)
        drawTextEllipsized(canvas, metaLine, rect.left + 22f, rect.bottom - 14f, 1180f, metaPaint)

        // Right Status & Page Badges
        val (statusBg, statusFg) = when (info.statusBadge) {
            "LIVE" -> COLOR_GREEN_BG to COLOR_GREEN
            "CACHED", "STALE" -> COLOR_AMBER_BG to COLOR_AMBER
            else -> COLOR_SLATE_BG to COLOR_SLATE
        }
        val pageLabel = "PAGE $pageNumber OF $totalPages"
        val pageBadgeWidth = drawPillBadge(
            canvas = canvas,
            text = pageLabel,
            rightX = rect.right - 18f,
            centerY = rect.top + 29f,
            bgColor = COLOR_BLUE_BG,
            textColor = COLOR_CTECS_CYAN,
            borderColor = Color.parseColor("#24528A"),
            fontSize = 12.5f
        )
        drawPillBadge(
            canvas = canvas,
            text = "● ${info.statusBadge}",
            rightX = rect.right - 18f - pageBadgeWidth - 10f,
            centerY = rect.top + 29f,
            bgColor = statusBg,
            textColor = statusFg,
            borderColor = statusFg,
            fontSize = 12.5f
        )

        // Right Bottom Row: Report Generation & Data Update Time
        val rightMeta = "Generated: ${info.reportDateTimeText}   |   Updated: ${info.lastUpdatedText}"
        val rightMetaPaint = textPaint(12.5f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.RIGHT)
        drawTextEllipsizedRight(canvas, rightMeta, rect.right - 18f, rect.bottom - 14f, 640f, rightMetaPaint)
    }

    private fun drawReportFooter(
        canvas: Canvas,
        model: WeatherReportDataModel,
        pageNumber: Int,
        totalPages: Int
    ) {
        val top = 1026f
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_DIVIDER
            strokeWidth = 1f
        }
        canvas.drawLine(28f, top, 1892f, top, linePaint)

        val info = model.projectInfo
        val leftText = "Obs Location: ${info.observationLocationText}   •   Obs Time: ${info.observationTimeText}   •   Source: ${info.dataSourceText}"
        val leftPaint = textPaint(12f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR)
        drawTextEllipsized(canvas, leftText, 28f, 1052f, 1240f, leftPaint)

        val rightText = "Forecast: ${info.forecastPeriodText}   •   CTECS Weather Report ($pageNumber/$totalPages)"
        val rightPaint = textPaint(12f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM, Paint.Align.RIGHT)
        drawTextEllipsizedRight(canvas, rightText, 1892f, 1052f, 600f, rightPaint)
    }

    // -------------------------------------------------------------------------
    // PAGE 1 — CARD 1: CURRENT WEATHER (Complete Details)
    // -------------------------------------------------------------------------
    private fun drawCurrentWeatherCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val cur = model.currentDetails

        drawSectionHeader(
            canvas = canvas,
            title = "CURRENT WEATHER",
            x = rect.left + 18f,
            y = rect.top + 30f,
            badgeText = if (cur.hasObservation) "LIVE OBSERVATION" else "DATA UNAVAILABLE",
            badgeBg = if (cur.hasObservation) COLOR_BLUE_BG else COLOR_SLATE_BG,
            badgeFg = if (cur.hasObservation) COLOR_CTECS_CYAN else COLOR_SLATE,
            rightX = rect.right - 18f
        )

        // Hero Row (y = top + 46 .. top + 132)
        val iconCx = rect.left + 62f
        val iconCy = rect.top + 92f
        drawWeatherVectorIcon(canvas, cur.condition, cur.isDay, cur.isHeavyRain, iconCx, iconCy, 34f)

        val tempPaint = textPaint(56f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, cur.temperatureText, rect.left + 112f, rect.top + 106f, 200f, tempPaint)

        val condPaint = textPaint(20f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, cur.conditionLabel, rect.left + 322f, rect.top + 76f, 250f, condPaint)

        val subPaint = textPaint(14f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM)
        val feelsMinMax = "Feels ${cur.feelsLikeText}   •   Min/Max ${cur.todayMinMaxText}"
        drawTextEllipsized(canvas, feelsMinMax, rect.left + 322f, rect.top + 101f, 400f, subPaint)

        val rainInline = "Rain Prob: ${cur.rainProbText}   •   Rainfall: ${cur.expectedRainfallText}"
        val rainInlinePaint = textPaint(13.5f, COLOR_CTECS_CYAN, TYPEFACE_MEDIUM)
        drawTextEllipsized(canvas, rainInline, rect.left + 322f, rect.top + 123f, 400f, rainInlinePaint)

        // 5-col x 2-row Metric Grid (y = top + 140 .. top + 266)
        val metrics = listOf(
            Triple("HUMIDITY", cur.humidityText, COLOR_TEXT_PRIMARY),
            Triple("WIND & DIR", cur.windSpeedDirText, COLOR_TEXT_PRIMARY),
            Triple("WIND GUSTS", cur.windGustsText, COLOR_TEXT_PRIMARY),
            Triple("PRESSURE", cur.pressureText, COLOR_TEXT_PRIMARY),
            Triple("VISIBILITY", cur.visibilityText, COLOR_TEXT_PRIMARY),
            Triple("CLOUD COVER", cur.cloudCoverText, COLOR_TEXT_PRIMARY),
            Triple("UV INDEX", cur.uvIndexText, uvColor(cur.uvRiskLevel)),
            Triple("DEW POINT", cur.dewPointText, COLOR_TEXT_PRIMARY),
            Triple("RAIN CHANCE", cur.rainProbText, COLOR_CTECS_CYAN),
            Triple("EXPECTED RAIN", cur.expectedRainfallText, COLOR_CTECS_CYAN)
        )

        val gridLeft = rect.left + 16f
        val gridTop = rect.top + 140f
        val gap = 8f
        val cols = 5
        val tileW = (rect.width() - 32f - gap * (cols - 1)) / cols
        val tileH = 58f

        metrics.forEachIndexed { idx, (label, value, valueColor) ->
            val col = idx % cols
            val row = idx / cols
            val left = gridLeft + col * (tileW + gap)
            val top = gridTop + row * (tileH + gap)
            val tile = RectF(left, top, left + tileW, top + tileH)
            drawMiniMetricTile(canvas, tile, label, value, valueColor)
        }

        // Bottom Alerts Strip (y = top + 276 .. bottom - 12)
        val alertRect = RectF(rect.left + 16f, rect.top + 274f, rect.right - 16f, rect.bottom - 12f)
        val topAlert = cur.alerts.firstOrNull()
        if (topAlert != null) {
            val isSevere = topAlert.severity == WeatherAlertSeverity.SEVERE
            val bg = if (isSevere) COLOR_RED_BG else COLOR_AMBER_BG
            val fg = if (isSevere) COLOR_RED else COLOR_AMBER
            drawSubPanel(canvas, alertRect, bg, fg, 10f)
            val alertBadge = if (cur.alerts.size > 1) "ALERT (1/${cur.alerts.size})" else "WEATHER ALERT"
            val badgePaint = textPaint(11.5f, fg, TYPEFACE_BOLD)
            canvas.drawText(alertBadge, alertRect.left + 12f, alertRect.centerY() + 4f, badgePaint)
            val msgPaint = textPaint(13f, COLOR_TEXT_PRIMARY, TYPEFACE_MEDIUM)
            val msg = "${topAlert.title}: ${topAlert.description}"
            drawTextEllipsized(canvas, msg, alertRect.left + 132f, alertRect.centerY() + 4.5f, alertRect.width() - 144f, msgPaint)
        } else {
            val bg = if (cur.hasObservation) COLOR_CARD_ELEVATED else COLOR_AMBER_BG
            val border = if (cur.hasObservation) COLOR_CARD_BORDER else COLOR_AMBER
            drawSubPanel(canvas, alertRect, bg, border, 10f)
            val text = if (cur.hasObservation) {
                "✓ No active severe weather alerts reported for current observation window"
            } else {
                "⚠ ${cur.statusHeadline}"
            }
            val msgPaint = textPaint(
                13f,
                if (cur.hasObservation) COLOR_GREEN else COLOR_AMBER,
                TYPEFACE_MEDIUM
            )
            drawTextEllipsized(canvas, text, alertRect.left + 12f, alertRect.centerY() + 4.5f, alertRect.width() - 24f, msgPaint)
        }
    }

    // -------------------------------------------------------------------------
    // PAGE 1 — CARD 2: RAIN MONITORING + HOURLY RAIN CHART
    // -------------------------------------------------------------------------
    private fun drawRainMonitoringCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val rain = model.rainSummary

        val (badgeBg, badgeFg) = when {
            rain.statusBadge.contains("HEAVY") -> COLOR_RED_BG to COLOR_RED
            rain.statusBadge.contains("ACTIVE") || rain.statusBadge.contains("EXPECTED") -> COLOR_AMBER_BG to COLOR_AMBER
            rain.statusBadge == "N/A" -> COLOR_SLATE_BG to COLOR_SLATE
            else -> COLOR_GREEN_BG to COLOR_GREEN
        }

        drawSectionHeader(
            canvas = canvas,
            title = "RAIN MONITORING",
            x = rect.left + 18f,
            y = rect.top + 30f,
            badgeText = rain.statusBadge,
            badgeBg = badgeBg,
            badgeFg = badgeFg,
            rightX = rect.right - 18f
        )

        // Status Headline
        val statusPaint = textPaint(14.5f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, rain.currentRainfallStatus, rect.left + 18f, rect.top + 56f, rect.width() - 36f, statusPaint)

        // 2x2 Key Rain Telemetry Tiles (y = top + 66 .. top + 162)
        val gap = 8f
        val tileW = (rect.width() - 36f - gap) / 2f
        val tileH = 44f
        val items = listOf(
            "PEAK PROBABILITY" to rain.rainProbabilityText,
            "EXPECTED RAINFALL" to rain.expectedRainfallText,
            "RAIN START / STOP" to rain.startStopEstimateText,
            "RECENT RAINFALL" to rain.recentRainfallText
        )
        items.forEachIndexed { idx, (lbl, valTxt) ->
            val col = idx % 2
            val row = idx / 2
            val l = rect.left + 18f + col * (tileW + gap)
            val t = rect.top + 66f + row * (tileH + 6f)
            drawMiniMetricTile(canvas, RectF(l, t, l + tileW, t + tileH), lbl, valTxt, COLOR_TEXT_PRIMARY, compact = true)
        }

        // Daily Rainfall Summary Line
        val dailyPaint = textPaint(12f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM)
        drawTextEllipsized(
            canvas,
            "Daily Summary: ${rain.dailyRainfallSummaryText}",
            rect.left + 18f,
            rect.top + 178f,
            rect.width() - 36f,
            dailyPaint
        )

        // Compact Hourly Rain Probability & Rainfall Bar Chart
        val hasAlert = !rain.rainAlertText.isNullOrBlank()
        val chartBottom = if (hasAlert) rect.bottom - 44f else rect.bottom - 12f
        val chartRect = RectF(rect.left + 18f, rect.top + 188f, rect.right - 18f, chartBottom)
        drawHourlyRainMiniChart(canvas, chartRect, model.chartHours.take(12))

        if (hasAlert) {
            val warnRect = RectF(rect.left + 18f, rect.bottom - 38f, rect.right - 18f, rect.bottom - 10f)
            drawSubPanel(canvas, warnRect, COLOR_AMBER_BG, COLOR_AMBER, 8f)
            val wPaint = textPaint(11.5f, COLOR_AMBER, TYPEFACE_BOLD)
            drawTextEllipsized(canvas, "⚠ ${rain.rainAlertText}", warnRect.left + 10f, warnRect.centerY() + 4f, warnRect.width() - 20f, wPaint)
        }
    }

    private fun drawHourlyRainMiniChart(
        canvas: Canvas,
        rect: RectF,
        hours: List<WeatherReportHourlyRow>
    ) {
        drawSubPanel(canvas, rect, COLOR_CARD_ELEVATED, COLOR_CARD_BORDER, 10f)

        val titlePaint = textPaint(11f, COLOR_TEXT_MUTED, TYPEFACE_BOLD)
        canvas.drawText("HOURLY RAIN PROB (%) & RAINFALL (mm)", rect.left + 10f, rect.top + 16f, titlePaint)

        if (hours.isEmpty()) {
            val emptyPaint = textPaint(12.5f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.CENTER)
            canvas.drawText("Hourly rain chart unavailable", rect.centerX(), rect.centerY() + 8f, emptyPaint)
            return
        }

        val plotLeft = rect.left + 12f
        val plotRight = rect.right - 12f
        val plotTop = rect.top + 28f
        val plotBottom = rect.bottom - 20f
        val plotH = max(16f, plotBottom - plotTop)

        // Baseline & 50% dotted reference line
        val refPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#223452")
            strokeWidth = 1f
            pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f)
        }
        canvas.drawLine(plotLeft, plotTop + plotH * 0.5f, plotRight, plotTop + plotH * 0.5f, refPaint)

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1f
        }
        canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, basePaint)

        val slotW = (plotRight - plotLeft) / hours.size
        val barW = min(22f, slotW * 0.54f)
        val lblPaint = textPaint(10f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.CENTER)
        val valPaint = textPaint(9.5f, COLOR_CTECS_CYAN, TYPEFACE_BOLD, Paint.Align.CENTER)

        hours.forEachIndexed { idx, row ->
            val cx = plotLeft + slotW * (idx + 0.5f)
            val frac = (row.rainProbPercent / 100f).coerceIn(0f, 1f)
            val barH = max(if (row.rainProbPercent > 0) 4f else 1.5f, plotH * frac)
            val barRect = RectF(cx - barW / 2f, plotBottom - barH, cx + barW / 2f, plotBottom)

            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = when {
                    row.rainProbPercent >= 70 || row.rainfallMm >= 3.0 -> COLOR_AMBER
                    row.rainProbPercent >= 35 -> COLOR_CTECS_BLUE
                    else -> Color.parseColor("#2A4E7C")
                }
            }
            canvas.drawRoundRect(barRect, 3f, 3f, barPaint)

            if (row.rainProbPercent >= 20 || row.rainfallMm >= 0.2) {
                val topLbl = if (row.rainfallMm >= 0.2) {
                    String.format(Locale.US, "%.1f", row.rainfallMm)
                } else {
                    "${row.rainProbPercent}%"
                }
                canvas.drawText(topLbl, cx, max(plotTop + 7f, barRect.top - 3f), valPaint)
            }

            if (idx % 2 == 0 || hours.size <= 8) {
                canvas.drawText(row.timeLabel.replace(":00", ""), cx, rect.bottom - 5f, lblPaint)
            }
        }
    }

    // -------------------------------------------------------------------------
    // PAGE 1 — CARD 3: SUN & ATMOSPHERIC INFORMATION
    // -------------------------------------------------------------------------
    private fun drawSunAndAtmosphereCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val sun = model.sunAtmosphere

        drawSectionHeader(
            canvas = canvas,
            title = "SUN & ATMOSPHERE",
            x = rect.left + 18f,
            y = rect.top + 30f,
            badgeText = "DAYLIGHT ${sun.daylightDurationText}",
            badgeBg = COLOR_BLUE_BG,
            badgeFg = COLOR_CTECS_CYAN,
            rightX = rect.right - 18f
        )

        // Sun Arc Graphic Box (y = top + 46 .. top + 148)
        val arcBox = RectF(rect.left + 18f, rect.top + 46f, rect.right - 18f, rect.top + 148f)
        drawSubPanel(canvas, arcBox, COLOR_CARD_ELEVATED, COLOR_CARD_BORDER, 12f)

        val horizonY = arcBox.bottom - 28f
        val arcLeft = arcBox.left + 68f
        val arcRight = arcBox.right - 68f
        val arcRx = (arcRight - arcLeft) / 2f
        val arcRy = 52f
        val arcCx = (arcLeft + arcRight) / 2f

        // Horizon line
        val horizonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1.2f
        }
        canvas.drawLine(arcBox.left + 18f, horizonY, arcBox.right - 18f, horizonY, horizonPaint)

        // Dotted full track
        val arcOval = RectF(arcCx - arcRx, horizonY - arcRy, arcCx + arcRx, horizonY + arcRy)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = Color.parseColor("#2A3E5E")
            pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
        }
        canvas.drawArc(arcOval, 180f, 180f, false, trackPaint)

        // Progress arc + sun dot
        val progress = sun.sunProgressFraction
        if (progress != null) {
            val sweep = 180f * progress.coerceIn(0f, 1f)
            val progPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3.2f
                color = COLOR_AMBER
            }
            canvas.drawArc(arcOval, 180f, sweep, false, progPaint)

            val angleRad = Math.toRadians((180.0 + sweep))
            val sx = arcCx + (arcRx * cos(angleRad)).toFloat()
            val sy = horizonY + (arcRy * sin(angleRad)).toFloat()
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 245, 158, 11) }
            canvas.drawCircle(sx, sy, 12f, glow)
            val sunDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FDE047") }
            canvas.drawCircle(sx, sy, 6.5f, sunDot)
        }

        // Sunrise / Sunset / Daylight labels
        val smallLbl = textPaint(10.5f, COLOR_TEXT_MUTED, TYPEFACE_BOLD)
        val smallVal = textPaint(13f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        canvas.drawText("SUNRISE", arcBox.left + 14f, horizonY + 11f, smallLbl)
        canvas.drawText(sun.sunriseText, arcBox.left + 14f, horizonY + 24f, smallVal)

        val rightLbl = textPaint(10.5f, COLOR_TEXT_MUTED, TYPEFACE_BOLD, Paint.Align.RIGHT)
        val rightVal = textPaint(13f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.RIGHT)
        canvas.drawText("SUNSET", arcBox.right - 14f, horizonY + 11f, rightLbl)
        canvas.drawText(sun.sunsetText, arcBox.right - 14f, horizonY + 24f, rightVal)

        val centerLbl = textPaint(11f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM, Paint.Align.CENTER)
        val centerVal = textPaint(14f, COLOR_AMBER, TYPEFACE_BOLD, Paint.Align.CENTER)
        canvas.drawText("DAYLIGHT", arcCx, horizonY - 22f, centerLbl)
        canvas.drawText(sun.daylightDurationText, arcCx, horizonY - 6f, centerVal)

        // 2-col x 3-row Atmospheric Grid (y = top + 158 .. bottom - 12)
        val atmoItems = listOf(
            Triple("UV INDEX / RISK", "${sun.uvIndexText} (${sun.uvRiskLevel})", uvColor(sun.uvRiskLevel)),
            Triple("DEW POINT", sun.dewPointText, COLOR_TEXT_PRIMARY),
            Triple("PRESSURE", sun.pressureText, COLOR_TEXT_PRIMARY),
            Triple("VISIBILITY", sun.visibilityText, COLOR_TEXT_PRIMARY),
            Triple("CLOUD COVER", sun.cloudCoverText, COLOR_TEXT_PRIMARY),
            Triple("MOONRISE / SET", "${sun.moonriseText} / ${sun.moonsetText}", COLOR_TEXT_MUTED)
        )
        val gap = 8f
        val tileW = (rect.width() - 36f - gap) / 2f
        val tileH = 48f
        atmoItems.forEachIndexed { idx, (lbl, valTxt, colr) ->
            val col = idx % 2
            val row = idx / 2
            val l = rect.left + 18f + col * (tileW + gap)
            val t = rect.top + 158f + row * (tileH + 7f)
            drawMiniMetricTile(canvas, RectF(l, t, l + tileW, t + tileH), lbl, valTxt, colr, compact = true)
        }
    }

    // -------------------------------------------------------------------------
    // PAGE 1 — ROW 2: 3 WEATHER TREND CHARTS
    // -------------------------------------------------------------------------
    private fun drawTemperatureTrendChartCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val hours = model.chartHours.take(18)
        val unit = model.snapshot.settings.temperatureUnit

        drawSectionHeader(
            canvas = canvas,
            title = "TEMPERATURE TREND",
            x = rect.left + 16f,
            y = rect.top + 28f,
            badgeText = "ACTUAL • FEELS LIKE",
            badgeBg = COLOR_CARD_ELEVATED,
            badgeFg = COLOR_AMBER,
            rightX = rect.right - 16f
        )

        if (hours.size < 2) {
            drawEmptyChartMessage(canvas, rect, "Hourly temperature trend unavailable")
            return
        }

        val plot = RectF(rect.left + 44f, rect.top + 46f, rect.right - 18f, rect.bottom - 28f)
        val temps = hours.map { it.tempC }
        val feels = hours.map { it.feelsLikeC }
        val minVal = (min(temps.min(), feels.min()) - 2.0)
        val maxVal = (max(temps.max(), feels.max()) + 2.0).coerceAtLeast(minVal + 4.0)

        drawHorizontalGridLines(canvas, plot, 3) { frac ->
            val v = maxVal - (maxVal - minVal) * frac
            unit.format(v)
        }

        // Feels-like secondary dashed curve
        drawSeriesLine(
            canvas = canvas,
            plot = plot,
            values = feels,
            minVal = minVal,
            maxVal = maxVal,
            strokeColor = COLOR_CTECS_CYAN,
            strokeWidth = 2f,
            dashed = true,
            fillArea = false
        )

        // Primary temperature curve + soft gradient area
        drawSeriesLine(
            canvas = canvas,
            plot = plot,
            values = temps,
            minVal = minVal,
            maxVal = maxVal,
            strokeColor = COLOR_AMBER,
            strokeWidth = 3f,
            dashed = false,
            fillArea = true,
            areaTopColor = Color.argb(64, 245, 158, 11)
        )

        // Annotate peak & trough + X axis time labels
        drawSeriesPeakAndTroughDots(canvas, plot, temps, minVal, maxVal, COLOR_AMBER) { unit.format(it) }
        drawChartTimeAxis(canvas, plot, hours)
    }

    private fun drawWindTrendChartCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val hours = model.chartHours.take(18)
        val windUnit = model.snapshot.settings.windSpeedUnit

        drawSectionHeader(
            canvas = canvas,
            title = "WIND SPEED & GUSTS",
            x = rect.left + 16f,
            y = rect.top + 28f,
            badgeText = "40 KM/H WORK LIMIT",
            badgeBg = COLOR_CARD_ELEVATED,
            badgeFg = COLOR_CTECS_CYAN,
            rightX = rect.right - 16f
        )

        if (hours.size < 2) {
            drawEmptyChartMessage(canvas, rect, "Hourly wind speed trend unavailable")
            return
        }

        val plot = RectF(rect.left + 50f, rect.top + 46f, rect.right - 18f, rect.bottom - 28f)
        val speeds = hours.map { it.windSpeedKmh }
        val gusts = hours.map { it.windGustsKmh }
        val minVal = 0.0
        val maxVal = max(45.0, (gusts.max() * 1.15))

        drawHorizontalGridLines(canvas, plot, 3) { frac ->
            val v = maxVal - (maxVal - minVal) * frac
            val converted = when (windUnit) {
                WindSpeedUnit.KMH -> v
                WindSpeedUnit.MS -> v / 3.6
                WindSpeedUnit.MPH -> v * 0.621371
            }
            String.format(Locale.US, "%.0f", converted)
        }

        // 40 km/h operational threshold line
        val limitY = valueToY(40.0, minVal, maxVal, plot)
        val limitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 239, 68, 68)
            strokeWidth = 1.4f
            pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
        }
        canvas.drawLine(plot.left, limitY, plot.right, limitY, limitPaint)

        // Gusts dashed curve
        drawSeriesLine(
            canvas = canvas,
            plot = plot,
            values = gusts,
            minVal = minVal,
            maxVal = maxVal,
            strokeColor = COLOR_AMBER,
            strokeWidth = 2f,
            dashed = true,
            fillArea = false
        )

        // Wind speed primary curve
        drawSeriesLine(
            canvas = canvas,
            plot = plot,
            values = speeds,
            minVal = minVal,
            maxVal = maxVal,
            strokeColor = COLOR_CTECS_CYAN,
            strokeWidth = 3f,
            dashed = false,
            fillArea = true,
            areaTopColor = Color.argb(58, 56, 189, 248)
        )

        drawSeriesPeakAndTroughDots(canvas, plot, speeds, minVal, maxVal, COLOR_CTECS_CYAN) { windUnit.format(it) }
        drawChartTimeAxis(canvas, plot, hours)
    }

    private fun drawHumidityCloudChartCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val hours = model.chartHours.take(18)

        drawSectionHeader(
            canvas = canvas,
            title = "HUMIDITY & CLOUD COVER",
            x = rect.left + 16f,
            y = rect.top + 28f,
            badgeText = "HUMIDITY • CLOUD %",
            badgeBg = COLOR_CARD_ELEVATED,
            badgeFg = COLOR_TEAL,
            rightX = rect.right - 16f
        )

        if (hours.size < 2) {
            drawEmptyChartMessage(canvas, rect, "Hourly humidity trend unavailable")
            return
        }

        val plot = RectF(rect.left + 44f, rect.top + 46f, rect.right - 18f, rect.bottom - 28f)
        val humidities = hours.map { it.humidityPercent.toDouble() }
        val clouds = hours.mapNotNull { it.cloudCoverPercent?.toDouble() }

        drawHorizontalGridLines(canvas, plot, 3) { frac ->
            "${((1f - frac) * 100f).roundToInt()}%"
        }

        // Cloud cover subtle background bars (only if real data present)
        if (clouds.size == hours.size) {
            val step = plot.width() / hours.size
            val barW = min(14f, step * 0.48f)
            val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(54, 148, 163, 184) }
            hours.forEachIndexed { idx, row ->
                val pct = (row.cloudCoverPercent ?: 0).coerceIn(0, 100)
                val x = plot.left + step * (idx + 0.5f)
                val y = valueToY(pct.toDouble(), 0.0, 100.0, plot)
                canvas.drawRoundRect(RectF(x - barW / 2f, y, x + barW / 2f, plot.bottom), 2f, 2f, cloudPaint)
            }
        }

        // Humidity curve
        drawSeriesLine(
            canvas = canvas,
            plot = plot,
            values = humidities,
            minVal = 0.0,
            maxVal = 100.0,
            strokeColor = COLOR_TEAL,
            strokeWidth = 3f,
            dashed = false,
            fillArea = true,
            areaTopColor = Color.argb(56, 45, 212, 191)
        )

        drawSeriesPeakAndTroughDots(canvas, plot, humidities, 0.0, 100.0, COLOR_TEAL) { "${it.roundToInt()}%" }
        drawChartTimeAxis(canvas, plot, hours)
    }

    // -------------------------------------------------------------------------
    // PAGE 1 — ROW 3: DETAILED HOURLY FORECAST TABLE
    // -------------------------------------------------------------------------
    private fun drawHourlyForecastCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val rows = model.hourlyRows

        drawSectionHeader(
            canvas = canvas,
            title = "HOURLY WEATHER FORECAST",
            x = rect.left + 18f,
            y = rect.top + 28f,
            badgeText = if (rows.isNotEmpty()) "FORECAST PROJECTION • NEXT ${rows.size} HOURS" else "FORECAST UNAVAILABLE",
            badgeBg = COLOR_BLUE_BG,
            badgeFg = COLOR_CTECS_CYAN,
            rightX = rect.right - 18f
        )

        if (rows.isEmpty()) {
            val emptyPaint = textPaint(15f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM, Paint.Align.CENTER)
            canvas.drawText(
                "Hourly weather forecast data is currently unavailable (offline or awaiting GPS lock).",
                rect.centerX(),
                rect.centerY() + 14f,
                emptyPaint
            )
            return
        }

        val tableLeft = rect.left + 16f
        val tableRight = rect.right - 16f
        val tableTop = rect.top + 42f
        val tableBottom = rect.bottom - 12f

        val labelColW = 114f
        val cols = rows.size
        val colW = (tableRight - tableLeft - labelColW) / cols

        // Row vertical bands (8 rows)
        val rowSpecs = listOf(
            "TIME" to 30f,
            "CONDITION" to 62f,
            "TEMP" to 30f,
            "FEELS LIKE" to 26f,
            "RAIN PROB" to 28f,
            "RAINFALL" to 26f,
            "WIND" to 32f,
            "HUMID / CLD" to 34f
        )
        val totalSpecH = rowSpecs.sumOf { it.second.toDouble() }.toFloat()
        val scaleY = (tableBottom - tableTop) / totalSpecH

        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_DIVIDER
            strokeWidth = 1f
        }
        val rowAltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_ROW_ALT }

        // Draw row bands and left header labels
        var curY = tableTop
        val rowTops = FloatArray(rowSpecs.size)
        val rowHeights = FloatArray(rowSpecs.size)
        rowSpecs.forEachIndexed { rIdx, (lbl, rawH) ->
            val h = rawH * scaleY
            rowTops[rIdx] = curY
            rowHeights[rIdx] = h
            if (rIdx % 2 == 1) {
                canvas.drawRect(tableLeft, curY, tableRight, curY + h, rowAltPaint)
            }
            if (rIdx > 0) {
                canvas.drawLine(tableLeft, curY, tableRight, curY, dividerPaint)
            }
            val lblPaint = textPaint(11f, COLOR_TEXT_MUTED, TYPEFACE_BOLD)
            canvas.drawText(lbl, tableLeft + 8f, curY + h * 0.5f + 4f, lblPaint)
            curY += h
        }

        // Draw each hourly column
        rows.forEachIndexed { cIdx, row ->
            val colLeft = tableLeft + labelColW + cIdx * colW
            val cx = colLeft + colW / 2f
            canvas.drawLine(colLeft, tableTop, colLeft, tableBottom, dividerPaint)

            // 0: Time
            val timePaint = textPaint(13f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER)
            canvas.drawText(row.timeLabel, cx, rowTops[0] + rowHeights[0] * 0.5f + 4.5f, timePaint)

            // 1: Weather Icon + Short Condition
            drawWeatherVectorIcon(
                canvas = canvas,
                condition = row.condition,
                isDay = row.isDay,
                isHeavyRain = row.isHeavyRain,
                cx = cx,
                cy = rowTops[1] + rowHeights[1] * 0.38f,
                radius = 14f
            )
            val condPaint = textPaint(10.5f, COLOR_TEXT_SECONDARY, TYPEFACE_REGULAR, Paint.Align.CENTER)
            drawTextEllipsizedCenter(canvas, row.conditionLabel, cx, rowTops[1] + rowHeights[1] - 7f, colW - 8f, condPaint)

            // 2: Temp
            val tempPaint = textPaint(15f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER)
            canvas.drawText(row.tempText, cx, rowTops[2] + rowHeights[2] * 0.5f + 5f, tempPaint)

            // 3: Feels-Like
            val feelsPaint = textPaint(12f, COLOR_TEXT_SECONDARY, TYPEFACE_REGULAR, Paint.Align.CENTER)
            canvas.drawText(row.feelsLikeText, cx, rowTops[3] + rowHeights[3] * 0.5f + 4f, feelsPaint)

            // 4: Rain Prob
            val rainColor = when {
                row.rainProbPercent >= 65 -> COLOR_AMBER
                row.rainProbPercent >= 30 -> COLOR_CTECS_CYAN
                else -> COLOR_TEXT_MUTED
            }
            val rainProbPaint = textPaint(12.5f, rainColor, TYPEFACE_BOLD, Paint.Align.CENTER)
            canvas.drawText("${row.rainProbPercent}%", cx, rowTops[4] + rowHeights[4] * 0.5f + 4.5f, rainProbPaint)

            // 5: Expected Rainfall
            val mmColor = if (row.rainfallMm >= 0.2) COLOR_CTECS_CYAN else COLOR_TEXT_MUTED
            val mmPaint = textPaint(11.5f, mmColor, TYPEFACE_MEDIUM, Paint.Align.CENTER)
            canvas.drawText(row.rainfallText, cx, rowTops[5] + rowHeights[5] * 0.5f + 4f, mmPaint)

            // 6: Wind Speed & Direction
            val windColor = if (row.windSpeedKmh >= 40.0) COLOR_RED else COLOR_TEXT_SECONDARY
            val windPaint = textPaint(11.5f, windColor, TYPEFACE_MEDIUM, Paint.Align.CENTER)
            drawTextEllipsizedCenter(canvas, row.windText, cx, rowTops[6] + rowHeights[6] * 0.5f + 4f, colW - 8f, windPaint)

            // 7: Humidity & Cloud Cover
            val humCloudPaint = textPaint(11f, COLOR_TEXT_SECONDARY, TYPEFACE_REGULAR, Paint.Align.CENTER)
            drawTextEllipsizedCenter(
                canvas,
                "${row.humidityText} / ${row.cloudCoverText}",
                cx,
                rowTops[7] + rowHeights[7] * 0.5f + 4f,
                colW - 8f,
                humCloudPaint
            )
        }
    }

    // -------------------------------------------------------------------------
    // PAGE 2 — LEFT: FORECAST DISTINCTION, DAILY COMPARISON CHART, DAILY TABLE
    // -------------------------------------------------------------------------
    private fun drawForecastDistinctionStrip(canvas: Canvas, rect: RectF) {
        drawSubPanel(canvas, rect, COLOR_BLUE_BG, Color.parseColor("#24528A"), 10f)
        val txtPaint = textPaint(12f, COLOR_CTECS_CYAN, TYPEFACE_BOLD)
        drawTextEllipsized(
            canvas,
            "FORECAST NOTICE: Extended daily outlook represents numerical weather model projections — NOT live site observations.",
            rect.left + 14f,
            rect.centerY() + 4.5f,
            rect.width() - 28f,
            txtPaint
        )
    }

    private fun drawDailyComparisonChartCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val days = model.dailyRows
        val unit = model.snapshot.settings.temperatureUnit

        drawSectionHeader(
            canvas = canvas,
            title = "DAILY MAX / MIN TEMPERATURE & RAIN COMPARISON",
            x = rect.left + 18f,
            y = rect.top + 28f,
            badgeText = if (days.isNotEmpty()) "${days.size}-DAY OUTLOOK" else "N/A",
            badgeBg = COLOR_BLUE_BG,
            badgeFg = COLOR_CTECS_CYAN,
            rightX = rect.right - 18f
        )

        if (days.isEmpty()) {
            drawEmptyChartMessage(canvas, rect, "Extended daily comparison chart unavailable")
            return
        }

        val plot = RectF(rect.left + 50f, rect.top + 54f, rect.right - 20f, rect.bottom - 44f)
        val minVal = days.minOf { it.minTempC } - 2.0
        val maxVal = (days.maxOf { it.maxTempC } + 2.0).coerceAtLeast(minVal + 5.0)

        drawHorizontalGridLines(canvas, plot, 3) { frac ->
            unit.format(maxVal - (maxVal - minVal) * frac)
        }

        val slotW = plot.width() / days.size
        val barW = min(30f, slotW * 0.36f)
        val highPaint = textPaint(11.5f, COLOR_AMBER, TYPEFACE_BOLD, Paint.Align.CENTER)
        val lowPaint = textPaint(11f, COLOR_CTECS_CYAN, TYPEFACE_MEDIUM, Paint.Align.CENTER)
        val dayLblPaint = textPaint(11f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER)
        val rainLblPaint = textPaint(10f, COLOR_CTECS_CYAN, TYPEFACE_MEDIUM, Paint.Align.CENTER)

        days.forEachIndexed { idx, day ->
            val cx = plot.left + slotW * (idx + 0.5f)
            val yMax = valueToY(day.maxTempC, minVal, maxVal, plot)
            val yMin = valueToY(day.minTempC, minVal, maxVal, plot).coerceAtLeast(yMax + 10f)

            val barRect = RectF(cx - barW / 2f, yMax, cx + barW / 2f, yMin)
            val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, barRect.top, 0f, barRect.bottom,
                    COLOR_AMBER, COLOR_CTECS_BLUE, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(barRect, 6f, 6f, gradPaint)

            canvas.drawText(day.maxTempText, cx, max(rect.top + 48f, barRect.top - 5f), highPaint)
            canvas.drawText(day.minTempText, cx, min(plot.bottom + 12f, barRect.bottom + 12f), lowPaint)

            val shortDay = day.dateDayLabel.substringBefore(",").removePrefix("Today (").take(5)
            canvas.drawText(shortDay, cx, rect.bottom - 22f, dayLblPaint)
            canvas.drawText("💧${day.rainProbPercent}%", cx, rect.bottom - 8f, rainLblPaint)
        }
    }

    private fun drawDailyForecastTableCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val days = model.dailyRows

        drawSectionHeader(
            canvas = canvas,
            title = "DAILY & EXTENDED FORECAST",
            x = rect.left + 18f,
            y = rect.top + 28f,
            badgeText = "MODEL FORECAST",
            badgeBg = COLOR_BLUE_BG,
            badgeFg = COLOR_CTECS_CYAN,
            rightX = rect.right - 18f
        )

        if (days.isEmpty()) {
            drawEmptyChartMessage(canvas, rect, "Daily extended forecast unavailable")
            return
        }

        val left = rect.left + 16f
        val right = rect.right - 16f
        val headerY = rect.top + 54f

        // Column X positions within width ~898px
        val colDate = left + 6f          // 0..146
        val colCond = left + 152f        // 152..340
        val colTemp = left + 348f        // 348..470
        val colRain = left + 478f        // 478..598
        val colWind = left + 604f        // 604..714
        val colHum = left + 720f         // 720..782
        val colWarn = left + 788f        // 788..898

        val hdrPaint = textPaint(11f, COLOR_TEXT_MUTED, TYPEFACE_BOLD)
        canvas.drawText("DATE / DAY", colDate, headerY, hdrPaint)
        canvas.drawText("CONDITION", colCond, headerY, hdrPaint)
        canvas.drawText("MIN / MAX", colTemp, headerY, hdrPaint)
        canvas.drawText("RAIN % & MM", colRain, headerY, hdrPaint)
        canvas.drawText("WIND", colWind, headerY, hdrPaint)
        canvas.drawText("HUMID", colHum, headerY, hdrPaint)
        canvas.drawText("STATUS / CONF.", colWarn, headerY, hdrPaint)

        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_DIVIDER; strokeWidth = 1f }
        canvas.drawLine(left, headerY + 8f, right, headerY + 8f, divPaint)

        val rowsTop = headerY + 12f
        val availableH = rect.bottom - 12f - rowsTop
        val rowH = min(56f, availableH / days.size)
        val altPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_ROW_ALT }

        val datePaint = textPaint(13f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        val condPaint = textPaint(12.5f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM)
        val tempPaint = textPaint(13f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        val rainPaint = textPaint(12.5f, COLOR_CTECS_CYAN, TYPEFACE_MEDIUM)
        val windPaint = textPaint(12f, COLOR_TEXT_SECONDARY, TYPEFACE_REGULAR)
        val humPaint = textPaint(12f, COLOR_TEXT_SECONDARY, TYPEFACE_REGULAR)
        val confPaint = textPaint(10.5f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR)

        days.forEachIndexed { idx, day ->
            val top = rowsTop + idx * rowH
            val cy = top + rowH * 0.5f
            if (idx % 2 == 1) {
                canvas.drawRect(left, top, right, top + rowH, altPaint)
            }
            if (idx > 0) {
                canvas.drawLine(left, top, right, top, divPaint)
            }

            drawTextEllipsized(canvas, day.dateDayLabel, colDate, cy + 4.5f, 142f, datePaint)

            drawWeatherVectorIcon(canvas, day.condition, true, day.rainfallMm >= 10.0, colCond + 14f, cy, 12f)
            drawTextEllipsized(canvas, day.conditionLabel, colCond + 34f, cy + 4.5f, 152f, condPaint)

            drawTextEllipsized(canvas, "${day.minTempText} / ${day.maxTempText}", colTemp, cy + 4.5f, 124f, tempPaint)

            val rainStr = "${day.rainProbPercent}% · ${day.rainfallText}"
            drawTextEllipsized(canvas, rainStr, colRain, cy + 4.5f, 120f, rainPaint)

            drawTextEllipsized(canvas, day.windText, colWind, cy + 4.5f, 110f, windPaint)

            drawTextEllipsized(canvas, day.humidityText, colHum, cy + 4.5f, 62f, humPaint)

            val warnColor = when (day.warningText) {
                "Normal" -> COLOR_GREEN
                "High Rain Risk", "Extreme Heat", "Cold Alert" -> COLOR_AMBER
                else -> COLOR_RED
            }
            val warnPaint = textPaint(11.5f, warnColor, TYPEFACE_BOLD)
            drawTextEllipsized(canvas, day.warningText, colWarn, cy - 1f, 108f, warnPaint)
            drawTextEllipsized(canvas, day.confidenceLabel, colWarn, cy + 13f, 108f, confPaint)
        }
    }

    // -------------------------------------------------------------------------
    // PAGE 2 — RIGHT: PROJECT METADATA, 11 HIGHWAY ADVISORIES, DISCLAIMER
    // -------------------------------------------------------------------------
    private fun drawProjectAndLocationCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)
        val info = model.projectInfo

        drawSectionHeader(
            canvas = canvas,
            title = "PROJECT & SITE CONTEXT",
            x = rect.left + 18f,
            y = rect.top + 28f,
            badgeText = info.morthRevisionLabel,
            badgeBg = COLOR_BLUE_BG,
            badgeFg = COLOR_CTECS_CYAN,
            rightX = rect.right - 18f
        )

        val cells = listOf(
            "ACTIVE PROJECT" to info.projectName,
            "PROJECT ID" to info.projectId,
            "CHAINAGE" to info.chainageText,
            "ROAD SIDE" to info.sideText,
            "LOCATION NAME" to info.locationName,
            "GPS COORDINATES" to info.gpsLocationText,
            "BITUMINOUS PROFILE" to info.bituminousProfileLabel,
            "SITE SURFACE TEMP" to info.siteSurfaceTempText
        )

        val gap = 8f
        val cols = 4
        val tileW = (rect.width() - 36f - gap * (cols - 1)) / cols
        val tileH = 54f
        val gridTop = rect.top + 44f

        cells.forEachIndexed { idx, (lbl, valTxt) ->
            val col = idx % cols
            val row = idx / cols
            val l = rect.left + 18f + col * (tileW + gap)
            val t = gridTop + row * (tileH + 8f)
            val colr = if (valTxt == "N/A" || valTxt == "Not Verified on Site") COLOR_TEXT_MUTED else COLOR_TEXT_PRIMARY
            drawMiniMetricTile(canvas, RectF(l, t, l + tileW, t + tileH), lbl, valTxt, colr, compact = true)
        }
    }

    private fun drawHighwayAdvisoryCard(canvas: Canvas, rect: RectF, model: WeatherReportDataModel) {
        drawCardContainer(canvas, rect)

        drawSectionHeader(
            canvas = canvas,
            title = "HIGHWAY MAINTENANCE WEATHER ADVISORY",
            x = rect.left + 18f,
            y = rect.top + 28f,
            badgeText = "SITE WORK ASSESSMENT",
            badgeBg = COLOR_AMBER_BG,
            badgeFg = COLOR_AMBER,
            rightX = rect.right - 18f
        )

        val items = model.highwayAdvisories
        val contentLeft = rect.left + 16f
        val contentRight = rect.right - 16f
        val contentTop = rect.top + 44f
        val contentBottom = rect.bottom - 14f

        val colGap = 10f
        val rowGap = 8f
        val totalRows = 6 // 5 rows x 2 columns (10 items) + 1 full-width row (11th item: Site Work Precautions)
        val rowH = (contentBottom - contentTop - rowGap * (totalRows - 1)) / totalRows
        val halfW = (contentRight - contentLeft - colGap) / 2f

        items.forEachIndexed { idx, item ->
            val isLastFullWidth = (idx == items.lastIndex && items.size % 2 == 1)
            val tileRect = if (isLastFullWidth) {
                val r = idx / 2
                val top = contentTop + r * (rowH + rowGap)
                RectF(contentLeft, top, contentRight, top + rowH)
            } else {
                val r = idx / 2
                val c = idx % 2
                val top = contentTop + r * (rowH + rowGap)
                val left = contentLeft + c * (halfW + colGap)
                RectF(left, top, left + halfW, top + rowH)
            }
            drawAdvisoryTile(canvas, tileRect, item)
        }
    }

    private fun drawAdvisoryTile(
        canvas: Canvas,
        rect: RectF,
        item: WeatherReportHighwayAdvisoryItem
    ) {
        val (bgTint, fgColor, borderCol) = when (item.status) {
            ReportAdvisoryStatus.SUITABLE -> Triple(COLOR_GREEN_BG, COLOR_GREEN, Color.parseColor("#1D593A"))
            ReportAdvisoryStatus.CAUTION -> Triple(COLOR_AMBER_BG, COLOR_AMBER, Color.parseColor("#6E4B14"))
            ReportAdvisoryStatus.NOT_RECOMMENDED -> Triple(COLOR_RED_BG, COLOR_RED, Color.parseColor("#6E232B"))
            ReportAdvisoryStatus.UNAVAILABLE -> Triple(COLOR_SLATE_BG, COLOR_SLATE, COLOR_CARD_BORDER)
        }

        drawSubPanel(canvas, rect, COLOR_CARD_ELEVATED, borderCol, 10f)

        // Left status indicator bar
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fgColor }
        canvas.drawRoundRect(RectF(rect.left + 2f, rect.top + 8f, rect.left + 6.5f, rect.bottom - 8f), 2f, 2f, barPaint)

        // Status badge on top-right
        val badgeW = drawPillBadge(
            canvas = canvas,
            text = item.status.label.uppercase(Locale.US),
            rightX = rect.right - 10f,
            centerY = rect.top + 21f,
            bgColor = bgTint,
            textColor = fgColor,
            borderColor = fgColor,
            fontSize = 10.5f
        )

        // Title on top-left
        val titlePaint = textPaint(13.5f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(
            canvas,
            item.title,
            rect.left + 15f,
            rect.top + 25f,
            rect.width() - badgeW - 32f,
            titlePaint
        )

        // Practical Reason wrapped cleanly across max 2 lines
        val reasonPaint = textPaint(12f, COLOR_TEXT_SECONDARY, TYPEFACE_REGULAR)
        drawWrappedLines(
            canvas = canvas,
            text = item.reason,
            x = rect.left + 15f,
            startY = rect.top + 46f,
            maxWidth = rect.width() - 28f,
            lineHeight = 16.5f,
            maxLines = 2,
            paint = reasonPaint
        )
    }

    private fun drawEngineeringDisclaimerCard(canvas: Canvas, rect: RectF, disclaimer: String) {
        drawSubPanel(canvas, rect, Color.parseColor("#1D160B"), Color.parseColor("#6E4B14"), 12f)
        val badgePaint = textPaint(11.5f, COLOR_AMBER, TYPEFACE_BOLD)
        canvas.drawText("ENGINEERING DISCLAIMER (NOT OFFICIAL ACCEPTANCE CRITERIA)", rect.left + 14f, rect.top + 20f, badgePaint)

        val bodyPaint = textPaint(11.5f, Color.parseColor("#E5D5B5"), TYPEFACE_REGULAR)
        drawWrappedLines(
            canvas = canvas,
            text = disclaimer,
            x = rect.left + 14f,
            startY = rect.top + 38f,
            maxWidth = rect.width() - 28f,
            lineHeight = 15.5f,
            maxLines = 3,
            paint = bodyPaint
        )
    }

    // -------------------------------------------------------------------------
    // CHART DRAWING HELPERS
    // -------------------------------------------------------------------------
    private fun drawHorizontalGridLines(
        canvas: Canvas,
        plot: RectF,
        steps: Int,
        labelForFraction: (Float) -> String
    ) {
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1C2C46")
            strokeWidth = 1f
        }
        val lblPaint = textPaint(10.5f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.RIGHT)

        for (i in 0..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = plot.top + plot.height() * frac
            canvas.drawLine(plot.left, y, plot.right, y, gridPaint)
            canvas.drawText(labelForFraction(frac), plot.left - 6f, y + 3.5f, lblPaint)
        }
    }

    private fun drawSeriesLine(
        canvas: Canvas,
        plot: RectF,
        values: List<Double>,
        minVal: Double,
        maxVal: Double,
        strokeColor: Int,
        strokeWidth: Float,
        dashed: Boolean,
        fillArea: Boolean,
        areaTopColor: Int = Color.TRANSPARENT
    ) {
        if (values.size < 2) return
        val path = Path()
        val fillPath = Path()
        val dx = plot.width() / (values.size - 1)

        values.forEachIndexed { idx, v ->
            val x = plot.left + idx * dx
            val y = valueToY(v, minVal, maxVal, plot)
            if (idx == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, plot.bottom)
                fillPath.lineTo(x, y)
            } else {
                path.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(plot.right, plot.bottom)
        fillPath.close()

        if (fillArea) {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    0f, plot.top, 0f, plot.bottom,
                    areaTopColor, Color.TRANSPARENT, Shader.TileMode.CLAMP
                )
            }
            canvas.drawPath(fillPath, fillPaint)
        }

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            this.strokeWidth = strokeWidth
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            if (dashed) pathEffect = DashPathEffect(floatArrayOf(7f, 5f), 0f)
        }
        canvas.drawPath(path, linePaint)
    }

    private fun drawSeriesPeakAndTroughDots(
        canvas: Canvas,
        plot: RectF,
        values: List<Double>,
        minVal: Double,
        maxVal: Double,
        dotColor: Int,
        formatter: (Double) -> String
    ) {
        if (values.isEmpty()) return
        val maxIdx = values.indices.maxByOrNull { values[it] } ?: return
        val minIdx = values.indices.minByOrNull { values[it] } ?: return
        val dx = if (values.size > 1) plot.width() / (values.size - 1) else 0f

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = COLOR_CARD
        }
        val lblPaint = textPaint(10.5f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER)

        val indices = if (maxIdx == minIdx) listOf(maxIdx) else listOf(maxIdx, minIdx)
        indices.forEach { idx ->
            val x = (plot.left + idx * dx).coerceIn(plot.left + 22f, plot.right - 22f)
            val dotX = plot.left + idx * dx
            val dotY = valueToY(values[idx], minVal, maxVal, plot)
            canvas.drawCircle(dotX, dotY, 4.5f, dotPaint)
            canvas.drawCircle(dotX, dotY, 4.5f, ringPaint)
            val labelY = if (idx == maxIdx) max(plot.top + 10f, dotY - 8f) else min(plot.bottom - 4f, dotY + 15f)
            canvas.drawText(formatter(values[idx]), x, labelY, lblPaint)
        }
    }

    private fun drawChartTimeAxis(canvas: Canvas, plot: RectF, hours: List<WeatherReportHourlyRow>) {
        if (hours.isEmpty()) return
        val lblPaint = textPaint(10.5f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.CENTER)
        val dx = if (hours.size > 1) plot.width() / (hours.size - 1) else 0f
        val step = max(1, hours.size / 6)
        hours.forEachIndexed { idx, row ->
            if (idx == 0 || idx == hours.lastIndex || idx % step == 0) {
                val x = (plot.left + idx * dx).coerceIn(plot.left + 16f, plot.right - 16f)
                canvas.drawText(row.timeLabel, x, plot.bottom + 18f, lblPaint)
            }
        }
    }

    private fun drawEmptyChartMessage(canvas: Canvas, rect: RectF, message: String) {
        val p = textPaint(13f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.CENTER)
        canvas.drawText(message, rect.centerX(), rect.centerY() + 12f, p)
    }

    private fun valueToY(value: Double, minVal: Double, maxVal: Double, plot: RectF): Float {
        val span = (maxVal - minVal).coerceAtLeast(0.001)
        val norm = ((value - minVal) / span).toFloat().coerceIn(0f, 1f)
        return plot.bottom - norm * plot.height()
    }

    // -------------------------------------------------------------------------
    // CRISP CANVAS VECTOR WEATHER ICONS
    // -------------------------------------------------------------------------
    private fun drawWeatherVectorIcon(
        canvas: Canvas,
        condition: WeatherConditionType,
        isDay: Boolean,
        isHeavyRain: Boolean,
        cx: Float,
        cy: Float,
        radius: Float
    ) {
        when (condition) {
            WeatherConditionType.SUNNY -> drawSunIcon(canvas, cx, cy, radius * 0.56f, rays = true)
            WeatherConditionType.NIGHT -> drawMoonIcon(canvas, cx, cy, radius * 0.58f)
            WeatherConditionType.PARTLY_CLOUDY -> {
                if (isDay) {
                    drawSunIcon(canvas, cx + radius * 0.22f, cy - radius * 0.22f, radius * 0.36f, rays = true)
                } else {
                    drawMoonIcon(canvas, cx + radius * 0.22f, cy - radius * 0.24f, radius * 0.34f)
                }
                drawCloudShape(canvas, cx - radius * 0.08f, cy + radius * 0.16f, radius * 0.78f, Color.parseColor("#E2E8F0"))
            }
            WeatherConditionType.CLOUDY_NIGHT -> {
                drawMoonIcon(canvas, cx + radius * 0.24f, cy - radius * 0.24f, radius * 0.36f)
                drawCloudShape(canvas, cx - radius * 0.08f, cy + radius * 0.16f, radius * 0.78f, Color.parseColor("#94A3B8"))
            }
            WeatherConditionType.CLOUDY -> {
                drawCloudShape(canvas, cx, cy + radius * 0.06f, radius * 0.88f, Color.parseColor("#CBD5E1"))
            }
            WeatherConditionType.RAINY -> {
                drawCloudShape(canvas, cx, cy - radius * 0.12f, radius * 0.80f, Color.parseColor("#94A3B8"))
                drawRainDrops(canvas, cx, cy + radius * 0.32f, radius, if (isHeavyRain) 4 else 3)
            }
            WeatherConditionType.THUNDERSTORM -> {
                drawCloudShape(canvas, cx, cy - radius * 0.14f, radius * 0.82f, Color.parseColor("#64748B"))
                drawLightningBolt(canvas, cx, cy + radius * 0.22f, radius * 0.52f)
            }
            WeatherConditionType.FOGGY -> {
                drawCloudShape(canvas, cx, cy - radius * 0.20f, radius * 0.72f, Color.parseColor("#94A3B8"))
                drawFogLines(canvas, cx, cy + radius * 0.28f, radius * 0.78f)
            }
            WeatherConditionType.SNOWY -> {
                drawCloudShape(canvas, cx, cy - radius * 0.14f, radius * 0.78f, Color.parseColor("#CBD5E1"))
                drawSnowDots(canvas, cx, cy + radius * 0.32f, radius)
            }
            WeatherConditionType.WINDY -> {
                drawWindLines(canvas, cx, cy, radius * 0.82f)
            }
        }
    }

    private fun drawSunIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, rays: Boolean) {
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 250, 204, 21) }
        canvas.drawCircle(cx, cy, r * 1.45f, glow)
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FACC15") }
        canvas.drawCircle(cx, cy, r, core)
        if (rays) {
            val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FDE047")
                strokeWidth = max(1.6f, r * 0.16f)
                strokeCap = Paint.Cap.ROUND
            }
            for (i in 0 until 8) {
                val a = (i * PI / 4.0)
                val x1 = cx + (r * 1.25f * cos(a)).toFloat()
                val y1 = cy + (r * 1.25f * sin(a)).toFloat()
                val x2 = cx + (r * 1.62f * cos(a)).toFloat()
                val y2 = cy + (r * 1.62f * sin(a)).toFloat()
                canvas.drawLine(x1, y1, x2, y2, rayPaint)
            }
        }
    }

    private fun drawMoonIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E2E8F0") }
        canvas.drawCircle(cx, cy, r, moonPaint)
        val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        canvas.drawCircle(cx + r * 0.42f, cy - r * 0.28f, r * 0.86f, cutoutPaint)
    }

    private fun drawCloudShape(canvas: Canvas, cx: Float, cy: Float, size: Float, tint: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
        val rMain = size * 0.40f
        canvas.drawCircle(cx - size * 0.24f, cy + size * 0.06f, rMain * 0.78f, p)
        canvas.drawCircle(cx + size * 0.26f, cy + size * 0.08f, rMain * 0.72f, p)
        canvas.drawCircle(cx - size * 0.02f, cy - size * 0.10f, rMain * 0.94f, p)
        canvas.drawRoundRect(
            RectF(cx - size * 0.56f, cy + size * 0.04f, cx + size * 0.56f, cy + size * 0.36f),
            size * 0.16f, size * 0.16f, p
        )
    }

    private fun drawRainDrops(canvas: Canvas, cx: Float, topY: Float, radius: Float, count: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CTECS_CYAN
            strokeWidth = max(1.8f, radius * 0.11f)
            strokeCap = Paint.Cap.ROUND
        }
        val span = radius * 1.05f
        val startX = cx - span / 2f
        val step = if (count > 1) span / (count - 1) else 0f
        for (i in 0 until count) {
            val x = startX + i * step
            val yOff = if (i % 2 == 1) radius * 0.12f else 0f
            canvas.drawLine(x, topY + yOff, x - radius * 0.14f, topY + yOff + radius * 0.36f, p)
        }
    }

    private fun drawLightningBolt(canvas: Canvas, cx: Float, topY: Float, size: Float) {
        val path = Path().apply {
            moveTo(cx + size * 0.08f, topY - size * 0.12f)
            lineTo(cx - size * 0.28f, topY + size * 0.42f)
            lineTo(cx + size * 0.02f, topY + size * 0.42f)
            lineTo(cx - size * 0.16f, topY + size * 0.96f)
            lineTo(cx + size * 0.32f, topY + size * 0.30f)
            lineTo(cx + size * 0.02f, topY + size * 0.30f)
            close()
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FACC15") }
        canvas.drawPath(path, p)
    }

    private fun drawFogLines(canvas: Canvas, cx: Float, topY: Float, width: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            strokeWidth = max(2f, width * 0.10f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(cx - width * 0.5f, topY, cx + width * 0.5f, topY, p)
        canvas.drawLine(cx - width * 0.36f, topY + width * 0.22f, cx + width * 0.42f, topY + width * 0.22f, p)
    }

    private fun drawSnowDots(canvas: Canvas, cx: Float, topY: Float, radius: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E0F2FE") }
        val r = max(2f, radius * 0.10f)
        canvas.drawCircle(cx - radius * 0.34f, topY + radius * 0.10f, r, p)
        canvas.drawCircle(cx, topY + radius * 0.22f, r, p)
        canvas.drawCircle(cx + radius * 0.34f, topY + radius * 0.10f, r, p)
    }

    private fun drawWindLines(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CTECS_CYAN
            style = Paint.Style.STROKE
            strokeWidth = max(2f, size * 0.11f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(cx - size * 0.52f, cy - size * 0.24f, cx + size * 0.38f, cy - size * 0.24f, p)
        canvas.drawLine(cx - size * 0.62f, cy, cx + size * 0.56f, cy, p)
        canvas.drawLine(cx - size * 0.38f, cy + size * 0.24f, cx + size * 0.26f, cy + size * 0.24f, p)
    }

    // -------------------------------------------------------------------------
    // UI PRIMITIVES & SAFE TEXT RENDERING
    // -------------------------------------------------------------------------
    private fun drawCardContainer(canvas: Canvas, rect: RectF) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        canvas.drawRoundRect(rect, 16f, 16f, bg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f
            color = COLOR_CARD_BORDER
        }
        canvas.drawRoundRect(rect, 16f, 16f, border)
    }

    private fun drawSubPanel(canvas: Canvas, rect: RectF, bgColor: Int, borderColor: Int, radius: Float) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawRoundRect(rect, radius, radius, bg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = borderColor
        }
        canvas.drawRoundRect(rect, radius, radius, border)
    }

    private fun drawSectionHeader(
        canvas: Canvas,
        title: String,
        x: Float,
        y: Float,
        badgeText: String,
        badgeBg: Int,
        badgeFg: Int,
        rightX: Float
    ) {
        val accentDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE }
        canvas.drawCircle(x + 4f, y - 4.5f, 4f, accentDot)

        val badgeW = drawPillBadge(
            canvas = canvas,
            text = badgeText,
            rightX = rightX,
            centerY = y - 4.5f,
            bgColor = badgeBg,
            textColor = badgeFg,
            borderColor = badgeFg,
            fontSize = 10.5f
        )

        val titlePaint = textPaint(14.5f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, title, x + 15f, y, (rightX - x - badgeW - 26f).coerceAtLeast(80f), titlePaint)
    }

    private fun drawPillBadge(
        canvas: Canvas,
        text: String,
        rightX: Float,
        centerY: Float,
        bgColor: Int,
        textColor: Int,
        borderColor: Int,
        fontSize: Float
    ): Float {
        val p = textPaint(fontSize, textColor, TYPEFACE_BOLD, Paint.Align.CENTER)
        val textW = p.measureText(text)
        val padX = 11f
        val h = fontSize + 11f
        val w = textW + padX * 2f
        val rect = RectF(rightX - w, centerY - h / 2f, rightX, centerY + h / 2f)

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawRoundRect(rect, h / 2f, h / 2f, bg)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = Color.argb(120, Color.red(borderColor), Color.green(borderColor), Color.blue(borderColor))
        }
        canvas.drawRoundRect(rect, h / 2f, h / 2f, border)

        canvas.drawText(text, rect.centerX(), rect.centerY() + fontSize * 0.34f, p)
        return w
    }

    private fun drawMiniMetricTile(
        canvas: Canvas,
        rect: RectF,
        label: String,
        value: String,
        valueColor: Int,
        compact: Boolean = false
    ) {
        drawSubPanel(canvas, rect, COLOR_CARD_ELEVATED, COLOR_CARD_BORDER, 10f)
        val lblPaint = textPaint(if (compact) 10f else 10.5f, COLOR_TEXT_MUTED, TYPEFACE_BOLD)
        val valPaint = textPaint(if (compact) 13f else 14.5f, valueColor, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, label, rect.left + 10f, rect.top + (if (compact) 16f else 19f), rect.width() - 18f, lblPaint)
        drawTextEllipsized(canvas, value, rect.left + 10f, rect.bottom - (if (compact) 10f else 12f), rect.width() - 18f, valPaint)
    }

    private fun uvColor(uvRisk: String): Int = when (uvRisk) {
        "Low" -> COLOR_GREEN
        "Moderate" -> COLOR_AMBER
        "High", "Very High", "Extreme" -> COLOR_RED
        else -> COLOR_TEXT_MUTED
    }

    private fun textPaint(
        sizePx: Float,
        color: Int,
        typeface: Typeface,
        align: Paint.Align = Paint.Align.LEFT
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = sizePx
        this.color = color
        this.typeface = typeface
        textAlign = align
        isLinearText = true
    }

    private fun ellipsize(text: String, maxWidth: Float, paint: Paint): String {
        if (maxWidth <= 8f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellW = paint.measureText(ellipsis)
        val target = (maxWidth - ellW).coerceAtLeast(0f)
        val count = paint.breakText(text, true, target, null)
        return if (count <= 0) ellipsis else text.substring(0, count).trimEnd() + ellipsis
    }

    private fun drawTextEllipsized(canvas: Canvas, text: String, x: Float, y: Float, maxWidth: Float, paint: Paint) {
        canvas.drawText(ellipsize(text, maxWidth, paint), x, y, paint)
    }

    private fun drawTextEllipsizedRight(canvas: Canvas, text: String, rightX: Float, y: Float, maxWidth: Float, paint: Paint) {
        canvas.drawText(ellipsize(text, maxWidth, paint), rightX, y, paint)
    }

    private fun drawTextEllipsizedCenter(canvas: Canvas, text: String, centerX: Float, y: Float, maxWidth: Float, paint: Paint) {
        canvas.drawText(ellipsize(text, maxWidth, paint), centerX, y, paint)
    }

    private fun drawWrappedLines(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxWidth: Float,
        lineHeight: Float,
        maxLines: Int,
        paint: Paint
    ) {
        if (text.isBlank() || maxLines <= 0 || maxWidth <= 12f) return
        val words = text.trim().split(Regex("\\s+"))
        val lines = ArrayList<String>(maxLines)
        var current = StringBuilder()

        var idx = 0
        while (idx < words.size && lines.size < maxLines) {
            val word = words[idx]
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
                idx++
            } else {
                if (current.isEmpty()) {
                    lines.add(ellipsize(word, maxWidth, paint))
                    idx++
                } else if (lines.size == maxLines - 1) {
                    val remaining = (listOf(current.toString()) + words.subList(idx, words.size)).joinToString(" ")
                    lines.add(ellipsize(remaining, maxWidth, paint))
                    current = StringBuilder()
                    break
                } else {
                    lines.add(current.toString())
                    current = StringBuilder()
                }
            }
        }
        if (current.isNotEmpty() && lines.size < maxLines) {
            lines.add(ellipsize(current.toString(), maxWidth, paint))
        }

        lines.forEachIndexed { lineIdx, line ->
            canvas.drawText(line, x, startY + lineIdx * lineHeight, paint)
        }
    }
}
