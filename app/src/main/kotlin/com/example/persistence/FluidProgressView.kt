package com.example.persistence

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors

/**
 * 设备页指标进度卡（Underlay 风格）：
 * 浅色卡片上，四条文字信息（编号 / 提示 / 标题+用量 / 百分比）居于上方，
 * 底部一条极细的线性进度轨道作为“底座”。进度以指标色平滑推进，克制、干净、有高级感。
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

    private val trackView = LinearProgressTrackView(context)

    private val tagView = metaText().apply { letterSpacing = 0.12f }
    private val hintView = metaText()
    private val titleView = TextView(context).apply {
        setTextColor(onSurfaceColor())
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val subtitleView = TextView(context).apply {
        setTextColor(onSurfaceVariantColor())
        textSize = 9f
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val percentView = TextView(context).apply {
        setTextColor(primaryColor())
        textSize = 22f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    init {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(14))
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
        val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        left.addView(titleView)
        left.addView(subtitleView)
        bodyRow.addView(left, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bodyRow.addView(percentView)
        root.addView(
            bodyRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            },
        )

        // 弹性空白，把轨道压到卡片底部
        root.addView(View(context), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        trackView.setCornerRadius(dp(3).toFloat())
        root.addView(
            trackView,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(6)).apply {
                topMargin = dp(8)
            },
        )

        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPreset(preset)
    }

    private fun applyPreset(value: FluidPreset) {
        trackView.setAccentColor(Color.parseColor(value.accentA))
    }

    private fun metaText() = TextView(context).apply {
        setTextColor(onSurfaceVariantColor())
        textSize = 8f
        includeFontPadding = false
    }

    fun setProgress(value: Int) {
        trackView.setProgress(value)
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
    }

    fun resumeRendering() {
        renderingResumed = true
    }

    private fun onSurfaceColor(): Int =
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)

    private fun onSurfaceVariantColor(): Int =
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)

    private fun primaryColor(): Int =
        MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
