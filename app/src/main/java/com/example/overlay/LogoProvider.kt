package com.example.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import com.example.R
import com.example.model.LogoPosition
import com.example.model.LogoShape
import com.example.model.OverlayConfig
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

data class DeviceFontOption(
    val id: String,
    val displayName: String,
    val isBuiltIn: Boolean = true,
    val systemFamilyName: String? = null,
    val fontFilePath: String? = null
)

object LogoProvider {

    private val processedLogoCache = object : android.util.LruCache<String, Bitmap>(4) {}
    private val customTextTypefaceCache = ConcurrentHashMap<String, Typeface>()
    @Volatile
    private var cachedDeviceFontOptions: List<DeviceFontOption>? = null

    fun clearCache() {
        processedLogoCache.evictAll()
    }

    /**
     * Resolves and returns the styled logo bitmap for drawing onto photos or canvas.
     * Uses an in-memory LRU cache keyed by logo configuration and target width so
     * continuous camera/video overlay rendering never re-decodes logos from disk every frame.
     */
    fun getProcessedLogo(
        context: Context,
        config: OverlayConfig,
        targetWidthPx: Int
    ): Bitmap? {
        if (!config.showLogo || targetWidthPx <= 0) return null
        val fileMod = if (config.logoPreset.equals("custom", ignoreCase = true) && !config.logoUri.isNullOrBlank()) {
            try { File(config.logoUri).lastModified() } catch (_: Exception) { 0L }
        } else 0L
        val cacheKey = buildString {
            append(config.logoPreset.lowercase()).append('|')
            append(config.logoUri.orEmpty()).append('|')
            append(fileMod).append('|')
            append(config.logoShape.name).append('|')
            append(config.logoBorderWidthDp).append('|')
            append(config.logoBorderColorHex).append('|')
            append(config.logoCornerRadiusDp).append('|')
            append(targetWidthPx)
        }
        processedLogoCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return cached
            processedLogoCache.remove(cacheKey)
        }

        val rawBitmap = loadRawLogoBitmap(context, config, targetWidthPx) ?: return null
        val processed = processLogoBitmap(rawBitmap, config, targetWidthPx)
        if (rawBitmap !== processed && !rawBitmap.isRecycled) {
            rawBitmap.recycle()
        }
        processedLogoCache.put(cacheKey, processed)
        return processed
    }

    /**
     * Loads raw logo bitmap either from custom user URI or default official transparent CTECS logo.
     * - If custom logo is uploaded and readable: returns the custom logo.
     * - If no custom logo is uploaded or it was removed: automatically returns the default transparent CTECS logo.
     * - If showLogo is false: returns null (respecting existing logo visibility setting).
     */
    fun loadRawLogoBitmap(
        context: Context?,
        config: OverlayConfig,
        targetWidthPx: Int
    ): Bitmap? {
        if (!config.showLogo) return null

        if (config.logoPreset.equals("custom", ignoreCase = true)) {
            if (!config.logoUri.isNullOrBlank() && context != null) {
                val customBitmap = loadCustomImage(context, config.logoUri, targetWidthPx.coerceAtLeast(128))
                if (customBitmap != null) {
                    return customBitmap
                }
            }
            // Automatically display the default official transparent CTECS logo when no custom logo is uploaded
            return loadDefaultCtecsLogo(context, targetWidthPx)
        }

        return when (config.logoPreset.lowercase()) {
            "nhai" -> generateNhaiPreset(targetWidthPx)
            "survey_seal" -> generateSurveySealPreset(targetWidthPx)
            "ctecs" -> loadDefaultCtecsLogo(context, targetWidthPx)
            else -> loadDefaultCtecsLogo(context, targetWidthPx)
        }
    }

    /**
     * Decodes the official transparent CTECS logo (`R.drawable.app_logo`) with safe downsampling.
     * Falls back cleanly to transparent vector preset if context or resources are unavailable (e.g. JVM tests).
     */
    fun loadDefaultCtecsLogo(context: Context?, targetWidthPx: Int): Bitmap {
        val safeTarget = targetWidthPx.coerceAtLeast(64)
        if (context != null) {
            try {
                val res = context.resources
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(res, R.drawable.app_logo, boundsOpts)
                val maxDim = (safeTarget * 2).coerceIn(192, 1024)
                var sampleSize = 1
                if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
                    while ((boundsOpts.outWidth / (sampleSize * 2)) >= maxDim ||
                        (boundsOpts.outHeight / (sampleSize * 2)) >= maxDim
                    ) {
                        sampleSize *= 2
                    }
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = BitmapFactory.decodeResource(res, R.drawable.app_logo, decodeOpts)
                if (decoded != null) {
                    return decoded
                }
            } catch (_: Throwable) {
                // Fall through to vector transparent CTECS emblem
            }
        }
        return generateCtecsPreset(safeTarget)
    }

    /**
     * Safely enumerates curated system font families plus publicly accessible device fonts
     * (via Android's SystemFonts API on API 29+). Never accesses private or unreadable font files.
     * Result is cached in-memory so camera preview and video recording incur zero disk overhead.
     */
    fun getAvailableCustomTextFonts(): List<DeviceFontOption> {
        cachedDeviceFontOptions?.let { return it }

        val builtIn = listOf(
            DeviceFontOption("Default", "Default", isBuiltIn = true, systemFamilyName = null),
            DeviceFontOption("Sans Serif", "Sans Serif", isBuiltIn = true, systemFamilyName = "sans-serif"),
            DeviceFontOption("Serif", "Serif", isBuiltIn = true, systemFamilyName = "serif"),
            DeviceFontOption("Monospace", "Monospace", isBuiltIn = true, systemFamilyName = "monospace"),
            DeviceFontOption("Condensed", "Condensed", isBuiltIn = true, systemFamilyName = "sans-serif-condensed"),
            DeviceFontOption("Light", "Light", isBuiltIn = true, systemFamilyName = "sans-serif-light"),
            DeviceFontOption("Medium", "Medium", isBuiltIn = true, systemFamilyName = "sans-serif-medium"),
            DeviceFontOption("Black", "Heavy Sans", isBuiltIn = true, systemFamilyName = "sans-serif-black"),
            DeviceFontOption("Casual", "Casual", isBuiltIn = true, systemFamilyName = "casual"),
            DeviceFontOption("Cursive", "Cursive", isBuiltIn = true, systemFamilyName = "cursive"),
            DeviceFontOption("Serif Monospace", "Serif Mono", isBuiltIn = true, systemFamilyName = "serif-monospace")
        )

        val discovered = linkedMapOf<String, DeviceFontOption>()
        val builtInKeys = builtIn.map { it.id.lowercase(Locale.US) }.toSet()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val availableFonts = android.graphics.fonts.SystemFonts.getAvailableFonts()
                val excludedTokens = listOf(
                    "emoji", "symbol", "math", "braille", "cjk", "noto", "color",
                    "clock", "fallback", "lastresort", "androidclock", "comingsoon"
                )
                val weightSuffixRegex = Regex(
                    "[-_ ](Regular|Bold|Italic|BoldItalic|Medium|Light|Thin|Black|ExtraBold|SemiBold|ExtraLight|Heavy|Book|Demi|Condensed|Variable|Static|VF|ItalicVF)$",
                    RegexOption.IGNORE_CASE
                )
                val candidates = mutableMapOf<String, Pair<Int, DeviceFontOption>>()
                for (font in availableFonts) {
                    val file = try { font.file } catch (_: Throwable) { null } ?: continue
                    val readable = try { file.exists() && file.isFile && file.canRead() } catch (_: Throwable) { false }
                    if (!readable) continue
                    val rawStem = file.nameWithoutExtension
                    if (rawStem.isBlank()) continue
                    val lowerStem = rawStem.lowercase(Locale.US)
                    if (excludedTokens.any { lowerStem.contains(it) }) continue

                    var cleanFamily = rawStem
                    repeat(2) {
                        cleanFamily = cleanFamily.replace(weightSuffixRegex, "")
                    }
                    cleanFamily = cleanFamily
                        .replace(Regex("([a-z])([A-Z])"), "$1 $2")
                        .replace('_', ' ')
                        .replace('-', ' ')
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    if (cleanFamily.length < 3 || cleanFamily.length > 28) continue
                    val key = cleanFamily.lowercase(Locale.US)
                    if (key in builtInKeys) continue

                    val style = try { font.style } catch (_: Throwable) { null }
                    val weightDist = kotlin.math.abs((style?.weight ?: 400) - 400)
                    val slantPenalty = if ((style?.slant ?: 0) != 0) 500 else 0
                    val score = weightDist + slantPenalty

                    val existing = candidates[key]
                    if (existing == null || score < existing.first) {
                        candidates[key] = score to DeviceFontOption(
                            id = cleanFamily,
                            displayName = cleanFamily,
                            isBuiltIn = false,
                            systemFamilyName = null,
                            fontFilePath = file.absolutePath
                        )
                    }
                }
                candidates.values
                    .map { it.second }
                    .sortedBy { it.displayName.lowercase(Locale.US) }
                    .take(36)
                    .forEach { opt -> discovered[opt.id.lowercase(Locale.US)] = opt }
            } catch (_: Throwable) {
                // Safe fallback to curated built-in system fonts
            }
        }

        val combined = builtIn + discovered.values
        cachedDeviceFontOptions = combined
        return combined
    }

    /**
     * Resolves Android Typeface for the independent Custom Text Watermark (default bold).
     */
    fun resolveCustomTextTypeface(fontFamily: String): Typeface {
        return resolveCustomTextTypeface(fontFamily = fontFamily, weight = 700, italic = false)
    }

    /**
     * Resolves a cached Android Typeface for the given font family, independent numeric weight (400..800),
     * and italic flag. Fast O(1) cache hit during live camera preview and video recording.
     */
    fun resolveCustomTextTypeface(fontFamily: String, weight: Int, italic: Boolean): Typeface {
        val safeWeight = weight.coerceIn(100, 900)
        val normalized = fontFamily.trim().lowercase(Locale.US)
        val cacheKey = "$normalized|$safeWeight|$italic"
        customTextTypefaceCache[cacheKey]?.let { return it }

        val baseTypeface: Typeface = when (normalized) {
            "", "default" -> Typeface.DEFAULT
            "serif" -> Typeface.SERIF
            "monospace" -> Typeface.MONOSPACE
            "sans serif", "sans-serif" -> Typeface.SANS_SERIF
            "condensed", "sans-serif-condensed" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            "light", "sans-serif-light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "medium", "sans-serif-medium" -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            "black", "heavy sans", "sans-serif-black" -> Typeface.create("sans-serif-black", Typeface.NORMAL)
            "casual" -> Typeface.create("casual", Typeface.NORMAL)
            "cursive" -> Typeface.create("cursive", Typeface.NORMAL)
            "serif monospace", "serif mono", "serif-monospace" -> Typeface.create("serif-monospace", Typeface.NORMAL)
            else -> {
                val matched = getAvailableCustomTextFonts().firstOrNull {
                    it.id.equals(fontFamily.trim(), ignoreCase = true) ||
                        it.displayName.equals(fontFamily.trim(), ignoreCase = true)
                }
                val fromFile = matched?.fontFilePath?.let { path ->
                    try {
                        val f = File(path)
                        if (f.exists() && f.canRead()) Typeface.createFromFile(f) else null
                    } catch (_: Throwable) {
                        null
                    }
                }
                fromFile ?: try {
                    Typeface.create(matched?.systemFamilyName ?: fontFamily.trim(), Typeface.NORMAL)
                } catch (_: Throwable) {
                    Typeface.DEFAULT
                }
            }
        }

        val resolved: Typeface = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Typeface.create(baseTypeface, safeWeight, italic)
            } else {
                val style = when {
                    safeWeight >= 600 && italic -> Typeface.BOLD_ITALIC
                    safeWeight >= 600 -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                Typeface.create(baseTypeface, style)
            }
        } catch (_: Throwable) {
            baseTypeface
        }

        customTextTypefaceCache[cacheKey] = resolved
        return resolved
    }

    /**
     * Decodes a local image file with power-of-two downsampling so oversized images
     * never allocate excessive heap memory.
     */
    fun decodeSampledBitmapFromFile(filePath: String, maxDimensionPx: Int): Bitmap? {
        val safeMax = maxDimensionPx.coerceAtLeast(64)
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(filePath, boundsOpts)
            val srcW = boundsOpts.outWidth
            val srcH = boundsOpts.outHeight
            if (srcW <= 0 || srcH <= 0) {
                return BitmapFactory.decodeFile(filePath)
            }
            var inSampleSize = 1
            while ((srcW / (inSampleSize * 2)) >= safeMax || (srcH / (inSampleSize * 2)) >= safeMax) {
                inSampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
            }
            BitmapFactory.decodeFile(filePath, decodeOpts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadCustomImage(context: Context, uriString: String, targetWidthPx: Int = 512): Bitmap? {
        val maxDim = (targetWidthPx * 2).coerceIn(256, 1024)
        return try {
            val file = File(uriString)
            if (file.exists() && file.isFile && file.length() > 0) {
                val bitmap = decodeSampledBitmapFromFile(file.absolutePath, maxDim)
                if (bitmap != null) return bitmap
            }
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                val f = File(uri.path ?: uriString)
                if (f.exists()) {
                    decodeSampledBitmapFromFile(f.absolutePath, maxDim)
                } else null
            } else {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOpts)
                }
                var sampleSize = 1
                if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
                    while ((boundsOpts.outWidth / (sampleSize * 2)) >= maxDim ||
                        (boundsOpts.outHeight / (sampleSize * 2)) >= maxDim
                    ) {
                        sampleSize *= 2
                    }
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                }
            }
        } catch (e: Exception) {
            null
        }
    }


    /**
     * Shapes and borders the bitmap according to user config.
     */
    fun processLogoBitmap(
        source: Bitmap,
        config: OverlayConfig,
        targetWidthPx: Int
    ): Bitmap {
        val aspect = source.height.toFloat() / source.width.toFloat().coerceAtLeast(1f)
        val targetHeightPx = (targetWidthPx * aspect).toInt().coerceAtLeast(1)

        val scaled = if (source.width == targetWidthPx && source.height == targetHeightPx) {
            source
        } else {
            Bitmap.createScaledBitmap(source, targetWidthPx, targetHeightPx, true)
        }

        val output = Bitmap.createBitmap(targetWidthPx, targetHeightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(0f, 0f, targetWidthPx.toFloat(), targetHeightPx.toFloat())

        when (config.logoShape) {
            LogoShape.CIRCLE -> {
                val radius = min(targetWidthPx, targetHeightPx) / 2f
                val cx = targetWidthPx / 2f
                val cy = targetHeightPx / 2f
                canvas.drawCircle(cx, cy, radius, paint)
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                canvas.drawBitmap(scaled, 0f, 0f, paint)
                paint.xfermode = null

                // Draw border if requested
                if (config.logoBorderWidthDp > 0) {
                    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = (config.logoBorderWidthDp * (targetWidthPx / 100f)).coerceAtLeast(2f)
                        color = try { Color.parseColor(config.logoBorderColorHex) } catch (e: Exception) { Color.WHITE }
                    }
                    canvas.drawCircle(cx, cy, radius - borderPaint.strokeWidth / 2f, borderPaint)
                }
            }
            LogoShape.ROUNDED_CORNER -> {
                val cornerRadius = (config.logoCornerRadiusDp * (targetWidthPx / 80f)).coerceAtLeast(4f)
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                canvas.drawBitmap(scaled, 0f, 0f, paint)
                paint.xfermode = null

                // Draw border if requested
                if (config.logoBorderWidthDp > 0) {
                    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = (config.logoBorderWidthDp * (targetWidthPx / 100f)).coerceAtLeast(2f)
                        color = try { Color.parseColor(config.logoBorderColorHex) } catch (e: Exception) { Color.WHITE }
                    }
                    val insetRect = RectF(rect).apply {
                        inset(borderPaint.strokeWidth / 2f, borderPaint.strokeWidth / 2f)
                    }
                    canvas.drawRoundRect(insetRect, cornerRadius, cornerRadius, borderPaint)
                }
            }
            LogoShape.ORIGINAL -> {
                canvas.drawBitmap(scaled, 0f, 0f, paint)
                if (config.logoBorderWidthDp > 0) {
                    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = (config.logoBorderWidthDp * (targetWidthPx / 100f)).coerceAtLeast(2f)
                        color = try { Color.parseColor(config.logoBorderColorHex) } catch (e: Exception) { Color.WHITE }
                    }
                    val insetRect = RectF(rect).apply {
                        inset(borderPaint.strokeWidth / 2f, borderPaint.strokeWidth / 2f)
                    }
                    canvas.drawRect(insetRect, borderPaint)
                }
            }
        }

        if (scaled !== source && !scaled.isRecycled) {
            scaled.recycle()
        }

        return output
    }

    /**
     * Copies picked custom image to internal storage and returns file URI.
     */
    fun saveCustomLogoToInternalStorage(context: Context, sourceUri: Uri): String? {
        return try {
            val destinationFile = File(context.filesDir, "custom_logo_stamped.png")
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(destinationFile).use { output ->
                    input.copyTo(output)
                }
            }
            clearCache()
            Uri.fromFile(destinationFile).toString()
        } catch (e: Exception) {
            null
        }
    }

    // =========================================================================
    // BUILT-IN VECTOR/CANVAS LOGO PRESETS
    // =========================================================================



    /**
     * Generates CTECS PRO logo:
     * Highway divider shield + "CTECS PRO" + "Highways & Survey Documentation"
     */
    fun generateCtecsPreset(width: Int): Bitmap {
        val height = (width * 0.40f).toInt().coerceAtLeast(60)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scale = width / 360f

        val iconSize = height * 0.78f
        val iconX = height * 0.12f
        val iconY = (height - iconSize) / 2f

        // Blue / Cyan Shield
        val shieldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0284C7")
            style = Paint.Style.FILL
        }
        val shieldPath = Path().apply {
            moveTo(iconX + iconSize / 2f, iconY)
            lineTo(iconX + iconSize, iconY + iconSize * 0.25f)
            lineTo(iconX + iconSize * 0.85f, iconY + iconSize * 0.85f)
            lineTo(iconX + iconSize / 2f, iconY + iconSize)
            lineTo(iconX + iconSize * 0.15f, iconY + iconSize * 0.85f)
            lineTo(iconX, iconY + iconSize * 0.25f)
            close()
        }
        canvas.drawPath(shieldPath, shieldPaint)

        // Road stripes inside shield
        val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3f * scale
            style = Paint.Style.STROKE
        }
        canvas.drawLine(iconX + iconSize / 2f, iconY + iconSize * 0.2f, iconX + iconSize / 2f, iconY + iconSize * 0.8f, stripePaint)

        val textStartX = iconX + iconSize + 12f * scale
        val titleY = iconY + iconSize * 0.55f

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 0, 0, 0)
            textSize = 28f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            style = Paint.Style.STROKE
            strokeWidth = 3f * scale
        }
        canvas.drawText("CTECS PRO", textStartX, titleY, shadowPaint)
        canvas.drawText("CTECS PRO", textStartX, titleY, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            textSize = 12f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("Highway & Chainage Camera", textStartX, titleY + 16f * scale, subPaint)

        return bitmap
    }

    /**
     * Generates NHAI (National Highways Authority) road authority emblem.
     */
    fun generateNhaiPreset(width: Int): Bitmap {
        val height = (width * 0.40f).toInt().coerceAtLeast(60)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scale = width / 360f

        val iconSize = height * 0.78f
        val iconX = height * 0.12f
        val iconY = (height - iconSize) / 2f
        val radius = iconSize / 2f

        // Orange / Saffron circle
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EA580C")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(iconX + radius, iconY + radius, radius, bgPaint)

        // Road wedge
        val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val roadPath = Path().apply {
            moveTo(iconX + radius, iconY + radius * 0.3f)
            lineTo(iconX + radius + radius * 0.6f, iconY + radius * 1.7f)
            lineTo(iconX + radius - radius * 0.6f, iconY + radius * 1.7f)
            close()
        }
        canvas.drawPath(roadPath, roadPaint)

        val textStartX = iconX + iconSize + 12f * scale
        val titleY = iconY + iconSize * 0.55f

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 0, 0, 0)
            textSize = 28f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            style = Paint.Style.STROKE
            strokeWidth = 3f * scale
        }
        canvas.drawText("NHAI", textStartX, titleY, shadowPaint)
        canvas.drawText("NHAI", textStartX, titleY, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FDBA74")
            textSize = 12f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText("National Highways Authority", textStartX, titleY + 16f * scale, subPaint)

        return bitmap
    }

    /**
     * Generates Survey & QC Approved circular badge.
     */
    fun generateSurveySealPreset(width: Int): Bitmap {
        val size = width.coerceAtLeast(100)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scale = size / 200f
        val center = size / 2f
        val radius = center - 6f * scale

        // Seal Outer Ring
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#059669") // Emerald
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, radius, ringPaint)

        // Inner Circle
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#065F46")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, radius * 0.85f, innerPaint)

        // Gold Ring border
        val goldBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FBBF24")
            style = Paint.Style.STROKE
            strokeWidth = 3f * scale
        }
        canvas.drawCircle(center, center, radius * 0.85f, goldBorder)

        // Center Text
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 16f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("QUALITY", center, center - 6f * scale, textPaint)
        canvas.drawText("APPROVED", center, center + 14f * scale, textPaint)

        val sealTag = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FDE68A")
            textSize = 9f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("★ HIGHWAY QC ★", center, center + 32f * scale, sealTag)

        return bitmap
    }
}
