package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Paint.ANTI_ALIAS_FLAG
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import com.google.android.material.color.MaterialColors

/**
 * From Uiverse.io by JkHuger - https://uiverse.io/JkHuger/warm-panther-74
 * MIT License, Copyright (c) JkHuger (JkHuger)
 *
 * 清单行的勾选控件：把 Uiverse 上的纯 HTML/CSS checkbox 适配为 Android 自定义 View，
 * 保留原版的外观、动画与行为——
 *   · 左侧 15dp 隐形方框，勾选时绘制紫色对勾；
 *   · 标题文字前有一条紫色短划线（label::before）；
 *   · 勾选时短划线像“子弹”一样边右移边拉长，扫过文字形成删除线（slice）；
 *   · 文字被“击中”后向右轻弹再回弹（move），同时渐变为灰色；
 *   · 起点迸出一圈紫色烟花（firework）。
 *
 * 关键帧严格对齐原版 CSS：
 *   move   : 0.3s ease 0.1s → 50% 左内边距 8px / 100% 归位
 *   slice  : 0.4s ease      → 0% 左 -27px 宽 8px / 60% 左 4px 宽 100% / 100% 左 -2px
 *   firework: 0.5s ease 0.1s
 * 状态由外部（RecordFragment）调用 setChecked 驱动，本类只负责渲染与动画。
 */
class ChecklistCheckView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val textPaint = Paint(ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        textAlign = Paint.Align.LEFT
    }
    private val linePaint = Paint(ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2f * density
    }
    private val dotPaint = Paint(ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val colorCheck = Color.parseColor("#4f29f0")
    private val colorText by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
    }
    private val colorDisabled by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
    }

    // CSS 的 ease = cubic-bezier(0.25, 0.1, 0.25, 1)
    private val ease = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)

    private var text: String = ""
    private var checked = false

    // 动画进度 0..1
    private var checkProgress = 0f   // 对勾绘制
    private var sliceProgress = 0f   // 子弹/删除线
    private var moveProgress = 0f    // 文字弹出回弹
    private var colorProgress = 0f   // 文字 / 划线颜色褪为灰
    private var fireworkProgress = 0f

    private var checkAnimator: ValueAnimator? = null
    private var sliceAnimator: ValueAnimator? = null
    private var moveAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null
    private var fireworkAnimator: ValueAnimator? = null

    fun setText(value: String) {
        if (text == value) return
        text = value
        requestLayout()
        invalidate()
    }

    fun getText(): String = text

    fun isChecked(): Boolean = checked

    fun setChecked(value: Boolean, animate: Boolean) {
        if (checked == value && !animate) return
        checked = value
        if (!animate) {
            cancelAnimators()
            checkProgress = if (value) 1f else 0f
            sliceProgress = if (value) 1f else 0f
            // moveProgress 在 1 时文字偏移回到 0，等价于“已完成弹回”
            moveProgress = if (value) 1f else 0f
            colorProgress = if (value) 1f else 0f
            fireworkProgress = if (value) 1f else 0f
            invalidate()
            return
        }
        if (value) {
            playCheckAnimations()
        } else {
            // 原版取消勾选时动画直接失效、几何瞬间还原，仅颜色有 0.3s 过渡
            cancelAnimators()
            checkProgress = 0f
            sliceProgress = 0f
            moveProgress = 0f
            fireworkProgress = 0f
            colorAnimator = animate(colorProgress, 0f, 300L, 0L, ease) { colorProgress = it }
            invalidate()
        }
    }

    private fun playCheckAnimations() {
        cancelAnimators()
        colorProgress = 0f
        checkProgress = 0f
        sliceProgress = 0f
        moveProgress = 0f
        fireworkProgress = 0f
        // 为了“从当前状态”平滑衔接，起点取当前值；未勾选时通常为 0。
        checkAnimator = animate(0f, 1f, 400L, 0L, ease) { checkProgress = it }
        sliceAnimator = animate(0f, 1f, 400L, 0L, ease) { sliceProgress = it }
        moveAnimator = animate(0f, 1f, 300L, 100L, ease) { moveProgress = it }
        colorAnimator = animate(0f, 1f, 300L, 0L, ease) { colorProgress = it }
        fireworkAnimator = animate(0f, 1f, 500L, 100L, ease) { fireworkProgress = it }
    }

    private fun animate(
        from: Float,
        to: Float,
        duration: Long,
        startDelay: Long,
        interpolator: android.animation.TimeInterpolator,
        update: (Float) -> Unit,
    ): ValueAnimator = ValueAnimator.ofFloat(from, to).apply {
        this.duration = duration
        this.startDelay = startDelay
        this.interpolator = interpolator
        addUpdateListener {
            update(it.animatedValue as Float)
            invalidate()
        }
        start()
    }

    private fun cancelAnimators() {
        listOf(checkAnimator, sliceAnimator, moveAnimator, colorAnimator, fireworkAnimator)
            .forEach { it?.cancel() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight =
            (textPaint.fontMetrics.let { it.descent - it.ascent } + 18f * density).toInt()
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            (paddingLeft + 32f * density + textPaint.measureText(text) + paddingRight).toInt()
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val centerY = height / 2f

        val boxSize = 15f * density
        val gapAfterBox = 20f * density
        val boxLeft = paddingLeft + 2f * density
        val textStart = boxLeft + boxSize + gapAfterBox
        val textWidth = textPaint.measureText(text)
            .coerceAtMost((w - textStart - paddingRight).coerceAtLeast(0f))

        // ---------- 文字：被击中后向右轻弹再回弹（move） ----------
        // move: 0% 偏移 0 → 50% 偏移 +8dp → 100% 归位 0
        val textOffset = if (moveProgress > 0f) {
            piecewise(
                moveProgress,
                floatArrayOf(0f, 0f, 0.5f, 8f * density, 1f, 0f),
            )
        } else {
            0f
        }
        textPaint.color = blendColor(colorText, colorDisabled, colorProgress)
        val baseline = centerY - (textPaint.descent() + textPaint.ascent()) / 2f
        if (textWidth > 0f) {
            canvas.drawText(text, textStart + textOffset, baseline, textPaint)
        }

        // ---------- 勾选对勾（check-01 / check-02） ----------
        if (checkProgress > 0f) {
            val vertexX = boxLeft + boxSize * 0.5f
            val vertexY = centerY + boxSize * 0.22f
            linePaint.color = colorCheck
            val shortFrac = checkProgress.coerceIn(0f, 1f)
            canvas.drawLine(
                vertexX,
                vertexY,
                vertexX - 4f * density * shortFrac,
                vertexY - 4f * density * shortFrac,
                linePaint,
            )
            val longFrac = ((checkProgress - 0.25f) / 0.75f).coerceIn(0f, 1f)
            canvas.drawLine(
                vertexX,
                vertexY,
                vertexX + 8f * density * longFrac,
                vertexY - 8f * density * longFrac,
                linePaint,
            )
        }

        // ---------- 子弹 / 删除线（slice） ----------
        // slice: 0% 左 -27px 宽 8px → 60% 左 4px 宽 100% → 100% 左 -2px 宽 100%
        // 左缘与宽度同时变化，右缘因此从 -19px 一路“射”到文字末尾，呈现子弹穿过文字的效果。
        linePaint.color = blendColor(colorCheck, colorDisabled, colorProgress)
        if (sliceProgress > 0f) {
            val leftPx = textStart + piecewise(
                sliceProgress,
                floatArrayOf(
                    0f, -27f * density,
                    0.6f, 4f * density,
                    1f, -2f * density,
                ),
            )
            val widthPx = piecewise(
                sliceProgress,
                floatArrayOf(
                    0f, 8f * density,
                    0.6f, textWidth,
                    1f, textWidth,
                ),
            )
            canvas.drawLine(leftPx, centerY, leftPx + widthPx, centerY, linePaint)
        } else {
            // 未勾选：文字前的紫色短划线（label::before，左 -27px 宽 8px）
            val dashLeft = textStart - 27f * density
            canvas.drawLine(dashLeft, centerY, dashLeft + 8f * density, centerY, linePaint)
        }

        // ---------- 烟花（firework） ----------
        if (fireworkProgress > 0f && fireworkProgress < 1f) {
            val originX = textStart - 25f * density
            val originY = centerY - 2f * density
            val radius = 15f * density * fireworkProgress
            val alpha = ((1f - fireworkProgress) * 255).toInt().coerceIn(0, 255)
            dotPaint.color = colorCheck
            dotPaint.alpha = alpha
            val angles = floatArrayOf(-90f, -40f, 20f, 90f, 160f, 220f)
            for (angle in angles) {
                val rad = Math.toRadians(angle.toDouble())
                val dx = (kotlin.math.cos(rad) * radius).toFloat()
                val dy = (kotlin.math.sin(rad) * radius).toFloat()
                canvas.drawCircle(originX + dx, originY + dy, 2f * density, dotPaint)
            }
            dotPaint.alpha = 255
        }
    }

    /**
     * 按 CSS 关键帧做分段线性插值。
     * pts 形如 [t0, v0, t1, v1, t2, v2, ...]，t 升序且位于 0..1。
     */
    private fun piecewise(t: Float, pts: FloatArray): Float {
        val x = t.coerceIn(0f, 1f)
        if (x <= pts[0]) return pts[1]
        var i = 0
        while (i + 3 < pts.size) {
            val t0 = pts[i]
            val v0 = pts[i + 1]
            val t1 = pts[i + 2]
            val v1 = pts[i + 3]
            if (x <= t1) {
                val span = t1 - t0
                val f = if (span <= 0f) 1f else (x - t0) / span
                return v0 + (v1 - v0) * f
            }
            i += 2
        }
        return pts[pts.size - 1]
    }

    private fun blendColor(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * f).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * f).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f).toInt()
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f).toInt()
        return Color.argb(a, r, g, b)
    }

    override fun onDetachedFromWindow() {
        cancelAnimators()
        super.onDetachedFromWindow()
    }
}
