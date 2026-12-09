package com.example.insist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/** 环形进度图：用于签到统计。 */
class DonutChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val strokeWidth = 24f * density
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

    fun setProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val inset = strokeWidth / 2f + 4f * density
        arcRect.set(
            inset,
            inset,
            width - inset,
            height - inset,
        )
        canvas.drawArc(arcRect, 0f, 360f, false, trackPaint)
        if (progress > 0f) {
            canvas.drawArc(arcRect, -90f, 360f * progress, false, progressPaint)
        }
    }
}
