package com.example.insist

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors

object AppSettings {
    private const val PREFERENCES_NAME = "app_settings"
    private const val KEY_ORANGE_THEME = "orange_theme"

    fun isOrangeTheme(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ORANGE_THEME, false)

    fun setOrangeTheme(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_ORANGE_THEME, enabled)
        }
    }

    fun applyTheme(activity: Activity) {
        activity.setTheme(
            if (isOrangeTheme(activity)) R.style.AppTheme_Orange else R.style.AppTheme,
        )
    }

    fun applyHeaderGradient(view: View) {
        val startColor = MaterialColors.getColor(
            view,
            androidx.appcompat.R.attr.colorPrimary,
        )
        val endColor = ColorUtils.blendARGB(startColor, Color.BLACK, 0.22f)
        view.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(startColor, endColor),
        ).apply {
            cornerRadius = 26f * view.resources.displayMetrics.density
        }
    }
}
