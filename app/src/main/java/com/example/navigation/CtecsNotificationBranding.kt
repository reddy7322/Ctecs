package com.example.navigation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.R
import java.lang.ref.SoftReference

/**
 * Shared visual branding helpers for all CTECS Android system notifications.
 * Keeps monochrome small status-bar icons compliant with Android's white+alpha mask rule
 * while providing a crisp downsampled brand large-icon for notification cards where supported.
 */
object CtecsNotificationBranding {
    const val BRAND_ACCENT_COLOR: Int = 0xFF0EA5E9.toInt()
    const val ALERT_WARNING_COLOR: Int = 0xFFF59E0B.toInt()
    const val ALERT_ARRIVAL_COLOR: Int = 0xFF10B981.toInt()
    const val ALERT_ERROR_COLOR: Int = 0xFFEF4444.toInt()

    @Volatile
    private var cachedLargeIconRef: SoftReference<Bitmap>? = null

    fun getBrandLargeIcon(context: Context): Bitmap? {
        cachedLargeIconRef?.get()?.takeIf { !it.isRecycled }?.let { return it }
        return synchronized(this) {
            cachedLargeIconRef?.get()?.takeIf { !it.isRecycled }?.let { return@synchronized it }
            try {
                val opts = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeResource(context.resources, R.drawable.app_icon_asset, opts)
                val targetPx = 128
                var sample = 1
                while ((opts.outWidth / sample) > targetPx * 2 && (opts.outHeight / sample) > targetPx * 2) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = BitmapFactory.decodeResource(context.resources, R.drawable.app_icon_asset, decodeOpts)
                    ?: return@synchronized null
                val finalBmp = if (decoded.width > targetPx || decoded.height > targetPx) {
                    Bitmap.createScaledBitmap(decoded, targetPx, targetPx, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
                cachedLargeIconRef = SoftReference(finalBmp)
                finalBmp
            } catch (_: Throwable) {
                null
            }
        }
    }
}
