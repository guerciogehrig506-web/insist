package com.example.persistence

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Choreographer
import android.view.View

class MarqueeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val gapPx = 96f * density
    private val emptyText = context.getString(R.string.marquee_empty_prompt)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.LEFT
        typeface = Typeface.DEFAULT_BOLD
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            DEFAULT_TEXT_SIZE_SP,
            resources.displayMetrics,
        )
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = EMPTY_TEXT_COLOR
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            EMPTY_TEXT_SIZE_SP,
            resources.displayMetrics,
        )
    }

    private var displayText = ""
    private var textWidth = 0f
    private var cycleWidth = 0f
    private var offsetPx = 0f
    private var speedPercent = DEFAULT_SPEED_PERCENT
    private var playingRequested = false
    private var attachedToWindow = false
    private var frameCallbackPosted = false
    private var lastFrameNanos = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!frameCallbackPosted) return
            if (!canAnimate()) {
                updateAnimationState()
                return
            }

            if (lastFrameNanos != 0L) {
                val elapsedSeconds = (
                    (frameTimeNanos - lastFrameNanos) / NANOS_PER_SECOND
                    ).coerceAtMost(MAX_FRAME_SECONDS)
                offsetPx = (
                    offsetPx + elapsedSeconds * speedPercent * SPEED_DP_PER_PERCENT * density
                    ) % cycleWidth
            }
            lastFrameNanos = frameTimeNanos
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun setText(value: CharSequence?) {
        val normalized = value?.toString()
            ?.replace(LINE_BREAKS, " ")
            ?.trim()
            .orEmpty()
        if (displayText == normalized) return
        displayText = normalized
        offsetPx = 0f
        updateTextMetrics()
        updateAnimationState()
        invalidate()
    }

    fun setTextSizeSp(sizeSp: Float) {
        val newSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            sizeSp.coerceIn(MIN_TEXT_SIZE_SP, MAX_TEXT_SIZE_SP),
            resources.displayMetrics,
        )
        if (textPaint.textSize == newSize) return
        val cycleProgress = if (cycleWidth > 0f) offsetPx / cycleWidth else 0f
        textPaint.textSize = newSize
        updateTextMetrics()
        offsetPx = cycleProgress * cycleWidth
        invalidate()
    }

    fun setSpeedPercent(percent: Int) {
        speedPercent = percent.coerceIn(MIN_SPEED_PERCENT, MAX_SPEED_PERCENT)
    }

    fun setTextColor(color: Int) {
        if (textPaint.color == color) return
        textPaint.color = color
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        if (playingRequested == playing) return
        playingRequested = playing
        updateAnimationState()
    }

    private fun updateTextMetrics() {
        textWidth = if (displayText.isEmpty()) 0f else textPaint.measureText(displayText)
        cycleWidth = if (textWidth > 0f) textWidth + gapPx else 0f
        if (cycleWidth > 0f) offsetPx %= cycleWidth
    }

    private fun canAnimate(): Boolean =
        playingRequested && attachedToWindow && isShown && windowVisibility == VISIBLE &&
            displayText.isNotEmpty() && cycleWidth > 0f && width > 0 && height > 0

    private fun updateAnimationState() {
        val shouldAnimate = canAnimate()
        if (shouldAnimate == frameCallbackPosted) return
        if (shouldAnimate) {
            lastFrameNanos = 0L
            frameCallbackPosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            frameCallbackPosted = false
            lastFrameNanos = 0L
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (displayText.isEmpty()) {
            canvas.drawText(
                emptyText,
                width / 2f,
                baselineFor(emptyPaint),
                emptyPaint,
            )
            return
        }
        if (cycleWidth <= 0f) return

        val baseline = baselineFor(textPaint)
        var x = -offsetPx
        while (x < width) {
            canvas.drawText(displayText, x, baseline, textPaint)
            x += cycleWidth
        }
    }

    private fun baselineFor(paint: Paint): Float {
        val metrics = paint.fontMetrics
        return height / 2f - (metrics.ascent + metrics.descent) / 2f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateAnimationState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attachedToWindow = true
        updateAnimationState()
    }

    override fun onDetachedFromWindow() {
        attachedToWindow = false
        updateAnimationState()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimationState()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimationState()
    }

    private companion object {
        const val DEFAULT_TEXT_SIZE_SP = 64f
        const val MIN_TEXT_SIZE_SP = 32f
        const val MAX_TEXT_SIZE_SP = 160f
        const val EMPTY_TEXT_SIZE_SP = 20f
        const val DEFAULT_SPEED_PERCENT = 50
        const val MIN_SPEED_PERCENT = 10
        const val MAX_SPEED_PERCENT = 100
        const val SPEED_DP_PER_PERCENT = 4f
        const val NANOS_PER_SECOND = 1_000_000_000f
        const val MAX_FRAME_SECONDS = 0.05f
        val EMPTY_TEXT_COLOR = 0x99FFFFFF.toInt()
        val LINE_BREAKS = Regex("[\\r\\n]+")
    }
}
