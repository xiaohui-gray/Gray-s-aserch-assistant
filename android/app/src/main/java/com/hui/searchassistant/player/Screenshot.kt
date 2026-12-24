package com.hui.searchassistant.player

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.PixelCopy
import android.view.View
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** 截取播放器区域（PixelCopy，无需 MediaProjection 授权），长边缩到 maxEdge，JPEG data URL */
class Screenshot {

    suspend fun capture(activity: Activity, view: View, maxEdge: Int = 1300, quality: Int = 85): String? {
        val bmp = copyView(activity, view) ?: return null
        return withContext(Dispatchers.IO) {
            val scaled = scale(bmp, maxEdge)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }

    private suspend fun copyView(activity: Activity, view: View): Bitmap? =
        withContext(Dispatchers.Main) {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) return@withContext null
            val loc = IntArray(2)
            view.getLocationInWindow(loc)
            val rect = Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            suspendCancellableCoroutine { cont ->
                try {
                    PixelCopy.request(
                        activity.window, rect, bmp,
                        { r -> if (cont.isActive) cont.resume(if (r == PixelCopy.SUCCESS) bmp else null) },
                        Handler(Looper.getMainLooper())
                    )
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

    private fun scale(src: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = maxOf(src.width, src.height)
        if (longEdge <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longEdge
        return Bitmap.createScaledBitmap(src, (src.width * ratio).toInt().coerceAtLeast(1), (src.height * ratio).toInt().coerceAtLeast(1), true)
    }
}
