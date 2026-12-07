package com.example.scanner

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class ScanMode(val displayName: String, val shortHint: String) {
    DOCUMENT("Document", "Auto edge & perspective"),
    BOOK("Book", "2-page split & curve flatten"),
    RECEIPT("Receipt", "Narrow crop & crisp ink"),
    MULTI_PAGE("Multi-Page", "Batch scan to PDF")
}

enum class ScanFilterMode(val displayName: String) {
    AUTO_ENHANCE("Auto"),
    SHADOW_REMOVAL("Clean"),
    GRAYSCALE("Gray"),
    BLACK_AND_WHITE("B&W"),
    ORIGINAL("Original")
}

enum class OcrLanguage(val displayName: String, val shortCode: String) {
    AUTO_LATIN("Auto", "AUTO"),
    ENGLISH("English", "EN"),
    EUROPEAN("European", "EU"),
    HINDI_DEVANAGARI("Hindi", "HI"),
    NUMERIC_HIGHWAY("Numeric", "NUM")
}

enum class ScanQualityGrade(val label: String) {
    EXCELLENT("Excellent"),
    GOOD("Good"),
    FAIR("Fair"),
    POOR("Unclear")
}

enum class ScanAlignmentGuidance(val message: String, val isWarning: Boolean) {
    READY("Document aligned · Ready", false),
    HOLD_STEADY("Hold steady · Capturing...", false),
    FIND_DOCUMENT("Align document inside frame", false),
    MOVE_BACK_CLIPPED("Move back · Page edge cut off", true),
    MOVE_CLOSER("Move closer to document", true),
    FOCUS_BLURRY("Focus unclear · Hold still", true),
    MOTION_DETECTED("Camera moving · Hold steady", true),
    LOW_LIGHT("Low light · Turn on Flash", true),
    REDUCE_GLARE("Glare detected · Tilt slightly", true),
    STRAIGHTEN_TILT("Straighten document angle", true),
    DUPLICATE_PAGE("Already scanned · Next page", false)
}

data class ScanQualityMetrics(
    val sharpnessScore: Float = 0.82f,
    val lightingScore: Float = 0.85f,
    val glareFraction: Float = 0f,
    val shadowUniformity: Float = 0.88f,
    val tiltAngleDegrees: Float = 0f,
    val isPageClipped: Boolean = false,
    val isTooSmall: Boolean = false,
    val overallScore: Int = 84,
    val grade: ScanQualityGrade = ScanQualityGrade.GOOD,
    val summaryWarning: String? = null
) {
    val needsRecapture: Boolean
        get() = grade == ScanQualityGrade.POOR || sharpnessScore < 0.30f || isPageClipped

    fun toJson(): JSONObject = JSONObject().apply {
        put("sharpnessScore", sharpnessScore.toDouble())
        put("lightingScore", lightingScore.toDouble())
        put("glareFraction", glareFraction.toDouble())
        put("shadowUniformity", shadowUniformity.toDouble())
        put("tiltAngleDegrees", tiltAngleDegrees.toDouble())
        put("isPageClipped", isPageClipped)
        put("isTooSmall", isTooSmall)
        put("overallScore", overallScore)
        put("grade", grade.name)
        if (!summaryWarning.isNullOrBlank()) put("summaryWarning", summaryWarning)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ScanQualityMetrics {
            if (obj == null) return ScanQualityMetrics()
            val gradeName = obj.optString("grade", ScanQualityGrade.GOOD.name)
            val parsedGrade = ScanQualityGrade.entries.firstOrNull { it.name == gradeName }
                ?: ScanQualityGrade.GOOD
            return ScanQualityMetrics(
                sharpnessScore = obj.optDouble("sharpnessScore", 0.82).toFloat().coerceIn(0f, 1f),
                lightingScore = obj.optDouble("lightingScore", 0.85).toFloat().coerceIn(0f, 1f),
                glareFraction = obj.optDouble("glareFraction", 0.0).toFloat().coerceIn(0f, 1f),
                shadowUniformity = obj.optDouble("shadowUniformity", 0.88).toFloat().coerceIn(0f, 1f),
                tiltAngleDegrees = obj.optDouble("tiltAngleDegrees", 0.0).toFloat().coerceIn(-90f, 90f),
                isPageClipped = obj.optBoolean("isPageClipped", false),
                isTooSmall = obj.optBoolean("isTooSmall", false),
                overallScore = obj.optInt("overallScore", 84).coerceIn(0, 100),
                grade = parsedGrade,
                summaryWarning = obj.optString("summaryWarning", "").takeIf { it.isNotBlank() }
            )
        }
    }
}

data class NormalizedPoint(
    val x: Float,
    val y: Float
) {
    fun clamped(): NormalizedPoint = NormalizedPoint(
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f)
    )

    fun distanceTo(other: NormalizedPoint): Float = hypot(x - other.x, y - other.y)

    fun toJson(): JSONObject = JSONObject().apply {
        put("x", x.toDouble())
        put("y", y.toDouble())
    }

    companion object {
        fun fromJson(obj: JSONObject?): NormalizedPoint = if (obj == null) {
            NormalizedPoint(0f, 0f)
        } else {
            NormalizedPoint(
                x = obj.optDouble("x", 0.0).toFloat().coerceIn(0f, 1f),
                y = obj.optDouble("y", 0.0).toFloat().coerceIn(0f, 1f)
            )
        }
    }
}

/**
 * Normalized [0..1] quadrilateral representing the 4 corners of a scanned page:
 * [topLeft], [topRight], [bottomRight], [bottomLeft].
 */
data class DocumentQuad(
    val topLeft: NormalizedPoint = NormalizedPoint(0.06f, 0.06f),
    val topRight: NormalizedPoint = NormalizedPoint(0.94f, 0.06f),
    val bottomRight: NormalizedPoint = NormalizedPoint(0.94f, 0.94f),
    val bottomLeft: NormalizedPoint = NormalizedPoint(0.06f, 0.94f)
) {
    fun orderedPoints(): List<NormalizedPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun areaFraction(): Float {
        val pts = orderedPoints()
        var sum = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            sum += (a.x * b.y - b.x * a.y)
        }
        return (abs(sum) * 0.5f).coerceIn(0f, 1f)
    }

    /**
     * Checks strict convexity so self-intersecting or twisted quads are rejected.
     */
    fun isConvex(): Boolean {
        val pts = orderedPoints()
        var sign = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-5f) return false
            if (sign == 0f) {
                sign = cross
            } else if ((cross > 0f) != (sign > 0f)) {
                return false
            }
        }
        return true
    }

    fun isValid(): Boolean {
        val pts = orderedPoints()
        if (pts.any { it.x.isNaN() || it.y.isNaN() }) return false
        val topW = topLeft.distanceTo(topRight)
        val bottomW = bottomLeft.distanceTo(bottomRight)
        val leftH = topLeft.distanceTo(bottomLeft)
        val rightH = topRight.distanceTo(bottomRight)
        val minSide = min(min(topW, bottomW), min(leftH, rightH))
        val maxSide = max(max(topW, bottomW), max(leftH, rightH))
        return areaFraction() >= 0.04f &&
            minSide >= 0.10f &&
            maxSide <= 1.42f &&
            isConvex()
    }

    /**
     * Estimates document tilt angle in degrees relative to horizontal (0° = perfectly level).
     */
    fun estimatedTiltDegrees(): Float {
        val topAngle = atan2((topRight.y - topLeft.y).toDouble(), (topRight.x - topLeft.x).toDouble())
        val botAngle = atan2((bottomRight.y - bottomLeft.y).toDouble(), (bottomRight.x - bottomLeft.x).toDouble())
        val avgRad = (topAngle + botAngle) * 0.5
        return (avgRad * 180.0 / PI).toFloat()
    }

    /**
     * Gently expands corners outward from centroid by [margin] to protect page edges from over-cropping.
     */
    fun expandedSafely(margin: Float = 0.008f): DocumentQuad {
        val cx = (topLeft.x + topRight.x + bottomRight.x + bottomLeft.x) * 0.25f
        val cy = (topLeft.y + topRight.y + bottomRight.y + bottomLeft.y) * 0.25f
        fun push(p: NormalizedPoint): NormalizedPoint {
            val dx = p.x - cx
            val dy = p.y - cy
            val dist = hypot(dx, dy).coerceAtLeast(1e-4f)
            return NormalizedPoint(
                x = p.x + (dx / dist) * margin,
                y = p.y + (dy / dist) * margin
            ).clamped()
        }
        return DocumentQuad(
            topLeft = push(topLeft),
            topRight = push(topRight),
            bottomRight = push(bottomRight),
            bottomLeft = push(bottomLeft)
        )
    }

    fun maxCornerDelta(other: DocumentQuad): Float {
        return maxOf(
            topLeft.distanceTo(other.topLeft),
            topRight.distanceTo(other.topRight),
            bottomRight.distanceTo(other.bottomRight),
            bottomLeft.distanceTo(other.bottomLeft)
        )
    }

    fun lerpTo(target: DocumentQuad, fraction: Float): DocumentQuad {
        val t = fraction.coerceIn(0f, 1f)
        fun lerp(a: NormalizedPoint, b: NormalizedPoint) = NormalizedPoint(
            x = a.x + (b.x - a.x) * t,
            y = a.y + (b.y - a.y) * t
        )
        return DocumentQuad(
            topLeft = lerp(topLeft, target.topLeft),
            topRight = lerp(topRight, target.topRight),
            bottomRight = lerp(bottomRight, target.bottomRight),
            bottomLeft = lerp(bottomLeft, target.bottomLeft)
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("tl", topLeft.toJson())
        put("tr", topRight.toJson())
        put("br", bottomRight.toJson())
        put("bl", bottomLeft.toJson())
    }

    companion object {
        val FULL_FRAME = DocumentQuad(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f)
        )

        val DEFAULT_MARGIN = DocumentQuad()

        val DEFAULT_RECEIPT = DocumentQuad(
            topLeft = NormalizedPoint(0.18f, 0.05f),
            topRight = NormalizedPoint(0.82f, 0.05f),
            bottomRight = NormalizedPoint(0.82f, 0.95f),
            bottomLeft = NormalizedPoint(0.18f, 0.95f)
        )

        fun fromJson(obj: JSONObject?): DocumentQuad = if (obj == null) {
            DEFAULT_MARGIN
        } else {
            DocumentQuad(
                topLeft = NormalizedPoint.fromJson(obj.optJSONObject("tl")),
                topRight = NormalizedPoint.fromJson(obj.optJSONObject("tr")),
                bottomRight = NormalizedPoint.fromJson(obj.optJSONObject("br")),
                bottomLeft = NormalizedPoint.fromJson(obj.optJSONObject("bl"))
            ).let { if (it.isValid()) it else DEFAULT_MARGIN }
        }
    }
}

data class DocumentEdgeDetectionResult(
    val quad: DocumentQuad,
    val confidence: Float,
    val hasBookSpine: Boolean = false,
    val spineXNormalized: Float = 0.5f,
    val isDetected: Boolean = confidence >= 0.42f,
    val detectedPageCount: Int = if (hasBookSpine) 2 else 1,
    val quality: ScanQualityMetrics = ScanQualityMetrics(),
    val guidance: ScanAlignmentGuidance = if (isDetected) ScanAlignmentGuidance.READY else ScanAlignmentGuidance.FIND_DOCUMENT,
    val frameSignature: Long = 0L
)

data class OcrTextBlock(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val columnIndex: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("text", text)
        put("l", left.toDouble())
        put("t", top.toDouble())
        put("r", right.toDouble())
        put("b", bottom.toDouble())
        put("col", columnIndex)
    }

    companion object {
        fun fromJson(obj: JSONObject): OcrTextBlock = OcrTextBlock(
            text = obj.optString("text", ""),
            left = obj.optDouble("l", 0.0).toFloat().coerceIn(0f, 1f),
            top = obj.optDouble("t", 0.0).toFloat().coerceIn(0f, 1f),
            right = obj.optDouble("r", 1.0).toFloat().coerceIn(0f, 1f),
            bottom = obj.optDouble("b", 1.0).toFloat().coerceIn(0f, 1f),
            columnIndex = obj.optInt("col", 0).coerceAtLeast(0)
        )
    }
}

data class ScannedPage(
    val id: String = UUID.randomUUID().toString(),
    val rawImagePath: String,
    val processedImagePath: String,
    val cropQuad: DocumentQuad = DocumentQuad.DEFAULT_MARGIN,
    val rotationDegrees: Int = 0,
    val filterMode: ScanFilterMode = ScanFilterMode.AUTO_ENHANCE,
    val bookDewarpEnabled: Boolean = false,
    val isLeftBookPage: Boolean = true,
    val ocrText: String = "",
    val ocrBlocks: List<OcrTextBlock> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val qualityMetrics: ScanQualityMetrics = ScanQualityMetrics(),
    val ocrLanguage: OcrLanguage = OcrLanguage.AUTO_LATIN,
    val ocrConfidence: Float = 0f,
    val ocrOrientationDegrees: Int = 0,
    val ocrManuallyEdited: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("rawImagePath", rawImagePath)
        put("processedImagePath", processedImagePath)
        put("cropQuad", cropQuad.toJson())
        put("rotationDegrees", ((rotationDegrees % 360) + 360) % 360)
        put("filterMode", filterMode.name)
        put("bookDewarpEnabled", bookDewarpEnabled)
        put("isLeftBookPage", isLeftBookPage)
        put("ocrText", ocrText)
        put("ocrBlocks", JSONArray().apply { ocrBlocks.forEach { put(it.toJson()) } })
        put("createdAtMs", createdAtMs)
        put("qualityMetrics", qualityMetrics.toJson())
        put("ocrLanguage", ocrLanguage.name)
        put("ocrConfidence", ocrConfidence.toDouble())
        put("ocrOrientationDegrees", ocrOrientationDegrees)
        put("ocrManuallyEdited", ocrManuallyEdited)
    }

    companion object {
        fun fromJson(obj: JSONObject): ScannedPage {
            val blocksArr = obj.optJSONArray("ocrBlocks")
            val blocks = buildList {
                if (blocksArr != null) {
                    for (i in 0 until blocksArr.length()) {
                        blocksArr.optJSONObject(i)?.let { add(OcrTextBlock.fromJson(it)) }
                    }
                }
            }
            val filterName = obj.optString("filterMode", ScanFilterMode.AUTO_ENHANCE.name)
            val filter = ScanFilterMode.entries.firstOrNull { it.name == filterName }
                ?: ScanFilterMode.AUTO_ENHANCE
            val langName = obj.optString("ocrLanguage", OcrLanguage.AUTO_LATIN.name)
            val lang = OcrLanguage.entries.firstOrNull { it.name == langName }
                ?: OcrLanguage.AUTO_LATIN
            return ScannedPage(
                id = obj.optString("id", UUID.randomUUID().toString()),
                rawImagePath = obj.optString("rawImagePath", ""),
                processedImagePath = obj.optString("processedImagePath", ""),
                cropQuad = DocumentQuad.fromJson(obj.optJSONObject("cropQuad")),
                rotationDegrees = ((obj.optInt("rotationDegrees", 0) % 360) + 360) % 360,
                filterMode = filter,
                bookDewarpEnabled = obj.optBoolean("bookDewarpEnabled", false),
                isLeftBookPage = obj.optBoolean("isLeftBookPage", true),
                ocrText = obj.optString("ocrText", ""),
                ocrBlocks = blocks,
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                qualityMetrics = ScanQualityMetrics.fromJson(obj.optJSONObject("qualityMetrics")),
                ocrLanguage = lang,
                ocrConfidence = obj.optDouble("ocrConfidence", 0.0).toFloat().coerceIn(0f, 1f),
                ocrOrientationDegrees = ((obj.optInt("ocrOrientationDegrees", 0) % 360) + 360) % 360,
                ocrManuallyEdited = obj.optBoolean("ocrManuallyEdited", false)
            )
        }
    }
}

data class ScannedDocument(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val mode: ScanMode = ScanMode.DOCUMENT,
    val pages: List<ScannedPage> = emptyList(),
    val pdfPath: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val pageCount: Int get() = pages.size

    val combinedOcrText: String
        get() = pages.mapIndexedNotNull { idx, page ->
            val trimmed = page.ocrText.trim()
            if (trimmed.isBlank()) null
            else if (pages.size > 1) "--- Page ${idx + 1} ---\n$trimmed" else trimmed
        }.joinToString("\n\n")

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("mode", mode.name)
        put("pages", JSONArray().apply { pages.forEach { put(it.toJson()) } })
        if (!pdfPath.isNullOrBlank()) put("pdfPath", pdfPath)
        put("createdAtMs", createdAtMs)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): ScannedDocument {
            val pagesArr = obj.optJSONArray("pages")
            val parsedPages = buildList {
                if (pagesArr != null) {
                    for (i in 0 until pagesArr.length()) {
                        pagesArr.optJSONObject(i)?.let { add(ScannedPage.fromJson(it)) }
                    }
                }
            }
            val modeName = obj.optString("mode", ScanMode.DOCUMENT.name)
            val scanMode = ScanMode.entries.firstOrNull { it.name == modeName } ?: ScanMode.DOCUMENT
            return ScannedDocument(
                id = obj.optString("id", UUID.randomUUID().toString()),
                title = obj.optString("title", "Scanned Document").ifBlank { "Scanned Document" },
                mode = scanMode,
                pages = parsedPages,
                pdfPath = obj.optString("pdfPath", "").takeIf { it.isNotBlank() },
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
            )
        }
    }
}
