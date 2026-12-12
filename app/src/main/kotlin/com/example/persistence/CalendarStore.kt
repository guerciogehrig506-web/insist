package com.example.persistence

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** 某个日期上的一条日程，timeMinutes 为空表示全天。 */
data class ScheduleItem(
    val id: String,
    var title: String,
    var dateKey: String,
    var timeMinutes: Int?,
    var note: String,
)

/** 倒数日：记录标题与目标日期，剩余天数由界面实时计算。 */
data class CountdownItem(
    val id: String,
    var title: String,
    var dateKey: String,
    var note: String,
)

/**
 * 日历数据存储：日程与倒数日都保存在应用私有 SharedPreferences 中，
 * 与密码本、总结数据互不影响。
 */
class CalendarStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun loadSchedules(): MutableList<ScheduleItem> {
        val raw = preferences.getString(KEY_SCHEDULES, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        ScheduleItem(
                            id = item.getString("id"),
                            title = item.optString("title"),
                            dateKey = item.optString("dateKey"),
                            timeMinutes = item.optInt("timeMinutes", -1).takeIf { it in 0..1439 },
                            note = item.optString("note"),
                        ),
                    )
                }
            }.filter { it.dateKey.isNotBlank() }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveSchedules(schedules: List<ScheduleItem>) {
        val array = JSONArray()
        schedules.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("dateKey", item.dateKey)
                    put("timeMinutes", item.timeMinutes ?: -1)
                    put("note", item.note)
                },
            )
        }
        preferences.edit { putString(KEY_SCHEDULES, array.toString()) }
    }

    fun loadCountdowns(): MutableList<CountdownItem> {
        val raw = preferences.getString(KEY_COUNTDOWNS, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        CountdownItem(
                            id = item.getString("id"),
                            title = item.optString("title"),
                            dateKey = item.optString("dateKey"),
                            note = item.optString("note"),
                        ),
                    )
                }
            }.filter { it.dateKey.isNotBlank() }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveCountdowns(countdowns: List<CountdownItem>) {
        val array = JSONArray()
        countdowns.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("dateKey", item.dateKey)
                    put("note", item.note)
                },
            )
        }
        preferences.edit { putString(KEY_COUNTDOWNS, array.toString()) }
    }

    private companion object {
        const val PREFERENCES_NAME = "calendar_records"
        const val KEY_SCHEDULES = "schedules"
        const val KEY_COUNTDOWNS = "countdowns"
    }
}
