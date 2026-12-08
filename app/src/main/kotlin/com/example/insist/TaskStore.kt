package com.example.insist

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class TaskItem(
    val id: String,
    val title: String,
    val createdAt: Long,
    var isCompleted: Boolean = false,
    var completedAt: Long? = null,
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
