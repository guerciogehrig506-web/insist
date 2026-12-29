package com.example.persistence

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 设备页进度条：深色圆角胶囊底座，进度以「直线推进」方式由左向右填充，
 * 填充内有一道光带循环扫描，末端带高亮推进线。
 * 文字层与网页一致：左上编号 / 右上提示 / 左下标题与副标题 / 右下百分比。
 */
class FluidProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    internal var preset: FluidPreset = FluidPreset.MODEL_TRAINING
        set(value) {
            field = value
            applyPreset(value)
        }

    private val backgroundView = LinearProgressBackgroundView(context)
    private var renderingResumed = false

    private val tagView = metaText()
    private val hintView = metaText()
    private val titleView = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }
    private val subtitleView = TextView(context).apply {
        setTextColor(Color.parseColor("#B0B0B6"))
        textSize = 9f
        includeFontPadding = false
    }
    private val percentView = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 20f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    init {
        backgroundView.setCornerRadius(dp(16).toFloat())
        addView(
            backgroundView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addTopMetaRow()
        addBottomInfoRow()
        applyPreset(preset)
    }

    private fun applyPreset(value: FluidPreset) {
        backgroundView.setColors(
            Color.parseColor(value.dark),
            Color.parseColor(value.accentA),
            Color.parseColor(value.accentB),
        )
    }

    private fun addTopMetaRow() {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        row.addView(tagView)
        val spacer = TextView(context)
        row.addView(spacer, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(hintView)
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP
        }
        addView(row, lp)
    }

    private fun addBottomInfoRow() {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), 0, dp(20), dp(8))
        }
        val left = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        left.addView(titleView)
        left.addView(subtitleView)
        row.addView(left, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(percentView)
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
        }
        addView(row, lp)
    }

    private fun metaText() = TextView(context).apply {
        setTextColor(Color.parseColor("#9A9AA0"))
        textSize = 8f
        includeFontPadding = false
        letterSpacing = 0.08f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 只有真正可见（Fragment RESUMED）时才播放扫描，避免预加载时后台空转
        if (renderingResumed) backgroundView.resumeAnimation() else backgroundView.pauseAnimation()
    }

    override fun onDetachedFromWindow() {
        renderingResumed = false
        backgroundView.pauseAnimation()
        super.onDetachedFromWindow()
    }

    fun setProgress(value: Int) {
        backgroundView.setProgress(value)
    }

    fun setMetric(
        tag: CharSequence?,
        hint: CharSequence?,
        title: CharSequence?,
        subtitle: CharSequence?,
        percent: CharSequence?,
    ) {
        tagView.text = tag
        hintView.text = hint
        titleView.text = title
        subtitleView.text = subtitle
        percentView.text = percent
    }

    fun pauseRendering() {
        renderingResumed = false
        backgroundView.pauseAnimation()
    }

    fun resumeRendering() {
        renderingResumed = true
        backgroundView.resumeAnimation()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
