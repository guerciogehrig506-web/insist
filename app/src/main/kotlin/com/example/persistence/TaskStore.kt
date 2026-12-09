package com.example.persistence

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

enum class RepeatMode {
    NONE,
    DAILY,
    WEEKLY,
}

enum class TaskPriority {
    HIGH,
    MEDIUM,
    LOW,
}

enum class TaskCategory {
    STUDY,
    WORK,
    LIFE,
}

data class SubTask(
    val id: String,
    val title: String,
    var done: Boolean = false,
)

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
    var bestStreak: Int = 0,
    var lastCheckIn: Long? = null,
    val habitGoal: Int = 0,
    val habitUnit: String = "",
    var checkIns: MutableMap<String, Int> = mutableMapOf(),
    val generatedFromId: String? = null,
    val priority: TaskPriority = TaskPriority.MEDIUM,
    val category: TaskCategory? = null,
    val dueAt: Long? = null,
    var subtasks: List<SubTask> = emptyList(),
)

data class TemplateTask(
    val title: String,
    val category: TaskCategory,
)

data class TaskTemplate(
    var name: String,
    var tasks: List<TemplateTask>,
)

/** 任务模板存储：支持编辑名称与任务清单，默认内置学习 / 工作两套模板。 */
class TemplateStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): MutableList<TaskTemplate> {
        val raw = preferences.getString(KEY_TEMPLATES, null)
        if (raw.isNullOrBlank()) {
            return defaults().toMutableList()
        }
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    val taskArray = item.optJSONArray("tasks") ?: JSONArray()
                    val tasks = buildList {
                        for (taskIndex in 0 until taskArray.length()) {
                            val task = taskArray.getJSONObject(taskIndex)
                            add(
                                TemplateTask(
                                    title = task.optString("title"),
                                    category = runCatching {
                                        TaskCategory.valueOf(
                                            task.optString(
                                                "category",
                                                TaskCategory.LIFE.name,
                                            ),
                                        )
                                    }.getOrDefault(TaskCategory.LIFE),
                                ),
                            )
                        }
                    }.filter { it.title.isNotBlank() }
                    add(TaskTemplate(item.optString("name"), tasks))
                }
            }.filter { it.name.isNotBlank() }.toMutableList()
        } catch (_: Exception) {
            defaults().toMutableList()
        }
    }

    fun save(templates: List<TaskTemplate>) {
        val array = JSONArray()
        templates.forEach { template ->
            array.put(
                JSONObject().apply {
                    put("name", template.name)
                    put(
                        "tasks",
                        JSONArray().apply {
                            template.tasks.forEach { task ->
                                put(
                                    JSONObject().apply {
                                        put("title", task.title)
                                        put("category", task.category.name)
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }
        preferences.edit { putString(KEY_TEMPLATES, array.toString()) }
    }

    private fun defaults(): List<TaskTemplate> = listOf(
        TaskTemplate(
            "学习模板",
            listOf(
                TemplateTask("复习今天的学习内容", TaskCategory.STUDY),
                TemplateTask("整理课堂笔记", TaskCategory.STUDY),
                TemplateTask("完成 30 分钟专注阅读", TaskCategory.STUDY),
            ),
        ),
        TaskTemplate(
            "工作模板",
            listOf(
                TemplateTask("梳理今日待办清单", TaskCategory.WORK),
                TemplateTask("处理邮件与消息", TaskCategory.WORK),
                TemplateTask("复盘今天的工作进展", TaskCategory.WORK),
            ),
        ),
    )

    private companion object {
        const val PREFERENCES_NAME = "task_templates"
        const val KEY_TEMPLATES = "templates"
    }
}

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
                            bestStreak = item.optInt("bestStreak", 0),
                            lastCheckIn = item.optLong("lastCheckIn", 0L)
                                .takeIf { it > 0L },
                            habitGoal = item.optInt("habitGoal", 0),
                            habitUnit = item.optString("habitUnit"),
                            checkIns = runCatching {
                                val obj = JSONObject(item.optString("checkIns", "{}"))
                                val map = mutableMapOf<String, Int>()
                                obj.keys().forEach { key ->
                                    map[key] = obj.optInt(key, 0)
                                }
                                map
                            }.getOrDefault(mutableMapOf()),
                            generatedFromId = item.optString("generatedFromId")
                                .takeIf { it.isNotBlank() },
                            priority = runCatching {
                                TaskPriority.valueOf(
                                    item.optString("priority", TaskPriority.MEDIUM.name),
                                )
                            }.getOrDefault(TaskPriority.MEDIUM),
                            category = item.optString("category")
                                .takeIf { it.isNotBlank() }
                                ?.let { value ->
                                    runCatching { TaskCategory.valueOf(value) }.getOrNull()
                                },
                            dueAt = item.optLong("dueAt", 0L).takeIf { it > 0L },
                            subtasks = runCatching {
                                val array = JSONArray(item.optString("subtasks", "[]"))
                                buildList {
                                    for (subIndex in 0 until array.length()) {
                                        val sub = array.getJSONObject(subIndex)
                                        add(
                                            SubTask(
                                                id = sub.optString("id"),
                                                title = sub.optString("title"),
                                                done = sub.optBoolean("done", false),
                                            ),
                                        )
                                    }
                                }
                            }.getOrDefault(emptyList()),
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
                    put("bestStreak", task.bestStreak)
                    put("lastCheckIn", task.lastCheckIn ?: 0L)
                    put("habitGoal", task.habitGoal)
                    put("habitUnit", task.habitUnit)
                    put(
                        "checkIns",
                        JSONObject().apply {
                            task.checkIns.forEach { (key, value) -> put(key, value) }
                        }.toString(),
                    )
                    put("generatedFromId", task.generatedFromId.orEmpty())
                    put("priority", task.priority.name)
                    put("category", task.category?.name.orEmpty())
                    put("dueAt", task.dueAt ?: 0L)
                    put(
                        "subtasks",
                        JSONArray().apply {
                            task.subtasks.forEach { sub ->
                                put(
                                    JSONObject().apply {
                                        put("id", sub.id)
                                        put("title", sub.title)
                                        put("done", sub.done)
                                    },
                                )
                            }
                        }.toString(),
                    )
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
