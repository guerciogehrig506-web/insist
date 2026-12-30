package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.card.MaterialCardView

/**
 * 设备页单个指标卡（移植自 Compose 参考设计）：
 * 独立白色圆角卡片，左「英文标签 + 中文标题」，右「大号百分比 + 明细」，
 * 下方 10dp 全圆角双色渐变进度条，底部左侧提示（不足时红色标签）与右侧「实时」。
 */
class FluidProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : MaterialCardView(context, attrs) {

    internal var preset: FluidPreset = FluidPreset.MODEL_TRAINING
        set(value) {
            field = value
            applyPreset(value)
        }

    private val trackView = LinearProgressTrackView(context)

    private val enView = TextView(context).apply {
        setTextColor(Color.parseColor("#94A3B8"))
        textSize = 10f
        letterSpacing = 0.08f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }
    private val zhView = TextView(context).apply {
        setTextColor(Color.parseColor("#0F172A"))
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val percentView = TextView(context).apply {
        setTextColor(Color.parseColor("#2563EB"))
        textSize = 26f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }
    private val detailView = TextView(context).apply {
        setTextColor(Color.parseColor("#64748B"))
        textSize = 12f
        includeFontPadding = false
    }
    private val hintView = TextView(context).apply {
        setTextColor(Color.parseColor("#94A3B8"))
        textSize = 11f
        includeFontPadding = false
    }
    private val realtimeView = TextView(context).apply {
        setTextColor(Color.parseColor("#94A3B8"))
        textSize = 11f
        includeFontPadding = false
        text = "实时"
    }

    private var lastPercent = -1
    private var percentAnimator: ValueAnimator? = null

    init {
        setCardBackgroundColor(Color.WHITE)
        radius = dp(20).toFloat()
        setCardElevation(dp(1).toFloat())
        setStrokeColor(Color.parseColor("#E2E8F0"))
        setStrokeWidth(dp(1))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        // 顶部：左侧标签+标题，右侧百分比+明细
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val leftCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        leftCol.addView(enView)
        leftCol.addView(zhView, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
        })
        topRow.addView(leftCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val rightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        rightCol.addView(percentView)
        rightCol.addView(detailView, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
            gravity = Gravity.END
        })
        topRow.addView(rightCol)
        root.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // 进度条
        root.addView(
            trackView,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(12) },
        )

        // 底部：左侧提示 / 右侧“实时”
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bottomRow.addView(hintView, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bottomRow.addView(realtimeView)
        root.addView(bottomRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        applyPreset(preset)
    }

    private fun applyPreset(value: FluidPreset) {
        val (start, end, accent) = when (value) {
            FluidPreset.MODEL_TRAINING -> Triple("#38BDF8", "#3B82F6", "#2563EB")
            FluidPreset.AGENT_MIGRATION -> Triple("#6366F1", "#8B5CF6", "#4F46E5")
            FluidPreset.VISUAL_TRAINING -> Triple("#F97316", "#EF4444", "#DC2626")
        }
        trackView.setGradient(Color.parseColor(start), Color.parseColor(end))
        percentView.setTextColor(Color.parseColor(accent))
    }

    fun setProgress(value: Int) {
        trackView.setProgress(value)
    }

    /**
     * @param en 英文标签；@param zh 中文标题；@param detail 右侧明细；
     * @param bottomHint 底部左侧提示；@param percent 百分比文本；@param warning 是否以警示样式展示提示。
     */
    fun setMetric(
        en: CharSequence?,
        zh: CharSequence?,
        detail: CharSequence?,
        bottomHint: CharSequence?,
        percent: CharSequence?,
        warning: Boolean = false,
    ) {
        enView.text = en
        zhView.text = zh
        detailView.text = detail
        val target = percent?.toString()?.trim()?.removeSuffix("%")?.toIntOrNull()
        if (target != null) animatePercent(target) else percentView.text = percent
        hintView.text = bottomHint
        if (warning) {
            hintView.setTextColor(Color.parseColor("#DC2626"))
            hintView.typeface = Typeface.DEFAULT_BOLD
            hintView.setPadding(dp(6), dp(2), dp(6), dp(2))
            hintView.background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor("#FEF2F2"))
            }
        } else {
            hintView.setTextColor(Color.parseColor("#94A3B8"))
            hintView.typeface = Typeface.DEFAULT
            hintView.setPadding(0, 0, 0, 0)
            hintView.background = null
        }
    }

    /** 百分比数字滚动增长，与轨道推进同步，增强“实时变化”的感知。 */
    private fun animatePercent(target: Int) {
        val clamped = target.coerceIn(0, 100)
        if (clamped == lastPercent) {
            percentView.text = "$clamped%"
            return
        }
        percentAnimator?.cancel()
        val start = if (lastPercent < 0) 0 else lastPercent
        lastPercent = clamped
        val animator = ValueAnimator.ofInt(start, clamped).apply {
            duration = 620L
            interpolator = DecelerateInterpolator()
            addUpdateListener { percentView.text = "${it.animatedValue}%" }
        }
        percentAnimator = animator
        animator.start()
    }

    fun pauseRendering() {
        trackView.pauseAnimation()
    }

    fun resumeRendering() {
        trackView.resumeAnimation()
    }

    override fun onDetachedFromWindow() {
        percentAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
