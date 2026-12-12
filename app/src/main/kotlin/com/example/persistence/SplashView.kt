// From Uiverse.io by SelfMadeSystem - https://uiverse.io/SelfMadeSystem/pretty-treefrog-77
// MIT License, Copyright (c) SelfMadeSystem (SelfMadeSystem)
package com.example.persistence

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * 开屏动画层：深色底 + [YouComLoaderView] 加载动画 + 「Love」文案。
 * 覆盖在 MainActivity 内容之上，动画期间主界面在下方完成初始化，结束后由 Activity 淡出。
 */
class SplashView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val titleView = TextView(context).apply {
        setText(R.string.splash_title)
        setTextColor(Color.WHITE)
        textSize = 44f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.06f
        includeFontPadding = false
    }

    init {
        setBackgroundColor(ContextCompat.getColor(context, R.color.splash_background))
        isClickable = true
        isFocusable = true

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        column.addView(
            YouComLoaderView(context),
            LinearLayout.LayoutParams(dp(208), dp(64)),
        )
        column.addView(
            titleView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(26) },
        )
        addView(
            column,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        titleView.animate().cancel()
        titleView.alpha = 0f
        titleView.translationY = dp(14).toFloat()
        titleView.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(120L)
            .setDuration(620L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    override fun onDetachedFromWindow() {
        titleView.animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
