package com.v2ray.ang.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.v2ray.ang.R
import kotlin.math.min

/**
 * Frosted-glass connect control with amber halo; yellow arc while connecting, full ring when connected.
 */
class SumrakPowerButtonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class PowerState { IDLE, CONNECTING, CONNECTED, ERROR }

    var powerState: PowerState = PowerState.IDLE
        set(value) {
            if (field == value) return
            field = value
            ringAnimator?.cancel()
            glowAnimator?.cancel()
            ringAnimator = if (value == PowerState.CONNECTING) {
                ValueAnimator.ofFloat(0f, 360f).apply {
                    duration = 1400
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        ringRotation = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            } else {
                ringRotation = 0f
                null
            }
            when (value) {
                PowerState.IDLE, PowerState.ERROR -> glowAlpha = GLOW_IDLE
                PowerState.CONNECTED -> glowAlpha = GLOW_CONNECTED
                PowerState.CONNECTING -> {
                    glowAnimator = ValueAnimator.ofFloat(GLOW_CONNECT_MIN, GLOW_CONNECT_MAX).apply {
                        duration = 1200
                        repeatCount = ValueAnimator.INFINITE
                        repeatMode = ValueAnimator.REVERSE
                        interpolator = LinearInterpolator()
                        addUpdateListener {
                            glowAlpha = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            }
            invalidate()
        }

    private var ringRotation = 0f
    private var pressScale = 1f
    private var ringAnimator: ValueAnimator? = null
    private var glowAnimator: ValueAnimator? = null
    private var glowAlpha = GLOW_IDLE

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val spinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcBounds = RectF()
    private val powerIcon = ContextCompat.getDrawable(context, R.drawable.ic_sumrax_power_symbol)!!.mutate()

    init {
        setWillNotDraw(false)
    }

    override fun onDetachedFromWindow() {
        ringAnimator?.cancel()
        glowAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressScale = 0.94f
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressScale = 1f
                invalidate()
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val baseR = min(width, height) * 0.44f
        val outerR = baseR * pressScale

        drawRadialGlow(canvas, cx, cy, min(width, height))

        drawGlassDisc(canvas, cx, cy, outerR)

        val accent = ContextCompat.getColor(context, R.color.sumrax_ui_accent)
        val graphite = ContextCompat.getColor(context, R.color.sumrax_glass_panel_stroke)

        val ringR = outerR + 6f * d
        ringPaint.strokeWidth = 2.5f * d
        arcBounds.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)

        when (powerState) {
            PowerState.CONNECTED -> {
                ringPaint.color = accent
                canvas.drawArc(arcBounds, -90f, 360f, false, ringPaint)
            }
            PowerState.CONNECTING -> {
                ringPaint.color = Color.argb(60, 255, 255, 255)
                canvas.drawArc(arcBounds, -90f, 360f, false, ringPaint)
                spinPaint.strokeWidth = 4f * d
                spinPaint.color = accent
                canvas.save()
                canvas.rotate(ringRotation, cx, cy)
                canvas.drawArc(arcBounds, -90f, 72f, false, spinPaint)
                canvas.restore()
            }
            PowerState.IDLE, PowerState.ERROR -> {
                ringPaint.color = graphite
                canvas.drawArc(arcBounds, -90f, 360f, false, ringPaint)
            }
        }

        DrawableCompat.setTint(powerIcon, accent)
        val iconHalf = outerR * 0.38f
        powerIcon.setBounds(
            (cx - iconHalf).toInt(),
            (cy - iconHalf).toInt(),
            (cx + iconHalf).toInt(),
            (cy + iconHalf).toInt(),
        )
        powerIcon.draw(canvas)
    }

    private fun drawGlassDisc(canvas: Canvas, cx: Float, cy: Float, outerR: Float) {
        fillPaint.shader = RadialGradient(
            cx,
            cy - outerR * 0.35f,
            outerR * 1.15f,
            intArrayOf(
                Color.argb(238, 0x2A, 0x2E, 0x36),
                Color.argb(217, 0x1C, 0x20, 0x26),
                Color.argb(205, 0x10, 0x12, 0x16),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, outerR, fillPaint)
        fillPaint.shader = null

        rimPaint.strokeWidth = 1.2f * resources.displayMetrics.density
        rimPaint.color = Color.argb(26, 255, 255, 255)
        canvas.drawCircle(cx, cy, outerR - 0.5f * resources.displayMetrics.density, rimPaint)

        val topY = cy - outerR * 0.92f
        specularPaint.shader = LinearGradient(
            cx,
            topY,
            cx,
            cy - outerR * 0.15f,
            intArrayOf(
                Color.argb(72, 255, 255, 255),
                Color.argb(12, 255, 255, 255),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP,
        )
        val specBounds = RectF(cx - outerR * 0.82f, topY, cx + outerR * 0.82f, cy + outerR * 0.1f)
        canvas.drawArc(specBounds, 200f, 140f, true, specularPaint)
        specularPaint.shader = null
    }

    private fun drawRadialGlow(canvas: Canvas, cx: Float, cy: Float, size: Int) {
        val glowRadius = size * 0.58f
        val centerAlpha = (glowAlpha * 255f).toInt().coerceIn(0, 255)
        val innerColor = Color.argb(centerAlpha, 0xFF, 0xD6, 0x00)
        glowPaint.shader = RadialGradient(
            cx,
            cy,
            glowRadius,
            intArrayOf(innerColor, Color.TRANSPARENT),
            floatArrayOf(0.05f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)
        glowPaint.shader = null
    }

    companion object {
        private const val GLOW_IDLE = 0.11f
        private const val GLOW_CONNECT_MIN = 0.13f
        private const val GLOW_CONNECT_MAX = 0.17f
        private const val GLOW_CONNECTED = 0.15f
    }
}