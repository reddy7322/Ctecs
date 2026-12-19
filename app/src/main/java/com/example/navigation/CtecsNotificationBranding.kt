package com.example.navigation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.example.R
import java.lang.ref.SoftReference

/**
 * Shared visual branding helpers for all CTECS Android system notifications.
 * Keeps monochrome small status-bar icons compliant with Android's white+alpha mask rule
 * while providing a crisp aspect-preserved brand large-icon for notification cards where supported.
 */
object CtecsNotificationBranding {
    const val BRAND_ACCENT_COLOR: Int = 0xFF0EA5E9.toInt()
    const val ALERT_WARNING_COLOR: Int = 0xFFF59E0B.toInt()
    const val ALERT_ARRIVAL_COLOR: Int = 0xFF10B981.toInt()
    const val ALERT_ERROR_COLOR: Int = 0xFFEF4444.toInt()

    private const val LARGE_ICON_SIZE_PX = 128
    private const val PADDING_FRACTION = 0.12f
    private const val CORNER_RADIUS_FRACTION = 0.22f

    @Volatile
    private var cachedLargeIconRef: SoftReference<Bitmap>? = null

    fun getBrandLargeIcon(context: Context): Bitmap? {
        cachedLargeIconRef?.get()?.takeIf { !it.isRecycled }?.let { return it }
        return synchronized(this) {
            cachedLargeIconRef?.get()?.takeIf { !it.isRecycled }?.let { return@synchronized it }
            val fallbackResIds = intArrayOf(
                R.drawable.app_logo,
                R.drawable.app_icon_asset,
                R.drawable.ctecs_logo_light,
                R.mipmap.ic_launcher
            )
            var decoded: Bitmap? = null
            for (resId in fallbackResIds) {
                decoded = decodeSampledBitmap(context, resId, LARGE_ICON_SIZE_PX * 2)
                if (decoded != null) break
            }
            if (decoded == null) return@synchronized null

            val finalBmp = try {
                renderBrandedSquare(decoded, LARGE_ICON_SIZE_PX).also {
                    if (it !== decoded) decoded.recycle()
                }
            } catch (_: Throwable) {
                decoded
            }
            cachedLargeIconRef = SoftReference(finalBmp)
            finalBmp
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

    private fun renderBrandedSquare(source: Bitmap, targetPx: Int): Bitmap {
        val output = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val cornerRadius = targetPx * CORNER_RADIUS_FRACTION
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(0f, 0f, targetPx.toFloat(), targetPx.toFloat()),
            cornerRadius,
            cornerRadius,
            bgPaint
        )

        val srcBounds = findContentBounds(source)
        val srcW = srcBounds.width().coerceAtLeast(1).toFloat()
        val srcH = srcBounds.height().coerceAtLeast(1).toFloat()
        val maxContentPx = targetPx * (1f - PADDING_FRACTION * 2f)
        val scale = minOf(maxContentPx / srcW, maxContentPx / srcH)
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
                val alpha = (pixels[rowOffset + x] ushr 24) and 0xFF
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
