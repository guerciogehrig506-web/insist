package com.example.persistence

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors

enum class AppTheme(
    val key: String,
    val styleRes: Int,
    val labelRes: Int,
    @param:ColorRes val swatchRes: Int,
    /** 深色主题：固定使用深色资源，不随浅色模式变亮。 */
    val darkOnly: Boolean = false,
) {
    MACARON("macaron", R.style.AppTheme_Macaron, R.string.theme_macaron, R.color.swatch_macaron_a),
    OCEAN("ocean", R.style.AppTheme_Ocean, R.string.theme_ocean, R.color.swatch_ocean_a),
}

object AppSettings {
    const val STORAGE_THRESHOLD = 90
    private const val HEADER_MAX_LUMINANCE = 0.18

    private const val PREFERENCES_NAME = "app_settings"
    private const val KEY_THEME = "app_theme"
    private const val KEY_DARK_MODE = "dark_mode"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_NOTIFY_TASKS = "notify_tasks"
    private const val KEY_NOTIFY_HABITS = "notify_habits"
    private const val KEY_NOTIFY_STORAGE = "notify_storage"

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    /** 用户选择的明暗偏好（不含深色主题的强制覆盖）。 */
    fun darkModePreference(context: Context): Int =
        preferences(context).getInt(KEY_DARK_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    /** 深色主题强制深色外观，其余主题尊重用户选择。 */
    fun darkMode(context: Context): Int =
        if (currentTheme(context).darkOnly) {
            AppCompatDelegate.MODE_NIGHT_YES
        } else {
            darkModePreference(context)
        }

    fun setDarkMode(context: Context, mode: Int) {
        preferences(context).edit { putInt(KEY_DARK_MODE, mode) }
        AppCompatDelegate.setDefaultNightMode(darkMode(context))
    }

    fun applyDarkMode(context: Context) {
        val mode = darkMode(context)
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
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
        return themeForKey(preferences.getString(KEY_THEME, null)) ?: AppTheme.OCEAN
    }

    /** 兼容旧主题键，已移除的主题统一回落到默认主题，未知键返回 null。 */
    fun themeForKey(key: String?): AppTheme? =
        AppTheme.entries.firstOrNull { it.key == key } ?: when (key) {
            "indigo" -> AppTheme.OCEAN
            "cream" -> AppTheme.MACARON
            "mint", "sunset", "neonblue", "teal", "orange", "gray", "neonpink" -> AppTheme.OCEAN
            else -> null
        }

    fun setTheme(context: Context, theme: AppTheme) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_THEME, theme.key)
        }
    }

    fun applyTheme(activity: Activity) {
        activity.setTheme(currentTheme(activity).styleRes)
    }

    /** 当前主题背景是否偏亮，用于决定状态栏 / 导航栏图标使用深色还是浅色。 */
    fun hasLightSurface(context: Context): Boolean {
        val value = TypedValue()
        if (!context.theme.resolveAttribute(android.R.attr.colorBackground, value, true)) {
            return true
        }
        val color = if (value.resourceId != 0) {
            ContextCompat.getColor(context, value.resourceId)
        } else {
            value.data
        }
        return ColorUtils.calculateLuminance(color) > 0.5
    }

    fun applyHeaderGradient(view: View) {
        var startColor = MaterialColors.getColor(
            view,
            androidx.appcompat.R.attr.colorPrimary,
        )
        // 深色主题的强调色偏亮：压暗到能承载白色标题的亮度，避免白字糊在浅色头部上
        val luminance = ColorUtils.calculateLuminance(startColor)
        if (luminance > HEADER_MAX_LUMINANCE) {
            val amount = ((luminance - HEADER_MAX_LUMINANCE) / luminance).coerceIn(0.0, 0.82)
            startColor = ColorUtils.blendARGB(startColor, Color.BLACK, amount.toFloat())
        }
        val endColor = ColorUtils.blendARGB(startColor, Color.BLACK, 0.22f)
        view.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(startColor, endColor),
        ).apply {
            cornerRadius = 26f * view.resources.displayMetrics.density
        }
    }
}
