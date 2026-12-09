package com.example.persistence

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class AiLocalContext(
    val text: String,
    val count: Int,
    val labels: List<String>,
)

/** 只读取用户明确勾选的本地范围；不会读取加密备忘。 */
internal class AiContextFactory(context: Context) {
    private val taskStore = TaskStore(context.applicationContext)
    private val recordStore = RecordStore(context.applicationContext)
    private val zone: ZoneId = ZoneId.systemDefault()

    fun build(options: AiContextOptions): AiLocalContext {
        if (!options.todayTasks && !options.todayHabits && !options.rangeEnabled) {
            return AiLocalContext("", 0, emptyList())
        }
        val sections = mutableListOf<String>()
        val labels = mutableListOf<String>()
        var count = 0
        val today = LocalDate.now(zone)
        val todayKey = today.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val tasks by lazy { taskStore.load() }

        if (options.todayTasks) {
            val selected = tasks.filter { task ->
                !task.isHabit && !task.isCompleted && task.dueAt?.let { due ->
                    Instant.ofEpochMilli(due).atZone(zone).toLocalDate() <= today
                } == true
            }
            if (selected.isNotEmpty()) {
                sections += "今日待办（${selected.size} 项）：\n" + selected.joinToString("\n") {
                    "- ${it.title}｜优先级 ${it.priority.name}｜分类 ${it.category?.name ?: "未设置"}" +
                        (it.dueAt?.let { due -> "｜截止 ${AiScenario.formatDateTime(due)}" } ?: "")
                }
            } else {
                sections += "今日待办：0 项。"
            }
            labels += "今日待办 ${selected.size}"
            count += selected.size
        }

        if (options.todayHabits) {
            val habits = tasks.filter { it.isHabit && (it.checkIns[todayKey] ?: 0) <= 0 }
            if (habits.isNotEmpty()) {
                sections += "今日未完成习惯（${habits.size} 项）：\n" + habits.joinToString("\n") {
                    "- ${it.title}｜目标 ${it.habitGoal}${it.habitUnit}｜连续 ${it.streak} 天"
                }
            } else {
                sections += "今日未完成习惯：0 项。"
            }
            labels += "未完成习惯 ${habits.size}"
            count += habits.size
        }

        if (options.rangeEnabled) {
            val start = runCatching { LocalDate.parse(options.rangeStart) }.getOrNull()
            val end = runCatching { LocalDate.parse(options.rangeEnd) }.getOrNull()
            require(start != null && end != null && start <= end) { "总结日期范围无效" }
            val completed = tasks.filter {
                it.completedAt?.let { time ->
                    val date = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
                    date >= start && date <= end
                } == true
            }
            val checkIns = mutableListOf<String>()
            tasks.filter { it.isHabit }.forEach { habit ->
                habit.checkIns.forEach { (dateKey, value) ->
                    val date = runCatching { LocalDate.parse(dateKey) }.getOrNull()
                    if (date != null && date >= start && date <= end && value > 0) {
                        checkIns += "$dateKey ${habit.title}：$value${habit.habitUnit}"
                    }
                }
            }
            val summaries = recordStore.loadSummaries().filter {
                val date = runCatching { LocalDate.parse(it.dateKey) }.getOrNull()
                date != null && date >= start && date <= end
            }
            val lines = mutableListOf<String>()
            lines += "本地统计（唯一可信数字）：已完成任务 ${completed.size} 项；习惯打卡 ${checkIns.size} 条；已有总结 ${summaries.size} 篇。"
            if (completed.isNotEmpty()) {
                lines += "已完成任务：\n" + completed.joinToString("\n") { "- ${it.title}" }
            }
            if (checkIns.isNotEmpty()) lines += "习惯打卡：\n" + checkIns.joinToString("\n") { "- $it" }
            if (summaries.isNotEmpty()) {
                lines += "已有总结与心情：\n" + summaries.joinToString("\n") {
                    "- ${it.dateKey}｜心情 ${it.mood ?: "未记录"}｜${it.content.take(2_000)}"
                }
            }
            sections += "日期范围 $start 至 $end：\n" + lines.joinToString("\n")
            labels += "范围记录 ${completed.size + checkIns.size + summaries.size}"
            count += completed.size + checkIns.size + summaries.size
        }
        return AiLocalContext(sections.joinToString("\n\n"), count, labels)
    }
}
