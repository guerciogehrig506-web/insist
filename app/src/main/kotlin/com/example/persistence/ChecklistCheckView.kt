package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Paint.ANTI_ALIAS_FLAG
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import com.google.android.material.color.MaterialColors

/**
 * From Uiverse.io by JkHuger - https://uiverse.io/JkHuger/warm-panther-74
 * MIT License, Copyright (c) JkHuger (JkHuger)
 *
 * 清单行的勾选控件：把 Uiverse 上的纯 HTML/CSS checkbox 适配为 Android 自定义 View，
 * 保留原版的外观、动画与行为——
 *   · 左侧 15dp 隐形方框，勾选时绘制紫色对勾；
 *   · 标题文字前有一条紫色短划线（label::before）；
 *   · 勾选后文字渐变为灰色、短划线化作横穿文字的删除线（slice），并在起点迸出紫色烟花（firework）。
 *
 * 状态由外部（RecordFragment）调用 setChecked 驱动，本类只负责渲染与动画，避免与行手势冲突。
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

    private var text: String = ""
    private var checked = false

    // 动画进度 0..1
    private var checkProgress = 0f
    private var sliceProgress = 0f
    private var fireworkProgress = 0f
    private var textFade = 0f

    private var checkAnimator: ValueAnimator? = null
    private var sliceAnimator: ValueAnimator? = null
    private var fireworkAnimator: ValueAnimator? = null
    private var textAnimator: ValueAnimator? = null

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
            fireworkProgress = if (value) 1f else 0f
            textFade = if (value) 1f else 0f
            invalidate()
            return
        }
        startAnimators(value)
    }

    private fun startAnimators(toChecked: Boolean) {
        cancelAnimators()
        if (toChecked) {
            checkAnimator = animate(checkProgress, 1f, 400L, 0L) { checkProgress = it }
            sliceAnimator = animate(sliceProgress, 1f, 400L, 0L) { sliceProgress = it }
            fireworkAnimator = animate(fireworkProgress, 1f, 500L, 100L) { fireworkProgress = it }
            textAnimator = animate(textFade, 1f, 300L, 100L) { textFade = it }
        } else {
            checkAnimator = animate(checkProgress, 0f, 200L, 0L) { checkProgress = it }
            sliceAnimator = animate(sliceProgress, 0f, 200L, 0L) { sliceProgress = it }
            fireworkAnimator = animate(fireworkProgress, 0f, 150L, 0L) { fireworkProgress = it }
            textAnimator = animate(textFade, 0f, 200L, 0L) { textFade = it }
        }
    }

    private fun animate(
        from: Float,
        to: Float,
        duration: Long,
        startDelay: Long,
        update: (Float) -> Unit,
    ): ValueAnimator = ValueAnimator.ofFloat(from, to).apply {
        this.duration = duration
        this.startDelay = startDelay
        interpolator = if (to > from) AccelerateDecelerateInterpolator() else DecelerateInterpolator()
        addUpdateListener {
            update(it.animatedValue as Float)
            invalidate()
        }
        start()
    }

    private fun cancelAnimators() {
        listOf(checkAnimator, sliceAnimator, fireworkAnimator, textAnimator).forEach { it?.cancel() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (textPaint.fontMetrics.let { it.descent - it.ascent } + 18f * density).toInt()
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
        val textWidth = textPaint.measureText(text).coerceAtMost((w - textStart - paddingRight).coerceAtLeast(0f))

        // 文字颜色：未勾选 → 主题文字色；勾选 → 渐变为次要（灰）色
        textPaint.color = blendColor(colorText, colorDisabled, textFade)
        val baseline = centerY - (textPaint.descent() + textPaint.ascent()) / 2f
        if (textWidth > 0f) {
            canvas.drawText(text, textStart, baseline, textPaint)
        }

        // 勾选对勾：两条线从底部顶点向外生长
        if (checkProgress > 0f) {
            val vertexX = boxLeft + boxSize * 0.5f
            val vertexY = centerY + boxSize * 0.22f
            linePaint.color = colorCheck
            // 短臂（左上方），进度 p 线性生长
            val shortFrac = checkProgress.coerceIn(0f, 1f)
            canvas.drawLine(
                vertexX,
                vertexY,
                vertexX - 4f * density * shortFrac,
                vertexY - 4f * density * shortFrac,
                linePaint,
            )
            // 长臂（右上方），稍晚开始
            val longFrac = ((checkProgress - 0.25f) / 0.75f).coerceIn(0f, 1f)
            canvas.drawLine(
                vertexX,
                vertexY,
                vertexX + 8f * density * longFrac,
                vertexY - 8f * density * longFrac,
                linePaint,
            )
        }

        // 删除线（slice）：从文字起点左侧扫到文字末尾，颜色由紫渐变为灰
        if (sliceProgress > 0f) {
            val sliceStart = textStart - 24f * density
            val sliceEnd = textStart + textWidth
            val right = sliceStart + (sliceEnd - sliceStart) * sliceProgress
            linePaint.color = blendColor(colorCheck, colorDisabled, sliceProgress)
            canvas.drawLine(sliceStart, centerY, right, centerY, linePaint)
        } else {
            // 未勾选：文字前的紫色短划线（label::before）
            val dashW = 8f * density
            val dashX = textStart - 27f * density + dashW / 2f
            linePaint.color = colorCheck
            canvas.drawLine(dashX - dashW / 2f, centerY, dashX + dashW / 2f, centerY, linePaint)
        }

        // 烟花（firework）：6 个点从短划线附近向外辐射并淡出
        if (fireworkProgress in 0f..1f && fireworkProgress > 0f) {
            val originX = textStart - 24f * density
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
