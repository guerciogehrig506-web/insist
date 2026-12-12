package com.example.persistence

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors

/**
 * 流体进度条（16dp 圆角方框）：内部用 [GLSurfaceView] 渲染 nebula-capsules 的片元着色器，
 * 外层叠加与网页一致的文字层（左上编号 / 右上提示 / 左下标题与副标题 / 右下百分比）。
 */
class FluidProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    internal var preset: FluidPreset = FluidPreset.MODEL_TRAINING
        set(value) {
            field = value
            if (renderer != null) rebuildRenderer()
        }

    private val glView = GLSurfaceView(context).apply {
        setEGLContextClientVersion(3)
        setPreserveEGLContextOnPause(true)
    }
    private var renderer: FluidFlowRenderer? = null
    private var renderingResumed = false

    private val tagView = metaText()
    private val hintView = metaText()
    private val titleView = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }
    private val subtitleView = TextView(context).apply {
        setTextColor(Color.parseColor("#B0B0B6"))
        textSize = 10f
        includeFontPadding = false
    }
    private val percentView = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 23f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    init {
        addView(glView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addTopMetaRow()
        addBottomInfoRow()
    }

    private fun addTopMetaRow() {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(12), dp(22), 0)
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
            setPadding(dp(22), 0, dp(22), dp(12))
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
        textSize = 9f
        includeFontPadding = false
        letterSpacing = 0.08f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (renderer == null) {
            val r = FluidFlowRenderer(preset)
            r.setCardColor(resolveCardColor())
            r.setCornerRadius(dp(16).toFloat())
            renderer = r
            glView.setRenderer(r)
            glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        // 只有真正可见（Fragment RESUMED）时才恢复渲染，避免预加载时后台空转
        if (renderingResumed) glView.onResume() else glView.onPause()
    }

    override fun onDetachedFromWindow() {
        renderingResumed = false
        if (renderer != null) glView.onPause()
        super.onDetachedFromWindow()
    }

    private fun rebuildRenderer() {
        glView.onPause()
        val r = FluidFlowRenderer(preset)
        r.setCardColor(resolveCardColor())
        r.setCornerRadius(dp(16).toFloat())
        renderer = r
        glView.setRenderer(r)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        if (renderingResumed) glView.onResume() else glView.onPause()
    }

    private fun resolveCardColor(): Int =
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerLow)

    fun setProgress(value: Int) {
        renderer?.setProgress(value)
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
        if (renderer != null) glView.onPause()
    }

    fun resumeRendering() {
        renderingResumed = true
        if (renderer != null) glView.onResume()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
