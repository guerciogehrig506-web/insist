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
import android.view.animation.PathInterpolator
import com.google.android.material.color.MaterialColors
import kotlin.math.abs

/**
 * 精致线性进度轨道（Underlay 风格）：
 * 浅色卡片上一条极细的胶囊轨道，进度以单一指标色平滑推进，
 * 颜色沿推进方向轻微渐隐，末端带一处柔和亮端，整体克制不抢文字。
 *
 * 只保留「数值推进」一个动作，不做循环扫描，避免视觉噪声。
 */
class LinearProgressTrackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private var cornerRadius = 3f * density
    private var accent = Color.parseColor("#245BFF")

    private var targetValue = 0f
    private var displayValue = 0f

    private var valueAnimator: ValueAnimator? = null

    // 接近 CSS cubic-bezier(.22,1,.36,1) 的平滑缓出
    private val easing = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private val trackPaint = Paint(ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(ANTI_ALIAS_FLAG)
    private val capPaint = Paint(ANTI_ALIAS_FLAG)

    private val rect = RectF()
    private val clipPath = Path()

    private val colorOnSurface by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setCornerRadius(radius: Float) {
        cornerRadius = radius
        invalidate()
    }

    fun setAccentColor(color: Int) {
        accent = color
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
            duration = 640L
            interpolator = easing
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
        val r = (cornerRadius).coerceAtMost(h / 2f)

        // 轨道（提高对比度，确保浅色卡片上清晰可见）
        trackPaint.color = withAlpha(colorOnSurface, 42)
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, trackPaint)

        val fillWidth = w * (displayValue / 100f).coerceIn(0f, 1f)
        if (fillWidth <= 0.5f) return

        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // 柔和外发光（仅在填充区域内，向下加 1dp）
        glowPaint.color = withAlpha(accent, 44)
        rect.set(0f, -1f * density, fillWidth, h + 1f * density)
        canvas.drawRoundRect(rect, r + density, r + density, glowPaint)

        // 填充：单一指标色，向右轻微渐隐，避免双色霓虹
        fillPaint.shader = LinearGradient(
            0f, 0f, fillWidth, 0f,
            withAlpha(accent, 255), withAlpha(accent, 210), Shader.TileMode.CLAMP,
        )
        rect.set(0f, 0f, fillWidth, h)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        fillPaint.shader = null

        // 末端柔和亮端
        capPaint.color = withAlpha(Color.WHITE, 170)
        val capLeft = (fillWidth - 1.4f * density).coerceAtLeast(0f)
        rect.set(capLeft, 0f, fillWidth, h)
        canvas.drawRoundRect(rect, r, r, capPaint)

        canvas.restore()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    override fun onDetachedFromWindow() {
        valueAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
