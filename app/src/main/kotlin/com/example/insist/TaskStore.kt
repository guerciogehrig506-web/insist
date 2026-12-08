package com.example.insist

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

enum class RepeatMode {
    NONE,
    DAILY,
    WEEKLY,
}

data class TaskItem(
    val id: String,
    val title: String,
    val createdAt: Long,
    var isCompleted: Boolean = false,
    var completedAt: Long? = null,
    var reminderAt: Long? = null,
    val repeatMode: RepeatMode = RepeatMode.NONE,
    val isHabit: Boolean = false,
    var streak: Int = 0,
    var lastCheckIn: Long? = null,
    val generatedFromId: String? = null,
)

class TaskStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): MutableList<TaskItem> {
        val raw = preferences.getString(KEY_TASKS, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        TaskItem(
                            id = item.getString("id"),
                            title = item.getString("title"),
                            createdAt = item.getLong("createdAt"),
                            isCompleted = item.optBoolean("isCompleted", false),
                            completedAt = item.optLong("completedAt", 0L)
                                .takeIf { it > 0L },
                            reminderAt = item.optLong("reminderAt", 0L)
                                .takeIf { it > 0L },
                            repeatMode = runCatching {
                                RepeatMode.valueOf(
                                    item.optString("repeatMode", RepeatMode.NONE.name),
                                )
                            }.getOrDefault(RepeatMode.NONE),
                            isHabit = item.optBoolean("isHabit", false),
                            streak = item.optInt("streak", 0),
                            lastCheckIn = item.optLong("lastCheckIn", 0L)
                                .takeIf { it > 0L },
                            generatedFromId = item.optString("generatedFromId")
                                .takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(tasks: List<TaskItem>) {
        val array = JSONArray()
        tasks.forEach { task ->
            array.put(
                JSONObject().apply {
                    put("id", task.id)
                    put("title", task.title)
                    put("createdAt", task.createdAt)
                    put("isCompleted", task.isCompleted)
                    put("completedAt", task.completedAt ?: 0L)
                    put("reminderAt", task.reminderAt ?: 0L)
                    put("repeatMode", task.repeatMode.name)
                    put("isHabit", task.isHabit)
                    put("streak", task.streak)
                    put("lastCheckIn", task.lastCheckIn ?: 0L)
                    put("generatedFromId", task.generatedFromId.orEmpty())
                },
            )
        }
        preferences.edit {
            putString(KEY_TASKS, array.toString())
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "today_tasks"
        const val KEY_TASKS = "tasks"
    }
}
