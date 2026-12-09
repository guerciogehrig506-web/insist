package com.example.persistence

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors

enum class AppTheme(val key: String, val styleRes: Int, val labelRes: Int) {
    TEAL("teal", R.style.AppTheme, R.string.theme_teal),
    ORANGE("orange", R.style.AppTheme_Orange, R.string.theme_orange),
    INDIGO("indigo", R.style.AppTheme_Indigo, R.string.theme_indigo),
    CREAM("cream", R.style.AppTheme_Cream, R.string.theme_cream),
    GRAY("gray", R.style.AppTheme_Gray, R.string.theme_gray),
}

object AppSettings {
    private const val PREFERENCES_NAME = "app_settings"
    private const val KEY_THEME = "app_theme"
    private const val KEY_ORANGE_LEGACY = "orange_theme"
    private const val KEY_DARK_MODE = "dark_mode"
    private const val KEY_STORAGE_THRESHOLD = "storage_threshold"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_AMOLED = "amoled_dark"
    private const val KEY_NOTIFY_TASKS = "notify_tasks"
    private const val KEY_NOTIFY_HABITS = "notify_habits"
    private const val KEY_NOTIFY_STORAGE = "notify_storage"

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun darkMode(context: Context): Int =
        preferences(context).getInt(KEY_DARK_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun setDarkMode(context: Context, mode: Int) {
        preferences(context).edit { putInt(KEY_DARK_MODE, mode) }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    fun applyDarkMode(context: Context) {
        AppCompatDelegate.setDefaultNightMode(darkMode(context))
    }

    /** 全局字体缩放：0.85 / 1.0 / 1.15 / 1.3，默认 1.0。 */
    fun fontScale(context: Context): Float =
        preferences(context).getFloat(KEY_FONT_SCALE, 1.0f)

    fun setFontScale(context: Context, value: Float) {
        preferences(context).edit { putFloat(KEY_FONT_SCALE, value) }
    }

    /** 将字体缩放应用到 Context，供 Activity 在 attachBaseContext 中包裹。 */
    fun wrapWithFontScale(base: Context): Context {
        val scale = fontScale(base)
        if (scale == 1.0f) return base
        val config = Configuration(base.resources.configuration)
        config.fontScale = scale
        return base.createConfigurationContext(config)
    }

    /** 纯黑 AMOLED 深色（仅在深色模式下生效）。 */
    fun amoled(context: Context): Boolean =
        preferences(context).getBoolean(KEY_AMOLED, false)

    fun setAmoled(context: Context, value: Boolean) {
        preferences(context).edit { putBoolean(KEY_AMOLED, value) }
    }

    /** 在 applyTheme + applyDarkMode 之后调用：深色 + 开启 AMOLED 时叠加纯黑主题。 */
    fun applyAmoled(activity: Activity) {
        if (!amoled(activity)) return
        val isNight = (activity.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (isNight) {
            activity.setTheme(R.style.ThemeOverlay_App_Amoled)
        }
    }

    fun storageThreshold(context: Context): Int =
        preferences(context).getInt(KEY_STORAGE_THRESHOLD, 90)

    fun setStorageThreshold(context: Context, value: Int) {
        preferences(context).edit { putInt(KEY_STORAGE_THRESHOLD, value) }
    }

    /** 通知分开关：待办提醒 / 习惯打卡提醒 / 存储告警提醒。默认全部开启。 */
    fun notifyTasks(context: Context): Boolean =
        preferences(context).getBoolean(KEY_NOTIFY_TASKS, true)

    fun setNotifyTasks(context: Context, value: Boolean) {
        preferences(context).edit { putBoolean(KEY_NOTIFY_TASKS, value) }
    }

    fun notifyHabits(context: Context): Boolean =
        preferences(context).getBoolean(KEY_NOTIFY_HABITS, true)

    fun setNotifyHabits(context: Context, value: Boolean) {
        preferences(context).edit { putBoolean(KEY_NOTIFY_HABITS, value) }
    }

    fun notifyStorage(context: Context): Boolean =
        preferences(context).getBoolean(KEY_NOTIFY_STORAGE, true)

    fun setNotifyStorage(context: Context, value: Boolean) {
        preferences(context).edit { putBoolean(KEY_NOTIFY_STORAGE, value) }
    }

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
