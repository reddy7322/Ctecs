package com.example.scanner

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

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

    fun isValid(): Boolean {
        val pts = orderedPoints()
        if (pts.any { it.x.isNaN() || it.y.isNaN() }) return false
        val topW = topLeft.distanceTo(topRight)
        val bottomW = bottomLeft.distanceTo(bottomRight)
        val leftH = topLeft.distanceTo(bottomLeft)
        val rightH = topRight.distanceTo(bottomRight)
        return areaFraction() >= 0.04f &&
            topW >= 0.12f && bottomW >= 0.12f &&
            leftH >= 0.12f && rightH >= 0.12f &&
            topLeft.x < topRight.x &&
            bottomLeft.x < bottomRight.x &&
            topLeft.y < bottomLeft.y &&
            topRight.y < bottomRight.y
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
    val isDetected: Boolean = confidence >= 0.42f
)

data class OcrTextBlock(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("text", text)
        put("l", left.toDouble())
        put("t", top.toDouble())
        put("r", right.toDouble())
        put("b", bottom.toDouble())
    }

    companion object {
        fun fromJson(obj: JSONObject): OcrTextBlock = OcrTextBlock(
            text = obj.optString("text", ""),
            left = obj.optDouble("l", 0.0).toFloat().coerceIn(0f, 1f),
            top = obj.optDouble("t", 0.0).toFloat().coerceIn(0f, 1f),
            right = obj.optDouble("r", 1.0).toFloat().coerceIn(0f, 1f),
            bottom = obj.optDouble("b", 1.0).toFloat().coerceIn(0f, 1f)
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
    val createdAtMs: Long = System.currentTimeMillis()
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
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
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
