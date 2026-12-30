package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Paint.ANTI_ALIAS_FLAG
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * 渐变圆角进度轨道：轨道 + 单色双段横向渐变填充 + 柔和扫光。
 *
 * 扫光为一条很淡的白色三角渐变光带，仅在已填充区域内缓慢扫过，
 * 扫完停留片刻再重新开始，用于辅助凸显进度，不喧宾夺主。
 */
class LinearProgressTrackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private var trackColor = Color.parseColor("#E2E8F0")
    private var gradientStart = Color.parseColor("#38BDF8")
    private var gradientEnd = Color.parseColor("#3B82F6")

    private var targetValue = 0f
    private var displayValue = 0f
    private var valueAnimator: ValueAnimator? = null

    private var scanPhase = 0f
    private var scanAnimator: ValueAnimator? = null
    private var paused = false

    private val trackPaint = Paint(ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(ANTI_ALIAS_FLAG)
    private val bandPaint = Paint(ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clipPath = Path()

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setGradient(start: Int, end: Int) {
        gradientStart = start
        gradientEnd = end
        invalidate()
    }

    fun setProgress(value: Int, animate: Boolean = true) {
        val v = value.coerceIn(0, 100).toFloat()
        targetValue = v
        contentDescription = "${v.toInt()}%"
        if (!animate) {
            valueAnimator?.cancel()
            displayValue = v
            invalidate()
            return
        }
        if (abs(v - displayValue) < 0.1f) return
        valueAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(displayValue, v).apply {
            duration = 620L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                displayValue = it.animatedValue as Float
                invalidate()
            }
        }
        valueAnimator = animator
        animator.start()
    }

    fun resumeAnimation() {
        paused = false
        startScan()
    }

    fun pauseAnimation() {
        paused = true
        scanAnimator?.cancel()
        scanAnimator = null
    }

    private fun startScan() {
        if (scanAnimator != null || paused) return
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3400L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                scanPhase = it.animatedValue as Float
                invalidate()
            }
        }
        scanAnimator = animator
        animator.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = h / 2f

        // 轨道
        trackPaint.color = trackColor
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, trackPaint)

        val fillWidth = w * (displayValue / 100f).coerceIn(0f, 1f)
        if (fillWidth <= 0.5f) return

        // 双色横向渐变填充
        fillPaint.shader = LinearGradient(
            0f, 0f, fillWidth, 0f,
            gradientStart, gradientEnd, Shader.TileMode.CLAMP,
        )
        rect.set(0f, 0f, fillWidth, h)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        fillPaint.shader = null

        drawSweep(canvas, fillWidth, h, r)
    }

    /** 柔和扫光：淡白色三角渐变光带，在填充区域内扫过后停留片刻。 */
    private fun drawSweep(canvas: Canvas, fillWidth: Float, h: Float, r: Float) {
        if (paused || scanAnimator == null) return
        // 前 65% 时间扫过，其余时间光带停在区域外（形成自然的停顿）
        val p = if (scanPhase < 0.65f) scanPhase / 0.65f else 1f
        val bandWidth = width * 0.22f
        val bx = -bandWidth + (fillWidth + 2f * bandWidth) * p
        if (bx > fillWidth) return

        clipPath.reset()
        clipPath.addRoundRect(0f, 0f, fillWidth, h, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        bandPaint.shader = LinearGradient(
            bx, 0f, bx + bandWidth, 0f,
            intArrayOf(Color.TRANSPARENT, Color.argb(42, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, fillWidth, h, bandPaint)
        bandPaint.shader = null
        canvas.restore()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!paused) startScan()
    }

    override fun onDetachedFromWindow() {
        valueAnimator?.cancel()
        scanAnimator?.cancel()
        scanAnimator = null
        super.onDetachedFromWindow()
    }
}
