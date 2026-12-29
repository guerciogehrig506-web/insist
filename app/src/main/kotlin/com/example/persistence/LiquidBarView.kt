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
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 液态玻璃进度条轨道（可交互）。
 *
 * 视觉：圆角轨道 + 横向渐变填充 + 内侧高光 + 缓慢流动的丝带高光 + 发光滑块与投影，
 * 呈现比普通进度条更细腻的层次。数值变化时带缓动增长。
 *
 * 交互：在轨道上按住拖动即可“探索”任意百分比，顶部浮出数值气泡并伴随轻微触感反馈；
 * 松手后滑块以缓动回到真实数值。
 */
class LiquidBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** 拖动时回调：value 为当前百分比，scrubbing=true 表示正在拖动。 */
    var onScrubListener: ((value: Int, scrubbing: Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackHeight = 10f * density
    private val bubbleHeight = 18f * density
    private val bottomInset = 3f * density

    private var accentA = Color.parseColor("#245BFF")
    private var accentB = Color.parseColor("#00CFFF")

    // 真实目标值与当前绘制值（0..100）
    private var targetValue = 0f
    private var displayValue = 0f

    private var scrubbing = false
    private var thumbScale = 1f
    private var sheenPhase = 0f

    private var valueAnimator: ValueAnimator? = null
    private var thumbAnimator: ValueAnimator? = null
    private var sheenAnimator: ValueAnimator? = null
    private var animationEnabled = false

    private val trackPaint = Paint(ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(ANTI_ALIAS_FLAG)
    private val thumbRingPaint = Paint(ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val bubblePaint = Paint(ANTI_ALIAS_FLAG)
    private val bubbleTextPaint = Paint(ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 10f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val rect = RectF()
    private val clipPath = Path()
    private val sheenPath = Path()

    private val colorOnSurfaceVariant by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
    }
    private val colorSurface by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface)
    }
    private val colorOnSurface by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
    }

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setAccentColors(start: Int, end: Int) {
        accentA = start
        accentB = end
        invalidate()
    }

    fun setProgress(value: Int, animate: Boolean = true) {
        val v = value.coerceIn(0, 100).toFloat()
        targetValue = v
        contentDescription = "${v.roundToInt()}%"
        if (scrubbing) return
        if (!animate) {
            valueAnimator?.cancel()
            displayValue = v
            invalidate()
            return
        }
        if (abs(v - displayValue) < 0.1f) return
        valueAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(displayValue, v).apply {
            duration = 680L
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
        startSheen()
    }

    fun pauseAnimation() {
        animationEnabled = false
        sheenAnimator?.cancel()
        sheenAnimator = null
    }

    private fun startSheen() {
        if (sheenAnimator != null) return
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                sheenPhase = it.animatedValue as Float
                invalidate()
            }
        }
        sheenAnimator = animator
        animator.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingLeft
        val right = width - paddingRight
        val usable = (right - left).toFloat()
        if (usable <= 0f) return

        val bottom = height - bottomInset
        val top = bottom - trackHeight
        val radius = trackHeight / 2f
        val cy = (top + bottom) / 2f

        // 轨道底色
        trackPaint.color = withAlpha(colorOnSurfaceVariant, 32)
        rect.set(left.toFloat(), top, right.toFloat(), bottom)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        val progressX = left + usable * (displayValue / 100f).coerceIn(0f, 1f)
        if (progressX > left + 0.5f) {
            // 外发光
            glowPaint.color = withAlpha(accentB, 64)
            rect.set(left.toFloat(), top - 2f * density, progressX, bottom + 2f * density)
            canvas.drawRoundRect(rect, radius + 2f * density, radius + 2f * density, glowPaint)

            // 渐变填充（渐变以整条轨道为基准，避免随进度压缩而变色）
            fillPaint.shader = LinearGradient(
                left.toFloat(), 0f, right.toFloat(), 0f,
                accentA, accentB, Shader.TileMode.CLAMP,
            )
            rect.set(left.toFloat(), top, progressX, bottom)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            fillPaint.shader = null

            // 顶部内侧高光
            highlightPaint.color = Color.argb(72, 255, 255, 255)
            rect.set(
                left + 1f * density, top + 1f * density,
                (progressX - 1f * density).coerceAtLeast(left + 1f * density),
                top + trackHeight * 0.44f,
            )
            canvas.drawRoundRect(rect, radius * 0.6f, radius * 0.6f, highlightPaint)

            // 流动丝带高光
            if (animationEnabled) {
                clipPath.reset()
                clipPath.addRoundRect(
                    left.toFloat(), top, progressX, bottom, radius, radius, Path.Direction.CW,
                )
                canvas.save()
                canvas.clipPath(clipPath)
                val band = usable * 0.24f
                val bx = left - band + (usable + band) * sheenPhase
                sheenPath.reset()
                sheenPath.moveTo(bx, top)
                sheenPath.lineTo(bx + band * 0.5f, top)
                sheenPath.lineTo(bx + band * 0.2f, bottom)
                sheenPath.lineTo(bx - band * 0.3f, bottom)
                sheenPath.close()
                sheenPaint.color = Color.argb(64, 255, 255, 255)
                canvas.drawPath(sheenPath, sheenPaint)
                canvas.restore()
            }
        }

        // 滑块
        val thumbX = progressX.coerceIn(left + radius, right - radius)
        val tr = (7f * density) * thumbScale
        shadowPaint.color = Color.argb(56, 0, 0, 0)
        canvas.drawCircle(thumbX, cy + 1.2f * density, tr + 2.4f * density, shadowPaint)
        thumbPaint.color = accentB
        canvas.drawCircle(thumbX, cy, tr, thumbPaint)
        thumbRingPaint.color = Color.WHITE
        canvas.drawCircle(thumbX, cy, tr - 1f * density, thumbRingPaint)

        // 拖动数值气泡
        if (scrubbing) {
            val text = "${displayValue.roundToInt()}%"
            bubbleTextPaint.color = colorSurface
            val textWidth = bubbleTextPaint.measureText(text)
            val bubbleWidth = textWidth + 18f * density
            val cx = thumbX.coerceIn(left + bubbleWidth / 2f, right - bubbleWidth / 2f)
            val bBottom = top - 4f * density
            val bTop = bBottom - bubbleHeight
            bubblePaint.color = colorOnSurface
            rect.set(cx - bubbleWidth / 2f, bTop, cx + bubbleWidth / 2f, bBottom)
            canvas.drawRoundRect(rect, bubbleHeight / 2f, bubbleHeight / 2f, bubblePaint)
            val baseline = bTop + bubbleHeight / 2f -
                (bubbleTextPaint.descent() + bubbleTextPaint.ascent()) / 2f
            canvas.drawText(text, cx, baseline, bubbleTextPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val left = paddingLeft
        val right = width - paddingRight
        val usable = (right - left).toFloat()
        if (usable <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scrubbing = true
                valueAnimator?.cancel()
                animateThumb(1.28f, 120L)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                updateFromTouch(event.x, left, usable)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrubbing) updateFromTouch(event.x, left, usable)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!scrubbing) return true
                scrubbing = false
                animateThumb(1f, 220L)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                // 松手后缓动回到真实数值
                valueAnimator?.cancel()
                val animator = ValueAnimator.ofFloat(displayValue, targetValue).apply {
                    duration = 320L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        displayValue = it.animatedValue as Float
                        invalidate()
                    }
                }
                valueAnimator = animator
                animator.start()
                onScrubListener?.invoke(targetValue.roundToInt(), false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private var lastTick = -1
    private fun updateFromTouch(x: Float, left: Int, usable: Float) {
        val fraction = ((x - left) / usable).coerceIn(0f, 1f)
        val value = fraction * 100f
        displayValue = value
        val rounded = value.roundToInt()
        if (rounded != lastTick) {
            lastTick = rounded
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        onScrubListener?.invoke(rounded, true)
        invalidate()
    }

    private fun animateThumb(target: Float, duration: Long) {
        thumbAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(thumbScale, target).apply {
            this.duration = duration
            addUpdateListener {
                thumbScale = it.animatedValue as Float
                invalidate()
            }
        }
        thumbAnimator = animator
        animator.start()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animationEnabled) startSheen()
    }

    override fun onDetachedFromWindow() {
        valueAnimator?.cancel()
        thumbAnimator?.cancel()
        sheenAnimator?.cancel()
        sheenAnimator = null
        super.onDetachedFromWindow()
    }
}
