package com.example.insist

import android.content.Context
import androidx.core.content.edit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 按天记录饮食次数与运动分钟数。 */
class HealthStore(context: Context) {

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES,
        Context.MODE_PRIVATE,
    )
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    private fun todayKey(prefix: String): String =
        prefix + "_" + dateFormat.format(Date())

    fun dietToday(): Int = preferences.getInt(todayKey(KEY_DIET), 0)

    fun addDietRecord() {
        preferences.edit { putInt(todayKey(KEY_DIET), dietToday() + 1) }
    }

    fun exerciseToday(): Int = preferences.getInt(todayKey(KEY_EXERCISE), 0)

    fun addExerciseRecord(minutes: Int) {
        preferences.edit { putInt(todayKey(KEY_EXERCISE), exerciseToday() + minutes) }
    }

    private companion object {
        const val PREFERENCES = "health_daily"
        const val KEY_DIET = "diet"
        const val KEY_EXERCISE = "exercise"
    }
}
