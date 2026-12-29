package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Paint.ANTI_ALIAS_FLAG
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * 渐变圆角进度轨道：对应 Compose 参考实现中的
 * Box(track #E2E8F0) + Box(fill Brush.horizontalGradient)。
 * 高 10dp、全圆角，数值变化时平滑推进。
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

    private val trackPaint = Paint(ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(ANTI_ALIAS_FLAG)
    private val rect = RectF()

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
    }

    override fun onDetachedFromWindow() {
        valueAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
