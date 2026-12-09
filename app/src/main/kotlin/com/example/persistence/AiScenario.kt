package com.example.persistence

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

enum class AiScene {
    TODAY_PLAN,
    TASK_BREAKDOWN,
    MEMO_POLISH,
    REVIEW,
    WEEKLY_REPORT,
    FREE,
}

data class AiContextOptions(
    val todayTasks: Boolean = false,
    val todayHabits: Boolean = false,
    val rangeEnabled: Boolean = false,
    val rangeStart: String = "",
    val rangeEnd: String = "",
)

data class AiTaskDraft(
    var title: String,
    var subtasks: MutableList<String> = mutableListOf(),
    var category: TaskCategory = TaskCategory.LIFE,
    var priority: TaskPriority = TaskPriority.MEDIUM,
    var dueAt: Long? = null,
    var reminderAt: Long? = null,
    var selected: Boolean = true,
)

data class AiTaskParseResult(
    val tasks: MutableList<AiTaskDraft>,
    val droppedEmptyTitles: Int,
    val warnings: List<String>,
)

object AiScenario {
    fun scene(value: String?): AiScene = runCatching {
        AiScene.valueOf(value ?: AiScene.FREE.name)
    }.getOrDefault(AiScene.FREE)

    fun title(scene: AiScene): String = when (scene) {
        AiScene.TODAY_PLAN -> "今日规划"
        AiScene.TASK_BREAKDOWN -> "任务拆解"
        AiScene.MEMO_POLISH -> "备忘润色"
        AiScene.REVIEW -> "每日复盘"
        AiScene.WEEKLY_REPORT -> "周报草稿"
        AiScene.FREE -> "自由问答"
    }

    fun description(scene: AiScene): String = when (scene) {
        AiScene.TODAY_PLAN -> "按优先级安排可执行的一天"
        AiScene.TASK_BREAKDOWN -> "拆成 2–8 个可执行子任务"
        AiScene.MEMO_POLISH -> "润色、缩写、扩写或整理清单"
        AiScene.REVIEW -> "基于真实记录整理每日收获"
        AiScene.WEEKLY_REPORT -> "汇总本周进展与下周计划"
        AiScene.FREE -> "不附带本地数据，自由提问"
    }

    fun example(scene: AiScene): String = when (scene) {
        AiScene.TODAY_PLAN -> "请根据我描述的事情安排今天，上午有两小时专注时间"
        AiScene.TASK_BREAKDOWN -> "准备一次部门产品发布会"
        AiScene.MEMO_POLISH -> "请把这段文字润色得更清晰：\n今天事情很多，但最重要的还是先完成方案。"
        AiScene.REVIEW -> "请总结今天的进展、需要改进的地方和明天的第一步"
        AiScene.WEEKLY_REPORT -> "请整理本周完成事项、亮点、问题和下周计划"
        AiScene.FREE -> "怎样把一个大目标变成今天能开始的小行动？"
    }

    fun systemPrompt(scene: AiScene): String {
        val base = "你是 insist 应用里的 AI 助手，使用简体中文，回答简洁、真诚、务实。" +
            "不得声称已直接写入应用数据，所有写入都由用户在客户端预览确认。"
        return when (scene) {
            AiScene.TODAY_PLAN -> base +
                "请按优先级、建议时段和执行步骤规划。不得虚构未提供的已有任务。" +
                "最终只输出 JSON，不要 Markdown，格式为 {\"tasks\":[{" +
                "\"title\":\"任务标题\",\"subtasks\":[\"步骤\"]," +
                "\"category\":\"STUDY|WORK|LIFE\",\"priority\":\"HIGH|MEDIUM|LOW\"," +
                "\"dueAt\":\"yyyy-MM-dd HH:mm 或空\",\"reminderAt\":\"yyyy-MM-dd HH:mm 或空\"}]}。"
            AiScene.TASK_BREAKDOWN -> base +
                "把一个任务拆成 2–8 个具体、可执行且彼此不重复的子任务。" +
                "最终只输出一个 JSON 对象，不要 Markdown，格式为 {\"title\":\"主任务\"," +
                "\"subtasks\":[\"步骤1\",\"步骤2\"],\"category\":\"STUDY|WORK|LIFE\"," +
                "\"priority\":\"HIGH|MEDIUM|LOW\",\"dueAt\":\"\",\"reminderAt\":\"\"}。"
            AiScene.MEMO_POLISH -> base +
                "处理用户提供的全文；若用户另有要求，可润色、缩写、扩写、提取摘要、整理清单或生成标题。" +
                "保留事实，不添加原文没有的经历或数据。直接给出可保存的结果。"
            AiScene.REVIEW -> base +
                "根据用户明确附带的真实记录组织复盘，包含完成概览、坚持亮点、未完成原因提示和下一步建议。" +
                "统计数字只能引用提供的本地统计，不自行推算或夸大。输出可编辑的普通文本。"
            AiScene.WEEKLY_REPORT -> base +
                "根据用户明确附带的记录起草周报，包含本周进展、亮点、问题与下周计划。" +
                "统计数字只能引用本地统计，不自行编造。输出结构清楚、可直接编辑的草稿。"
            AiScene.FREE -> base
        }
    }

    fun parseTasks(content: String, scene: AiScene): AiTaskParseResult {
        val warnings = mutableListOf<String>()
        val root = extractJson(content) ?: return AiTaskParseResult(
            mutableListOf(),
            0,
            listOf("没有识别到 JSON 任务结果，可重试或复制原文手动整理。"),
        )
        val rawTasks = mutableListOf<JSONObject>()
        when (root) {
            is JSONArray -> (0 until root.length()).forEach { index ->
                root.optJSONObject(index)?.let(rawTasks::add)
            }
            is JSONObject -> {
                val array = root.optJSONArray("tasks") ?: root.optJSONArray("plans")
                if (array != null) {
                    (0 until array.length()).forEach { index ->
                        array.optJSONObject(index)?.let(rawTasks::add)
                    }
                } else if (root.has("title") || root.has("subtasks")) {
                    rawTasks += root
                }
            }
        }
        var dropped = 0
        val drafts = mutableListOf<AiTaskDraft>()
        rawTasks.take(if (scene == AiScene.TASK_BREAKDOWN) 1 else 20).forEach { item ->
            val title = item.optString("title").trim().take(120)
            if (title.isEmpty()) {
                dropped++
                return@forEach
            }
            val subtasks = mutableListOf<String>()
            val subtaskArray = item.optJSONArray("subtasks") ?: item.optJSONArray("steps")
            if (subtaskArray != null) {
                (0 until subtaskArray.length()).forEach { index ->
                    val value = when (val raw = subtaskArray.opt(index)) {
                        is JSONObject -> raw.optString("title")
                        else -> raw?.toString().orEmpty()
                    }.trim().take(120)
                    if (value.isNotEmpty()) subtasks += value
                }
            }
            val categoryValue = item.optString("category")
            val category = parseCategory(categoryValue)
            if (categoryValue.isNotBlank() && category == null) {
                warnings += "《$title》的分类无效，已回退为生活。"
            }
            val priorityValue = item.optString("priority")
            val priority = parsePriority(priorityValue)
            if (priorityValue.isNotBlank() && priority == null) {
                warnings += "《$title》的优先级无效，已回退为中。"
            }
            val due = parseDateField(item.opt("dueAt"), true)
            if (item.optString("dueAt").isNotBlank() && due == null) {
                warnings += "《$title》的截止时间无效，导入时不会写入。"
            }
            val reminder = parseDateField(item.opt("reminderAt"), false)
            if (item.optString("reminderAt").isNotBlank() && reminder == null) {
                warnings += "《$title》的提醒时间无效，导入时不会写入。"
            }
            val maxSubtasks = if (scene == AiScene.TASK_BREAKDOWN) 8 else 12
            if (subtasks.size > maxSubtasks) {
                warnings += "《$title》的子任务过多，仅保留前 $maxSubtasks 条。"
            }
            drafts += AiTaskDraft(
                title = title,
                subtasks = subtasks.take(maxSubtasks).toMutableList(),
                category = category ?: TaskCategory.LIFE,
                priority = priority ?: TaskPriority.MEDIUM,
                dueAt = due,
                reminderAt = reminder,
            )
        }
        if (scene == AiScene.TASK_BREAKDOWN) {
            drafts.firstOrNull()?.let { draft ->
                if (draft.subtasks.size < 2) {
                    warnings += "拆解结果少于 2 条，请在预览中补充后再导入。"
                }
            }
        }
        if (drafts.isEmpty() && dropped == 0) warnings += "没有可导入的任务。"
        return AiTaskParseResult(drafts, dropped, warnings.distinct())
    }

    fun parseDate(value: String, endOfDay: Boolean = false): Long? {
        val text = value.trim()
        if (text.isEmpty()) return null
        return runCatching {
            val date = LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)
            date.atTime(if (endOfDay) LocalTime.of(23, 59) else LocalTime.of(9, 0))
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.recoverCatching {
            LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.recoverCatching {
            val formatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)
                .withResolverStyle(ResolverStyle.STRICT)
            LocalDateTime.parse(text, formatter).atZone(ZoneId.systemDefault())
                .toInstant().toEpochMilli()
        }.getOrNull()
    }

    fun formatDateTime(timestamp: Long?): String = timestamp?.let {
        java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime()
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT))
    }.orEmpty()

    private fun parseCategory(value: String): TaskCategory? = when (value.trim().uppercase()) {
        "STUDY", "学习" -> TaskCategory.STUDY
        "WORK", "工作" -> TaskCategory.WORK
        "LIFE", "生活" -> TaskCategory.LIFE
        else -> null
    }

    private fun parsePriority(value: String): TaskPriority? = when (value.trim().uppercase()) {
        "HIGH", "高" -> TaskPriority.HIGH
        "MEDIUM", "中" -> TaskPriority.MEDIUM
        "LOW", "低" -> TaskPriority.LOW
        else -> null
    }

    private fun parseDateField(raw: Any?, due: Boolean): Long? = when (raw) {
        null, JSONObject.NULL -> null
        is Number -> raw.toLong().takeIf { it > 0L }
        else -> parseDate(raw.toString(), due)
    }

    private fun extractJson(content: String): Any? {
        val trimmed = content.trim()
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
            .find(trimmed)?.groupValues?.get(1)?.trim()
        val candidates = buildList {
            fenced?.let(::add)
            add(trimmed)
            val objectStart = trimmed.indexOf('{')
            val objectEnd = trimmed.lastIndexOf('}')
            if (objectStart >= 0 && objectEnd > objectStart) {
                add(trimmed.substring(objectStart, objectEnd + 1))
            }
            val arrayStart = trimmed.indexOf('[')
            val arrayEnd = trimmed.lastIndexOf(']')
            if (arrayStart >= 0 && arrayEnd > arrayStart) {
                add(trimmed.substring(arrayStart, arrayEnd + 1))
            }
        }
        candidates.forEach { candidate ->
            runCatching { return JSONObject(candidate) }
            runCatching { return JSONArray(candidate) }
        }
        return null
    }
}
