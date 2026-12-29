package com.example.persistence

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors

/**
 * 设备页指标进度卡：上排「编号 · 提示」，中排「标题 + 用量 + 大号百分比」，下排为可交互的液态进度条。
 *
 * 视觉从原来的 GL 流体胶囊改为更克制、层次更细腻的「液态玻璃」风格：
 * 圆角轨道 + 横向渐变填充 + 内侧高光 + 流动丝带 + 发光滑块，
 * 并支持在轨道上拖动“探索”任意百分比（松手缓动回到真实数值）。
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

    private var renderingResumed = false

    private val tagView = metaText().apply { letterSpacing = 0.12f }
    private val hintView = metaText()
    private val titleView = TextView(context).apply {
        setTextColor(textColor())
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val subtitleView = TextView(context).apply {
        setTextColor(mutedColor())
        textSize = 11f
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val percentView = TextView(context).apply {
        setTextColor(Color.parseColor(preset.accentA))
        textSize = 21f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        gravity = Gravity.END
    }
    private val barView = LiquidBarView(context)

    init {
        val hPad = dp(14)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dp(10), hPad, dp(6))
        }

        val metaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaRow.addView(tagView)
        metaRow.addView(
            TextView(context),
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
        )
        metaRow.addView(hintView)
        root.addView(metaRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val bodyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bodyRow.addView(titleView)
        bodyRow.addView(
            subtitleView,
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )
        bodyRow.addView(percentView)
        root.addView(
            bodyRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )

        barView.onScrubListener = { value, _ -> percentView.text = "$value%" }
        root.addView(
            barView,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
                topMargin = dp(4)
            },
        )

        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPreset(preset)
    }

    private fun applyPreset(value: FluidPreset) {
        val start = Color.parseColor(value.accentA)
        val end = Color.parseColor(value.accentB)
        barView.setAccentColors(start, end)
        percentView.setTextColor(start)
    }

    fun setProgress(value: Int, animate: Boolean = true) {
        barView.setProgress(value, animate)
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
        barView.pauseAnimation()
    }

    fun resumeRendering() {
        renderingResumed = true
        barView.resumeAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (renderingResumed) barView.resumeAnimation() else barView.pauseAnimation()
    }

    private fun metaText() = TextView(context).apply {
        setTextColor(mutedColor())
        textSize = 9f
        includeFontPadding = false
    }

    private fun textColor(): Int =
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)

    private fun mutedColor(): Int =
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
