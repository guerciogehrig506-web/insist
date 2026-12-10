package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import java.util.Locale
import kotlin.math.min

enum class ClockEffect(val key: String) {
    FLIP("flip"),
    WHEEL("wheel"),
    SLIDE_UP("slide_up"),
    TURN_OVER("turn_over"),
}

enum class ClockPalette(
    val key: String,
    val backgroundColor: Int,
    val panelColor: Int,
    val foregroundColor: Int,
    val secondaryColor: Int,
    val accentColor: Int,
) {
    MIDNIGHT(
        "midnight",
        0xFF070B14.toInt(),
        0xFF111827.toInt(),
        0xFFF3F6FF.toInt(),
        0xFF8D9BB8.toInt(),
        0xFF7C9BFF.toInt(),
    ),
    CREAM(
        "cream",
        0xFFF2E7D0.toInt(),
        0xFFE7D8BB.toInt(),
        0xFF342C24.toInt(),
        0xFF786953.toInt(),
        0xFF9B532D.toInt(),
    ),
    FOREST(
        "forest",
        0xFF0D201A.toInt(),
        0xFF17372C.toInt(),
        0xFFD7F4DF.toInt(),
        0xFF86AA92.toInt(),
        0xFF69D392.toInt(),
    ),
    BURGUNDY(
        "burgundy",
        0xFF250C16.toInt(),
        0xFF421525.toInt(),
        0xFFFFE4EC.toInt(),
        0xFFC38D9D.toInt(),
        0xFFF06292.toInt(),
    ),
    NEON(
        "neon",
        0xFF030307.toInt(),
        0xFF121020.toInt(),
        0xFF39FFDE.toInt(),
        0xFFA576FF.toInt(),
        0xFFFF3CAC.toInt(),
    ),
    AMBER(
        "amber",
        0xFF171006.toInt(),
        0xFF2B1E0B.toInt(),
        0xFFFFD37A.toInt(),
        0xFFB39154.toInt(),
        0xFFFF9D23.toInt(),
    ),
}

enum class ClockFont(val key: String) {
    DEFAULT("default"),
    MONOSPACE("monospace"),
    SERIF("serif"),
}

/** 自绘时钟，时间变化时按所选效果绘制真实的旧值到新值过渡。 */
class ClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private data class Digits(
        val hour: String,
        val minute: String,
        val second: String,
        val date: String,
    )

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val secondPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val backgroundBounds = RectF()
    private val camera = Camera()
    private val cameraMatrix = Matrix()

    private var effect = ClockEffect.FLIP
    private var palette = ClockPalette.MIDNIGHT
    private var font = ClockFont.DEFAULT
    private var fullscreenMode = false
    private var currentDigits = Digits("00", "00", "00", "")
    private var previousDigits: Digits? = null
    private var animationProgress = 1f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 460L
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            animationProgress = it.animatedValue as Float
            invalidate()
        }
    }

    fun setEffect(value: ClockEffect) {
        if (effect == value) return
        effect = value
        invalidate()
    }

    fun setPalette(value: ClockPalette) {
        if (palette == value) return
        palette = value
        invalidate()
    }

    fun setFont(value: ClockFont) {
        if (font == value) return
        font = value
        invalidate()
    }

    fun setFullscreenMode(value: Boolean) {
        if (fullscreenMode == value) return
        fullscreenMode = value
        invalidate()
    }

    fun setTime(hour: Int, minute: Int, second: Int, date: String) {
        val updated = Digits(twoDigits(hour), twoDigits(minute), twoDigits(second), date)
        if (updated == currentDigits) return
        val old = currentDigits
        currentDigits = updated
        contentDescription = "${updated.hour}点${updated.minute}分${updated.second}秒，${updated.date}"
        if (old.hour == updated.hour && old.minute == updated.minute && old.second == updated.second) {
            invalidate()
            return
        }
        previousDigits = old
        startTransition()
    }

    /** 切换效果时立即演示一次秒数过渡，无需等待下一分钟。 */
    fun replayTransition() {
        val currentSecond = currentDigits.second.toIntOrNull() ?: 0
        previousDigits = currentDigits.copy(second = twoDigits((currentSecond + 59) % 60))
        startTransition()
    }

    fun release() {
        animator.cancel()
    }

    private fun startTransition() {
        animator.cancel()
        animationProgress = 0f
        if (!isShown || isInEditMode) {
            animationProgress = 1f
            invalidate()
            return
        }
        animator.duration = if (effect == ClockEffect.TURN_OVER) 560L else 460L
        animator.interpolator = when (effect) {
            ClockEffect.WHEEL, ClockEffect.SLIDE_UP -> DecelerateInterpolator()
            else -> AccelerateDecelerateInterpolator()
        }
        animator.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cornerRadius = if (fullscreenMode) 0f else 28f * density
        backgroundPaint.color = palette.backgroundColor
        backgroundBounds.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(backgroundBounds, cornerRadius, cornerRadius, backgroundPaint)

        applyTypefaces()
        val horizontalPadding = (if (fullscreenMode) 28f else 18f) * density
        val verticalPadding = (if (fullscreenMode) 24f else 14f) * density
        val availableWidth = (width - paddingLeft - paddingRight - horizontalPadding * 2f)
            .coerceAtLeast(1f)
        val availableHeight = (height - paddingTop - paddingBottom - verticalPadding * 2f)
            .coerceAtLeast(1f)

        timePaint.textSize = 100f
        secondPaint.textSize = 38f
        val segmentAt100 = timePaint.measureText("88") + 14f
        val colonAt100 = timePaint.measureText(":") + 12f
        val secondsAt100 = secondPaint.measureText("00") + 10f
        val groupAt100 = segmentAt100 * 2f + colonAt100 + secondsAt100 + 8f
        val widthLimitedSize = availableWidth * 100f / groupAt100
        val heightLimitedSize = availableHeight * if (fullscreenMode) 0.55f else 0.50f
        val timeSize = min(widthLimitedSize, heightLimitedSize).coerceAtLeast(20f)

        timePaint.textSize = timeSize
        secondPaint.textSize = timeSize * 0.38f
        datePaint.textSize = (timeSize * 0.17f).coerceAtLeast(12f * scaledDensity)
        timePaint.color = palette.foregroundColor
        secondPaint.color = palette.accentColor
        datePaint.color = palette.secondaryColor

        val timeMetrics = timePaint.fontMetrics
        val secondMetrics = secondPaint.fontMetrics
        val dateMetrics = datePaint.fontMetrics
        val mainTextHeight = timeMetrics.descent - timeMetrics.ascent
        val dateHeight = dateMetrics.descent - dateMetrics.ascent
        val groupHeight = mainTextHeight + timeSize * 0.34f + dateHeight
        val contentLeft = paddingLeft + horizontalPadding
        val contentTop = paddingTop + verticalPadding
        val top = contentTop + (availableHeight - groupHeight) / 2f

        val segmentWidth = timePaint.measureText("88") + timeSize * 0.14f
        val colonWidth = timePaint.measureText(":") + timeSize * 0.12f
        val secondsWidth = secondPaint.measureText("00") + timeSize * 0.10f
        val secondsGap = timeSize * 0.08f
        val groupWidth = segmentWidth * 2f + colonWidth + secondsWidth + secondsGap
        val startX = contentLeft + (availableWidth - groupWidth) / 2f
        val mainBaseline = top + timeSize * 0.07f - timeMetrics.ascent

        val hourRect = RectF(
            startX,
            top,
            startX + segmentWidth,
            mainBaseline + timeMetrics.descent + timeSize * 0.07f,
        )
        val colonX = hourRect.right + colonWidth / 2f
        val minuteRect = RectF(
            hourRect.right + colonWidth,
            hourRect.top,
            hourRect.right + colonWidth + segmentWidth,
            hourRect.bottom,
        )
        val secondRect = RectF(
            minuteRect.right + secondsGap,
            mainBaseline + secondMetrics.ascent - timeSize * 0.05f,
            minuteRect.right + secondsGap + secondsWidth,
            mainBaseline + secondMetrics.descent + timeSize * 0.05f,
        )

        panelPaint.color = palette.panelColor
        dividerPaint.color = palette.secondaryColor
        dividerPaint.alpha = 65
        dividerPaint.strokeWidth = density
        val panelRadius = (timeSize * 0.09f).coerceAtMost(14f * density)
        canvas.drawRoundRect(hourRect, panelRadius, panelRadius, panelPaint)
        canvas.drawRoundRect(minuteRect, panelRadius, panelRadius, panelPaint)
        canvas.drawRoundRect(secondRect, panelRadius * 0.7f, panelRadius * 0.7f, panelPaint)

        val old = previousDigits
        drawSegment(
            canvas,
            hourRect,
            mainBaseline,
            currentDigits.hour,
            old?.hour,
            timePaint,
            panelRadius,
        )
        drawSegment(
            canvas,
            minuteRect,
            mainBaseline,
            currentDigits.minute,
            old?.minute,
            timePaint,
            panelRadius,
        )
        drawSegment(
            canvas,
            secondRect,
            mainBaseline,
            currentDigits.second,
            old?.second,
            secondPaint,
            panelRadius * 0.7f,
        )

        timePaint.color = palette.foregroundColor
        canvas.drawText(":", colonX, mainBaseline, timePaint)
        drawDivider(canvas, hourRect)
        drawDivider(canvas, minuteRect)
        drawDivider(canvas, secondRect)

        val dateBaseline = hourRect.bottom + timeSize * 0.20f - dateMetrics.ascent
        canvas.drawText(currentDigits.date, width / 2f, dateBaseline, datePaint)
    }

    private fun drawSegment(
        canvas: Canvas,
        rect: RectF,
        baseline: Float,
        value: String,
        oldValue: String?,
        paint: Paint,
        panelRadius: Float,
    ) {
        if (oldValue == null || oldValue == value || animationProgress >= 1f) {
            canvas.drawText(value, rect.centerX(), baseline, paint)
            return
        }

        val progress = animationProgress.coerceIn(0f, 1f)
        val centerX = rect.centerX()
        val centerY = rect.centerY()
        canvas.save()
        canvas.clipRect(rect)
        when (effect) {
            ClockEffect.FLIP -> {
                val showingOld = progress < 0.5f
                val scaleY = if (showingOld) 1f - progress * 2f else (progress - 0.5f) * 2f
                canvas.scale(1f, scaleY.coerceAtLeast(0.015f), centerX, centerY)
                canvas.drawText(if (showingOld) oldValue else value, centerX, baseline, paint)
            }

            ClockEffect.WHEEL -> {
                val travel = rect.height() * 1.12f
                canvas.drawText(oldValue, centerX, baseline - travel * progress, paint)
                canvas.drawText(value, centerX, baseline + travel * (1f - progress), paint)
            }

            ClockEffect.SLIDE_UP -> {
                canvas.drawText(oldValue, centerX, baseline, paint)
                val travel = rect.height() * 1.12f
                canvas.translate(0f, travel * (1f - progress))
                canvas.drawRoundRect(rect, panelRadius, panelRadius, panelPaint)
                canvas.drawText(value, centerX, baseline, paint)
            }

            ClockEffect.TURN_OVER -> {
                val showingOld = progress < 0.5f
                val halfProgress = if (showingOld) progress * 2f else (progress - 0.5f) * 2f
                val degrees = if (showingOld) -90f * halfProgress else 90f * (1f - halfProgress)
                camera.save()
                camera.rotateX(degrees)
                camera.getMatrix(cameraMatrix)
                camera.restore()
                cameraMatrix.preTranslate(-centerX, -centerY)
                cameraMatrix.postTranslate(centerX, centerY)
                canvas.concat(cameraMatrix)
                canvas.drawText(if (showingOld) oldValue else value, centerX, baseline, paint)
            }
        }
        canvas.restore()
    }

    private fun drawDivider(canvas: Canvas, rect: RectF) {
        val y = rect.centerY()
        canvas.drawLine(rect.left + density * 5f, y, rect.right - density * 5f, y, dividerPaint)
    }

    private fun applyTypefaces() {
        val base = when (font) {
            ClockFont.DEFAULT -> Typeface.DEFAULT
            ClockFont.MONOSPACE -> Typeface.MONOSPACE
            ClockFont.SERIF -> Typeface.SERIF
        }
        timePaint.typeface = Typeface.create(base, Typeface.BOLD)
        secondPaint.typeface = Typeface.create(base, Typeface.BOLD)
        datePaint.typeface = Typeface.create(base, Typeface.NORMAL)
    }

    private fun twoDigits(value: Int): String = String.format(Locale.ROOT, "%02d", value)

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}
