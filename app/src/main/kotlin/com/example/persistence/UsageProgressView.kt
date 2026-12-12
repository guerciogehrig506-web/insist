package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import kotlin.math.max

/** 设备用量进度条：加载扫光、渐变填充与连续数值过渡。 */
class UsageProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    var progress: Int = 0
        private set

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = RectF()
    private val fill = RectF()
    private val fillClip = Path()
    private var displayed = 0f
    private var indicatorColor = MaterialColors.getColor(
        this,
        androidx.appcompat.R.attr.colorPrimary,
    )
    private var trackColor = ColorUtils.setAlphaComponent(
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface),
        24,
    )
    private var progressAnimator: ValueAnimator? = null
    private var loadingAnimator: ValueAnimator? = null
    private var loadingPhase = 0f
    private var sheenFraction = 1f
    private var loading = true

    init {
        trackPaint.color = trackColor
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setIndicatorColor(color: Int) {
        indicatorColor = color
        progressPaint.shader = null
        sheenPaint.shader = null
        invalidate()
    }

    @JvmOverloads
    fun setProgress(
        value: Int,
        animate: Boolean = true,
        duration: Long = 720L,
        startDelay: Long = 0L,
    ) {
        val target = value.coerceIn(0, 100)
        progress = target
        contentDescription = "$target%"
        stopLoading()
        progressPaint.shader = null
        progressAnimator?.cancel()
        if (!animate || !isAttachedToWindow) {
            displayed = target.toFloat()
            sheenFraction = 1f
            invalidate()
            return
        }
        progressAnimator = ValueAnimator.ofFloat(displayed, target.toFloat()).apply {
            this.duration = duration
            this.startDelay = startDelay
            // 先快后慢的缓出曲线，让填充更顺滑，也不会越过目标值
            interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener {
                displayed = it.animatedValue as Float
                sheenFraction = it.animatedFraction
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (loading) startLoading()
    }

    override fun onDetachedFromWindow() {
        progressAnimator?.cancel()
        loadingAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (12 * resources.displayMetrics.density).toInt()
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(resolveSize(0, widthMeasureSpec), height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = height / 2f
        track.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(track, radius, radius, trackPaint)

        if (loading) {
            val bandWidth = max(width * 0.32f, height * 2f)
            val left = loadingPhase * (width + bandWidth) - bandWidth
            fill.set(
                left.coerceAtLeast(0f),
                0f,
                (left + bandWidth).coerceAtMost(width.toFloat()),
                height.toFloat(),
            )
            if (fill.width() > 0f) {
                progressPaint.shader = LinearGradient(
                    fill.left, 0f, fill.right, 0f,
                    ColorUtils.setAlphaComponent(indicatorColor, 20),
                    ColorUtils.setAlphaComponent(indicatorColor, 150),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(fill, radius, radius, progressPaint)
            }
            return
        }

        val fillWidth = width * displayed / 100f
        if (fillWidth <= 0f) return
        fill.set(0f, 0f, fillWidth, height.toFloat())
        if (progressPaint.shader == null) {
            progressPaint.shader = LinearGradient(
                0f, 0f, width.toFloat(), 0f,
                indicatorColor,
                ColorUtils.blendARGB(indicatorColor, Color.WHITE, 0.24f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(fill, radius, radius, progressPaint)

        // 填充时的窄光带：从右向左扫过已填充区域，比整段变亮更自然
        if (progressAnimator?.isRunning == true && fillWidth > height * 2f) {
            val sheenWidth = height * 2.2f
            val center = (fillWidth + sheenWidth * 2f) * sheenFraction.coerceIn(0f, 1f) -
                sheenWidth
            val left = center - sheenWidth / 2f
            val right = center + sheenWidth / 2f
            if (right > 0f && left < fillWidth) {
                sheenPaint.shader = LinearGradient(
                    left, 0f, right, 0f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        ColorUtils.setAlphaComponent(Color.WHITE, 70),
                        Color.TRANSPARENT,
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
                fillClip.reset()
                fillClip.addRoundRect(fill, radius, radius, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(fillClip)
                canvas.drawRect(left, 0f, right, height.toFloat(), sheenPaint)
                canvas.restore()
            }
        }
    }

    private fun startLoading() {
        if (loadingAnimator?.isRunning == true) return
        loadingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1250L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                loadingPhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopLoading() {
        loading = false
        loadingAnimator?.cancel()
        loadingAnimator = null
    }
}
