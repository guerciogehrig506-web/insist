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
 * 直线推进式进度条背景：深色圆角胶囊底座 + 从左侧直线推进的渐变填充，
 * 填充末端有一道高亮推进线，并有一条半透明白色光带在已填充区域内循环扫描。
 *
 * 与文字层（[FluidProgressView]）叠加显示，数值变化时带缓动推进。
 */
class LinearProgressBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private var cornerRadius = 16f * density
    private var colorDark = Color.parseColor("#1A1330")
    private var accentA = Color.parseColor("#7042FF")
    private var accentB = Color.parseColor("#42F58D")

    private var targetValue = 0f
    private var displayValue = 0f
    private var scanPhase = 0f

    private var valueAnimator: ValueAnimator? = null
    private var scanAnimator: ValueAnimator? = null
    private var animationEnabled = false

    private val basePaint = Paint(ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(ANTI_ALIAS_FLAG)
    private val bandPaint = Paint(ANTI_ALIAS_FLAG)

    private val rect = RectF()
    private val clipPath = Path()
    private val bandPath = Path()

    fun setCornerRadius(radius: Float) {
        cornerRadius = radius
        invalidate()
    }

    fun setColors(dark: Int, start: Int, end: Int) {
        colorDark = dark
        accentA = start
        accentB = end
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
            duration = 700L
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
        animationEnabled = true
        startScan()
    }

    fun pauseAnimation() {
        animationEnabled = false
        scanAnimator?.cancel()
        scanAnimator = null
    }

    private fun startScan() {
        if (scanAnimator != null) return
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200L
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

        // 底座
        basePaint.color = colorDark
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, basePaint)

        val fillWidth = w * (displayValue / 100f).coerceIn(0f, 1f)
        if (fillWidth <= 0.5f) return

        clipPath.reset()
        clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // 直线推进的渐变填充（渐变以整条为基准，颜色随推进保持稳定）
        fillPaint.shader = LinearGradient(
            0f, 0f, w, 0f,
            accentA, accentB, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, fillWidth, h, fillPaint)
        fillPaint.shader = null

        // 光带扫描：仅在已填充区域内循环扫过
        if (animationEnabled) {
            val bandWidth = w * 0.16f
            val travel = fillWidth + bandWidth
            val bx = -bandWidth + travel * scanPhase
            bandPath.reset()
            bandPath.moveTo(bx, 0f)
            bandPath.lineTo(bx + bandWidth * 0.6f, 0f)
            bandPath.lineTo(bx + bandWidth * 0.2f, h)
            bandPath.lineTo(bx - bandWidth * 0.4f, h)
            bandPath.close()
            bandPaint.color = Color.argb(70, 255, 255, 255)
            canvas.drawPath(bandPath, bandPaint)
        }

        // 推进末端高亮线，强调“直线推进”的边界
        edgePaint.color = Color.argb(130, 255, 255, 255)
        val edgeStart = (fillWidth - 1.6f * density).coerceAtLeast(0f)
        canvas.drawRect(edgeStart, 0f, fillWidth, h, edgePaint)

        canvas.restore()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animationEnabled) startScan()
    }

    override fun onDetachedFromWindow() {
        valueAnimator?.cancel()
        scanAnimator?.cancel()
        scanAnimator = null
        super.onDetachedFromWindow()
    }
}
