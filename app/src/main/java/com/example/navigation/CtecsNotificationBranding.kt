package com.example.navigation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.app.NotificationCompat
import com.example.R
import java.lang.ref.SoftReference
import kotlin.math.hypot

/**
 * Shared visual branding helpers for all CTECS Android system notifications.
 *
 * - Keeps the status-bar small icon (`ic_stat_ctecs_nav`) strictly monochrome white + alpha.
 * - Renders the complete original full-color CTECS app logo (`app_logo.png`) on a clean solid
 *   white plate sized for circular and rounded-square notification masks with zero cropping.
 */
object CtecsNotificationBranding {
    const val BRAND_ACCENT_COLOR: Int = 0xFF0EA5E9.toInt()
    const val ALERT_WARNING_COLOR: Int = 0xFFF59E0B.toInt()
    const val ALERT_ARRIVAL_COLOR: Int = 0xFF10B981.toInt()
    const val ALERT_ERROR_COLOR: Int = 0xFFEF4444.toInt()

    private const val MIN_LARGE_ICON_SIZE_PX = 128
    private const val MAX_LARGE_ICON_SIZE_PX = 256
    private const val SQUARE_SAFE_FRACTION = 0.78f
    private const val CIRCLE_DIAGONAL_SAFE_FRACTION = 0.86f

    @Volatile
    private var cachedLargeIconRef: SoftReference<Bitmap>? = null

    @Volatile
    private var cachedLargeIconSizePx: Int = 0

    /**
     * Applies consistent CTECS branding to any [NotificationCompat.Builder]:
     * monochrome status-bar small icon and semantic accent tint.
     *
     * Does NOT attach a duplicate large icon by default because Android 12+ notification
     * headers already display the CTECS app icon on the left side. Pass [includeLargeIcon] = true
     * only when a dedicated presentation genuinely requires the full-color white-backed logo.
     */
    fun applyBranding(
        builder: NotificationCompat.Builder,
        context: Context,
        accentColor: Int = BRAND_ACCENT_COLOR,
        includeLargeIcon: Boolean = false
    ): NotificationCompat.Builder {
        builder
            .setSmallIcon(R.drawable.ic_stat_ctecs_nav)
            .setColor(accentColor)
        if (includeLargeIcon) {
            getBrandLargeIcon(context)?.let { builder.setLargeIcon(it) }
        }
        return builder
    }

    fun getBrandLargeIcon(context: Context): Bitmap? {
        val targetPx = resolveTargetLargeIconSizePx(context)
        cachedLargeIconRef?.get()?.takeIf { !it.isRecycled && cachedLargeIconSizePx == targetPx }?.let {
            return it
        }
        return synchronized(this) {
            cachedLargeIconRef?.get()?.takeIf { !it.isRecycled && cachedLargeIconSizePx == targetPx }?.let {
                return@synchronized it
            }
            val fallbackResIds = intArrayOf(
                R.drawable.app_logo,
                R.drawable.ctecs_logo_light,
                R.drawable.app_icon_asset,
                R.mipmap.ic_launcher
            )
            var decoded: Bitmap? = null
            for (resId in fallbackResIds) {
                decoded = decodeSampledBitmap(context, resId, targetPx * 2)
                if (decoded != null) break
            }
            if (decoded == null) return@synchronized null

            val finalBmp = try {
                renderBrandedPlate(decoded, targetPx).also {
                    if (it !== decoded) decoded.recycle()
                }
            } catch (_: Throwable) {
                decoded
            }
            cachedLargeIconSizePx = targetPx
            cachedLargeIconRef = SoftReference(finalBmp)
            finalBmp
        }
    }

    private fun resolveTargetLargeIconSizePx(context: Context): Int {
        return try {
            val systemWidth = context.resources.getDimensionPixelSize(android.R.dimen.notification_large_icon_width)
            systemWidth.coerceIn(MIN_LARGE_ICON_SIZE_PX, MAX_LARGE_ICON_SIZE_PX)
        } catch (_: Throwable) {
            MIN_LARGE_ICON_SIZE_PX
        }
    }

    private fun decodeSampledBitmap(
        context: Context,
        resId: Int,
        maxDimensionPx: Int
    ): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, resId, boundsOpts)
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

            var sampleSize = 1
            while ((boundsOpts.outWidth / sampleSize) > maxDimensionPx * 2 &&
                (boundsOpts.outHeight / sampleSize) > maxDimensionPx * 2
            ) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeResource(context.resources, resId, decodeOpts)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Draws the full original logo onto a solid full-bleed white plate with circular-inscribed
     * padding so Android's circular, squircle, and rounded-square notification masks never crop
     * any corner or detail of the CTECS logo on dark or light themes.
     */
    private fun renderBrandedPlate(source: Bitmap, targetPx: Int): Bitmap {
        val output = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.WHITE)

        val srcBounds = findContentBounds(source)
        val srcW = srcBounds.width().coerceAtLeast(1).toFloat()
        val srcH = srcBounds.height().coerceAtLeast(1).toFloat()
        val maxContentPx = targetPx * SQUARE_SAFE_FRACTION
        val maxDiagonalPx = targetPx * CIRCLE_DIAGONAL_SAFE_FRACTION
        val srcDiagonal = hypot(srcW.toDouble(), srcH.toDouble()).toFloat().coerceAtLeast(1f)
        val scale = minOf(maxContentPx / srcW, maxContentPx / srcH, maxDiagonalPx / srcDiagonal)
        val drawW = srcW * scale
        val drawH = srcH * scale
        val left = (targetPx - drawW) / 2f
        val top = (targetPx - drawH) / 2f

        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, srcBounds, RectF(left, top, left + drawW, top + drawH), bitmapPaint)
        return output
    }

    private fun findContentBounds(bitmap: Bitmap): Rect {
        val w = bitmap.width
        val h = bitmap.height
        if (!bitmap.hasAlpha() || w <= 0 || h <= 0) {
            return Rect(0, 0, w, h)
        }
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val pixel = pixels[rowOffset + x]
                val alpha = (pixel ushr 24) and 0xFF
                if (alpha > 16) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX >= minX && maxY >= minY) {
            Rect(minX, minY, maxX + 1, maxY + 1)
        } else {
            Rect(0, 0, w, h)
        }
    }
}
