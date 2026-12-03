package com.v2ray.ang.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import com.v2ray.ang.R
import java.lang.ref.WeakReference

/**
 * Glass panel chrome (rounded clip). Real-time backdrop capture is disabled on many OEM
 * builds (e.g. MIUI) where PixelCopy + blur produces corrupted rainbow tiles.
 */
private const val BACKDROP_CAPTURE_ENABLED = false

object SumraxGlassBackdrop {
    private val controllers = ArrayList<WeakReference<GlassBackdropController>>()

    fun enable(view: View) {
        if (view.getTag(R.id.tag_glass_backdrop) != null) return
        val blurPx = view.resources.getDimensionPixelSize(R.dimen.sumrax_glass_blur_radius)
        val cornerPx = view.resources.getDimension(R.dimen.sumrax_glass_panel_corner)
        val controller = GlassBackdropController(view, blurPx, cornerPx)
        view.setTag(R.id.tag_glass_backdrop, controller)
        controllers.add(WeakReference(controller))
        controller.attach()
    }

    fun refreshAll() {
        controllers.mapNotNull { it.get() }.forEach { it.scheduleRefresh() }
        controllers.removeAll { it.get() == null }
    }
}

private class GlassBackdropController(
    private val view: View,
    private val blurRadiusPx: Int,
    private val cornerRadiusPx: Float,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val glassOverlay: Drawable? =
        view.background?.constantState?.newDrawable()?.mutate()
    private var attached = false
    private val refreshRunnable = Runnable { captureBackdrop() }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit

        override fun onViewDetachedFromWindow(v: View) {
            v.removeCallbacks(refreshRunnable)
        }
    }

    fun attach() {
        if (attached) return
        attached = true
        view.addOnAttachStateChangeListener(attachListener)
        applyRoundClip()
        if (!BACKDROP_CAPTURE_ENABLED) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            scheduleLayoutThenCapture()
        }
    }

    fun scheduleRefresh() {
        if (!BACKDROP_CAPTURE_ENABLED) return
        if (!attached || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        view.removeCallbacks(refreshRunnable)
        view.postDelayed(refreshRunnable, 120L)
    }

    private fun scheduleLayoutThenCapture() {
        view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (view.width > 0 && view.height > 0) {
                    view.viewTreeObserver.removeOnPreDrawListener(this)
                    scheduleRefresh()
                }
                return true
            }
        })
    }

    private fun captureBackdrop() {
        if (!view.isShown || view.width <= 0 || view.height <= 0) return
        val window = view.context.findActivity()?.window ?: return
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val w = view.width
        val h = view.height
        val scale = 6
        val capW = (w / scale).coerceAtLeast(1)
        val capH = (h / scale).coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888)
        val src = Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)
        val prevAlpha = view.alpha
        view.alpha = 0f
        try {
            PixelCopy.request(window, src, bitmap, { result ->
                view.alpha = prevAlpha
                if (result != PixelCopy.SUCCESS) {
                    bitmap.recycle()
                    restoreGlassOnly()
                    return@request
                }
                try {
                    val blurred = blurBitmap(bitmap, (blurRadiusPx / scale).toFloat().coerceAtLeast(1f))
                    applyBlurredLayer(blurred)
                    applyRoundClip()
                } catch (_: Exception) {
                    restoreGlassOnly()
                } finally {
                    bitmap.recycle()
                }
            }, mainHandler)
        } catch (_: Exception) {
            view.alpha = prevAlpha
            bitmap.recycle()
            restoreGlassOnly()
        }
    }

    private fun applyBlurredLayer(blurred: Bitmap) {
        val scaled = Bitmap.createScaledBitmap(blurred, view.width, view.height, true)
        if (scaled !== blurred) blurred.recycle()
        val layers = listOfNotNull(
            BitmapDrawable(view.resources, scaled),
            glassOverlay,
        )
        view.background = LayerDrawable(layers.toTypedArray())
    }

    private fun restoreGlassOnly() {
        if (glassOverlay != null) {
            view.background = glassOverlay
        }
    }

    private fun applyRoundClip() {
        if (cornerRadiusPx <= 0f) return
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, cornerRadiusPx)
            }
        }
        view.clipToOutline = true
    }

    private fun blurBitmap(source: Bitmap, radius: Float): Bitmap {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return source
        val r = radius.toInt().coerceIn(1, 25)
        return try {
            blurWithRenderNode(source, radius)
        } catch (_: Exception) {
            boxBlur(source, r)
        }
    }

    private fun blurWithRenderNode(source: Bitmap, radius: Float): Bitmap {
        val w = source.width
        val h = source.height
        val node = RenderNode("sumrax_glass_blur")
        node.setPosition(0, 0, w, h)
        node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        val recorder = node.beginRecording()
        recorder.drawBitmap(source, 0f, 0f, null)
        node.endRecording()
        val out = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Bitmap.createBitmap(w, h, Bitmap.Config.HARDWARE)
        } else {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        Canvas(out).drawRenderNode(node)
        if (out.config == Bitmap.Config.HARDWARE) {
            return out.copy(Bitmap.Config.ARGB_8888, false)
        }
        return out
    }

    private fun boxBlur(source: Bitmap, radius: Int): Bitmap {
        val w = source.width
        val h = source.height
        val inPx = IntArray(w * h)
        source.getPixels(inPx, 0, w, 0, 0, w, h)
        val kernel = radius * 2 + 1
        val rSum = IntArray(w * h)
        var gSum = IntArray(w * h)
        var bSum = IntArray(w * h)
        for (y in 0 until h) {
            var rAcc = 0
            var gAcc = 0
            var bAcc = 0
            for (i in -radius..radius) {
                val px = inPx[y * w + i.coerceIn(0, w - 1)]
                rAcc += (px shr 16) and 0xFF
                gAcc += (px shr 8) and 0xFF
                bAcc += px and 0xFF
            }
            for (x in 0 until w) {
                rSum[y * w + x] = rAcc
                gSum[y * w + x] = gAcc
                bSum[y * w + x] = bAcc
                val removeX = (x - radius).coerceAtLeast(0)
                val addX = (x + radius + 1).coerceAtMost(w - 1)
                val remove = inPx[y * w + removeX]
                val add = inPx[y * w + addX]
                rAcc += ((add shr 16) and 0xFF) - ((remove shr 16) and 0xFF)
                gAcc += ((add shr 8) and 0xFF) - ((remove shr 8) and 0xFF)
                bAcc += (add and 0xFF) - (remove and 0xFF)
            }
        }
        val temp = IntArray(w * h)
        for (x in 0 until w) {
            var rAcc = 0
            var gAcc = 0
            var bAcc = 0
            for (i in -radius..radius) {
                val idx = i.coerceIn(0, h - 1) * w + x
                rAcc += rSum[idx]
                gAcc += gSum[idx]
                bAcc += bSum[idx]
            }
            for (y in 0 until h) {
                val idx = y * w + x
                val a = (inPx[idx] ushr 24) and 0xFF
                temp[idx] = (a shl 24) or
                    ((rAcc / kernel) shl 16) or
                    ((gAcc / kernel) shl 8) or
                    (bAcc / kernel)
                val removeY = (y - radius).coerceAtLeast(0)
                val addY = (y + radius + 1).coerceAtMost(h - 1)
                val removeIdx = removeY * w + x
                val addIdx = addY * w + x
                rAcc += rSum[addIdx] - rSum[removeIdx]
                gAcc += gSum[addIdx] - gSum[removeIdx]
                bAcc += bSum[addIdx] - bSum[removeIdx]
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(temp, 0, w, 0, 0, w, h)
        return out
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}