package com.example.persistence

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/** 环形进度图：用于签到统计。始终绘制为正圆。 */
class DonutChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val strokeWidth = 26f * density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@DonutChartView.strokeWidth
        strokeCap = Paint.Cap.ROUND
        color = MaterialColors.getColor(
            this@DonutChartView,
            com.google.android.material.R.attr.colorSurfaceContainerHighest,
        )
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@DonutChartView.strokeWidth
        strokeCap = Paint.Cap.ROUND
        color = MaterialColors.getColor(
            this@DonutChartView,
            androidx.appcompat.R.attr.colorPrimary,
        )
    }
    private val arcRect = RectF()
    private var progress = 0f
    private var customTrackColor: Int? = null
    private var customProgressColor: Int? = null

    fun setProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        invalidate()
    }

    /** 覆盖默认主题色绘制，便于在渐变背景等场景使用。 */
    fun setColors(trackColor: Int, progressColor: Int) {
        customTrackColor = trackColor
        customProgressColor = progressColor
        trackPaint.color = trackColor
        progressPaint.color = progressColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // 取较短边，绘制正圆并居中，避免出现椭圆或被裁切
        val size = width.coerceAtMost(height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val radius = (size - strokeWidth - 6f * density) / 2f
        arcRect.set(
            cx - radius,
            cy - radius,
            cx + radius,
            cy + radius,
        )
        canvas.drawArc(arcRect, 0f, 360f, false, trackPaint)
        if (progress > 0f) {
            canvas.drawArc(arcRect, -90f, 360f * progress, false, progressPaint)
        }
    }
}
