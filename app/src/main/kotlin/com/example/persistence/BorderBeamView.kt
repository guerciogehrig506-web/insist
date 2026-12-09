package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors

/**
 * 卡片流光边框：沿圆角矩形绘制一条旋转的渐变光带。
 */
class BorderBeamView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val beamMatrix = Matrix()
    private val bounds = RectF()

    private var cornerRadius = dp(24f)
    private var sweepGradient: SweepGradient? = null
    private var rotation = 0f

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 3600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            rotation = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        if (attrs != null) {
            val typed = context.obtainStyledAttributes(attrs, R.styleable.BorderBeamView)
            cornerRadius = typed.getDimension(R.styleable.BorderBeamView_beamCornerRadius, cornerRadius)
            paint.strokeWidth = typed.getDimension(
                R.styleable.BorderBeamView_beamStrokeWidth,
                dp(2f),
            )
            val duration = typed.getInt(R.styleable.BorderBeamView_beamDuration, 3600)
            typed.recycle()
            animator.duration = duration.toLong()
        } else {
            paint.strokeWidth = dp(2f)
        }
        if (isInEditMode) {
            paint.strokeWidth = dp(2f)
        }
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        buildGradient()
    }

    private fun buildGradient() {
        if (width == 0 || height == 0) return
        val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        val element = MaterialColors.getColor(this, android.R.attr.colorBackground)
        val colors = intArrayOf(
            ColorUtils.setAlphaComponent(primary, 0),
            ColorUtils.setAlphaComponent(primary, 60),
            ColorUtils.setAlphaComponent(primary, 220),
            primary,
            ColorUtils.setAlphaComponent(primary, 220),
            ColorUtils.setAlphaComponent(primary, 60),
            ColorUtils.setAlphaComponent(element, 0),
        )
        val positions = floatArrayOf(0f, 0.32f, 0.44f, 0.5f, 0.56f, 0.68f, 1f)
        sweepGradient = SweepGradient(width / 2f, height / 2f, colors, positions)
        paint.shader = sweepGradient
    }

    /**
     * 描边层不参与父布局 wrap_content 的测量：
     * 非精确测量时返回 0 高度，避免把包裹卡片撑到整屏；
     * 父布局尺寸确定后会以 EXACTLY 重新测量，此时再铺满。
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            0
        }
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        val gradient = sweepGradient ?: return
        beamMatrix.setRotate(rotation, width / 2f, height / 2f)
        gradient.setLocalMatrix(beamMatrix)

        val inset = paint.strokeWidth / 2f
        bounds.set(inset, inset, width - inset, height - inset)
        canvas.drawRoundRect(bounds, cornerRadius, cornerRadius, paint)
    }

    private fun startBeam() {
        if (!animator.isStarted) animator.start()
    }

    private fun stopBeam() {
        if (animator.isStarted) animator.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isInEditMode && visibility == VISIBLE) startBeam()
    }

    override fun onDetachedFromWindow() {
        stopBeam()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && isAttachedToWindow) startBeam() else stopBeam()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow && visibility == VISIBLE) startBeam() else stopBeam()
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
