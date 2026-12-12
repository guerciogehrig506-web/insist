// From Uiverse.io by SelfMadeSystem - https://uiverse.io/SelfMadeSystem/pretty-treefrog-77
// MIT License, Copyright (c) SelfMadeSystem (SelfMadeSystem)
package com.example.persistence

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.widget.FrameLayout
import androidx.core.content.ContextCompat

/**
 * 开屏动画层：深色底 + LOVE 描边加载动画。
 * 覆盖在 MainActivity 内容之上，动画期间主界面在下方完成初始化，结束后由 Activity 淡出。
 */
class SplashView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    init {
        setBackgroundColor(ContextCompat.getColor(context, R.color.splash_background))
        isClickable = true
        isFocusable = true
        addView(
            YouComLoaderView(context),
            LayoutParams(dp(272), dp(64), Gravity.CENTER),
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
