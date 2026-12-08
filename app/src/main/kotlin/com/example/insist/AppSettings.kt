package com.example.insist

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors

enum class AppTheme(val key: String, val styleRes: Int, val labelRes: Int) {
    TEAL("teal", R.style.AppTheme, R.string.theme_teal),
    ORANGE("orange", R.style.AppTheme_Orange, R.string.theme_orange),
    INDIGO("indigo", R.style.AppTheme_Indigo, R.string.theme_indigo),
}

object AppSettings {
    private const val PREFERENCES_NAME = "app_settings"
    private const val KEY_THEME = "app_theme"
    private const val KEY_ORANGE_LEGACY = "orange_theme"

    fun currentTheme(context: Context): AppTheme {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val saved = preferences.getString(KEY_THEME, null)
        if (saved != null) {
            return AppTheme.entries.firstOrNull { it.key == saved } ?: AppTheme.TEAL
        }
        return if (preferences.getBoolean(KEY_ORANGE_LEGACY, false)) {
            AppTheme.ORANGE
        } else {
            AppTheme.TEAL
        }
    }

    fun setTheme(context: Context, theme: AppTheme) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_THEME, theme.key)
            putBoolean(KEY_ORANGE_LEGACY, theme == AppTheme.ORANGE)
        }
    }

    fun applyTheme(activity: Activity) {
        activity.setTheme(currentTheme(activity).styleRes)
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
