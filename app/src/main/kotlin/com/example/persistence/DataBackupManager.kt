package com.example.persistence

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class DataBackupManager(private val context: Context) {
    private val appContext = context.applicationContext
    private val settingsPreferences
        get() = appContext.getSharedPreferences(APP_SETTINGS_PREFERENCES, Context.MODE_PRIVATE)
    private val taskPreferences
        get() = appContext.getSharedPreferences(TASK_PREFERENCES, Context.MODE_PRIVATE)
    private val recordPreferences
        get() = appContext.getSharedPreferences(RECORD_PREFERENCES, Context.MODE_PRIVATE)

    class BackupPreview internal constructor(
        val appVersion: String,
        val exportedAt: Long,
        internal val tasks: List<TaskItem>,
        internal val memos: List<MemoItem>,
        internal val summaries: List<SummaryItem>,
        internal val aiConversations: JSONArray,
        internal val settings: Map<String, Any>,
    ) {
        val taskCount: Int get() = tasks.size
        val habitRecordCount: Int
            get() = tasks.filter { it.isHabit }.sumOf { it.checkIns.size }
        val memoCount: Int get() = memos.size
        val summaryCount: Int get() = summaries.size
        val aiConversationCount: Int get() = aiConversations.length()
    }

    data class ImportResult(
        val taskCount: Int,
        val habitRecordCount: Int,
        val memoCount: Int,
        val summaryCount: Int,
        val aiConversationCount: Int,
        val safetyBackupName: String?,
        val remindersSynced: Boolean,
    )

    class BackupValidationException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    class BackupImportException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    fun exportTo(uri: Uri) {
        val json = createBackup().toString(2)
        val output = appContext.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("无法打开所选文件")
        output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
    }

    fun parse(uri: Uri): BackupPreview = parse(readBackup(uri))

    fun parse(raw: String): BackupPreview {
        val root = try {
            JSONObject(raw)
        } catch (error: Exception) {
            throw BackupValidationException("文件不是有效的 JSON 备份", error)
        }
        val schemaVersion = requireInt(root, "schemaVersion", "schemaVersion")
        val migrated = migrate(root, schemaVersion)
        val appVersion = requireString(migrated, "appVersion", "appVersion", false)
        val exportedAt = requireLong(migrated, "exportedAt", "exportedAt")
        if (exportedAt <= 0L) invalid("exportedAt 必须大于 0")

        val tasks = parseTasks(requireArray(migrated, "tasks", "tasks"))
        val taskById = tasks.associateBy { it.id }
        val habitRecords = parseHabitRecords(
            requireArray(migrated, "habitRecords", "habitRecords"),
        )
        habitRecords.forEach { record ->
            val task = taskById[record.taskId]
                ?: invalid("习惯记录引用了不存在的任务 ${record.taskId}")
            if (!task.isHabit) invalid("习惯记录 ${record.taskId} 不属于习惯")
            task.checkIns[record.dateKey] = record.value
        }

        return BackupPreview(
            appVersion = appVersion,
            exportedAt = exportedAt,
            tasks = tasks,
            memos = parseMemos(requireArray(migrated, "memos", "memos")),
            summaries = parseSummaries(requireArray(migrated, "summaries", "summaries")),
            aiConversations = parseAiConversations(
                requireArray(migrated, "aiConversations", "aiConversations"),
            ),
            settings = parseSettings(requireObject(migrated, "settings", "settings")),
        )
    }

    fun importBackup(preview: BackupPreview, replace: Boolean): ImportResult {
        val taskStore = TaskStore(appContext)
        val recordStore = RecordStore(appContext)
        val aiChatStore = AiChatStore(appContext)
        val previousTasks = taskStore.load()
        val previousMemos = recordStore.loadMemos()
        val previousSummaries = recordStore.loadSummaries()
        val snapshot = captureSnapshot(aiChatStore)
        val safetyBackup = if (replace) createSafetyBackup() else null

        val targetTasks = mergeTasks(previousTasks, preview.tasks, replace)
        val targetMemos = mergeMemos(previousMemos, preview.memos, replace)
        val targetSummaries = mergeById(previousSummaries, preview.summaries, replace) {
            it.dateKey
        }

        try {
            taskStore.save(targetTasks)
            recordStore.saveMemos(targetMemos)
            saveSummaries(recordStore, targetSummaries, replace)
            aiChatStore.importBackup(
                JSONArray(preview.aiConversations.toString()),
                replace,
            )
            applySettings(preview.settings, replace)
        } catch (error: Exception) {
            val rollback = runCatching { restoreSnapshot(snapshot, aiChatStore) }
            if (rollback.isFailure) {
                throw BackupImportException(
                    "导入失败，自动回滚也未完成；请勿重复导入并保留当前安全备份",
                    rollback.exceptionOrNull(),
                )
            }
            throw BackupImportException("导入失败，已恢复导入前的数据", error)
        }

        val remindersSynced = runCatching {
            syncReminders(previousTasks, targetTasks, preview.tasks, replace)
        }.isSuccess
        return ImportResult(
            taskCount = preview.taskCount,
            habitRecordCount = preview.habitRecordCount,
            memoCount = preview.memoCount,
            summaryCount = preview.summaryCount,
            aiConversationCount = preview.aiConversationCount,
            safetyBackupName = safetyBackup?.name,
            remindersSynced = remindersSynced,
        )
    }

    private fun createBackup(): JSONObject {
        val tasks = TaskStore(appContext).load()
        val recordStore = RecordStore(appContext)
        val memos = recordStore.loadMemos()
        val summaries = recordStore.loadSummaries()
        return JSONObject().apply {
            put("schemaVersion", CURRENT_SCHEMA_VERSION)
            put("appVersion", currentAppVersion())
            put("exportedAt", System.currentTimeMillis())
            put("tasks", JSONArray().apply { tasks.forEach { put(taskToJson(it)) } })
            put("habitRecords", habitRecordsToJson(tasks))
            put("memos", JSONArray().apply { memos.forEach { put(memoToJson(it)) } })
            put("summaries", JSONArray().apply { summaries.forEach { put(summaryToJson(it)) } })
            put(
                "aiConversations",
                sanitizeAiArray(AiChatStore(appContext).exportBackup()),
            )
            put("settings", exportSettings())
        }
    }

    private fun createSafetyBackup(): File {
        val directory = File(appContext.filesDir, SAFETY_BACKUP_DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("无法创建应用内安全备份目录")
        }
        val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val destination = File(
            directory,
            "before-replace-$timestamp-${UUID.randomUUID().toString().take(8)}.json",
        )
        val temporary = File(directory, "${destination.name}.tmp")
        try {
            temporary.writeText(createBackup().toString(2), Charsets.UTF_8)
            if (!temporary.renameTo(destination)) {
                throw IOException("无法保存替换前的安全备份")
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        return destination
    }

    private fun migrate(root: JSONObject, schemaVersion: Int): JSONObject = when (schemaVersion) {
        1 -> root
        else -> invalid("不支持 schemaVersion $schemaVersion，请升级应用后再导入")
    }

    private fun parseTasks(array: JSONArray): List<TaskItem> {
        val tasks = linkedMapOf<String, TaskItem>()
        for (index in 0 until array.length()) {
            val path = "tasks[$index]"
            val item = requireObject(array, index, path)
            val id = requireString(item, "id", "$path.id", false)
            val title = requireString(item, "title", "$path.title", false)
            val repeatMode = optionalString(item, "repeatMode", RepeatMode.NONE.name, path)
            if (RepeatMode.entries.none { it.name == repeatMode }) {
                invalid("$path.repeatMode 值无效")
            }
            val priority = optionalString(item, "priority", TaskPriority.MEDIUM.name, path)
            if (TaskPriority.entries.none { it.name == priority }) {
                invalid("$path.priority 值无效")
            }
            val categoryName = optionalString(item, "category", "", path)
            if (categoryName.isNotEmpty() && TaskCategory.entries.none { it.name == categoryName }) {
                invalid("$path.category 值无效")
            }
            tasks[id] = TaskItem(
                id = id,
                title = title,
                createdAt = requireLong(item, "createdAt", "$path.createdAt"),
                isCompleted = optionalBoolean(item, "isCompleted", false, path),
                completedAt = optionalTimestamp(item, "completedAt", path),
                reminderAt = optionalTimestamp(item, "reminderAt", path),
                repeatMode = RepeatMode.valueOf(repeatMode),
                isHabit = optionalBoolean(item, "isHabit", false, path),
                streak = optionalNonNegativeInt(item, "streak", path),
                bestStreak = optionalNonNegativeInt(item, "bestStreak", path),
                lastCheckIn = optionalTimestamp(item, "lastCheckIn", path),
                habitGoal = optionalNonNegativeInt(item, "habitGoal", path),
                habitUnit = optionalString(item, "habitUnit", "", path),
                checkIns = parseCheckIns(item.opt("checkIns"), path),
                generatedFromId = optionalString(item, "generatedFromId", "", path)
                    .takeIf { it.isNotBlank() },
                priority = TaskPriority.valueOf(priority),
                category = categoryName.takeIf { it.isNotEmpty() }?.let(TaskCategory::valueOf),
                dueAt = optionalTimestamp(item, "dueAt", path),
                subtasks = parseSubtasks(item.opt("subtasks"), path),
            )
        }
        return tasks.values.toList()
    }

    private fun parseCheckIns(raw: Any?, path: String): MutableMap<String, Int> {
        val json = when (raw) {
            null, JSONObject.NULL -> return mutableMapOf()
            is JSONObject -> raw
            is String -> if (raw.isBlank()) {
                return mutableMapOf()
            } else {
                parseObject(raw, "$path.checkIns")
            }
            else -> invalid("$path.checkIns 必须是对象或对象字符串")
        }
        val result = mutableMapOf<String, Int>()
        json.keys().forEach { dateKey ->
            requireDateKey(dateKey, "$path.checkIns")
            val value = requireInt(json, dateKey, "$path.checkIns.$dateKey")
            if (value < 0) invalid("$path.checkIns.$dateKey 不能为负数")
            result[dateKey] = value
        }
        return result
    }

    private fun parseSubtasks(raw: Any?, path: String): List<SubTask> {
        val array = when (raw) {
            null, JSONObject.NULL -> return emptyList()
            is JSONArray -> raw
            is String -> if (raw.isBlank()) {
                return emptyList()
            } else {
                parseArray(raw, "$path.subtasks")
            }
            else -> invalid("$path.subtasks 必须是数组或数组字符串")
        }
        return buildList {
            for (index in 0 until array.length()) {
                val itemPath = "$path.subtasks[$index]"
                val item = requireObject(array, index, itemPath)
                add(
                    SubTask(
                        id = requireString(item, "id", "$itemPath.id", false),
                        title = requireString(item, "title", "$itemPath.title", false),
                        done = optionalBoolean(item, "done", false, itemPath),
                    ),
                )
            }
        }
    }

    private data class HabitRecord(val taskId: String, val dateKey: String, val value: Int)

    private fun parseHabitRecords(array: JSONArray): List<HabitRecord> {
        val records = linkedMapOf<Pair<String, String>, HabitRecord>()
        for (index in 0 until array.length()) {
            val path = "habitRecords[$index]"
            val item = requireObject(array, index, path)
            val taskId = requireString(item, "taskId", "$path.taskId", false)
            val dateKey = requireString(item, "dateKey", "$path.dateKey", false)
            requireDateKey(dateKey, path)
            val value = requireInt(item, "value", "$path.value")
            if (value < 0) invalid("$path.value 不能为负数")
            records[taskId to dateKey] = HabitRecord(taskId, dateKey, value)
        }
        return records.values.toList()
    }

    private fun parseMemos(array: JSONArray): List<MemoItem> {
        val memos = linkedMapOf<String, MemoItem>()
        for (index in 0 until array.length()) {
            val path = "memos[$index]"
            val item = requireObject(array, index, path)
            val id = requireString(item, "id", "$path.id", false)
            memos[id] = MemoItem(
                id = id,
                content = requireString(item, "content", "$path.content"),
                createdAt = requireLong(item, "createdAt", "$path.createdAt"),
                updatedAt = requireLong(item, "updatedAt", "$path.updatedAt"),
                richHtml = optionalString(item, "richHtml", "", path),
                tags = optionalString(item, "tags", "", path)
                    .split(MEMO_SEPARATOR)
                    .filter { it.isNotBlank() },
                imagePaths = emptyList(),
                linkedDate = optionalString(item, "linkedDate", "", path)
                    .takeIf { it.isNotBlank() },
                linkedTaskId = optionalString(item, "linkedTaskId", "", path)
                    .takeIf { it.isNotBlank() },
                pinned = optionalBoolean(item, "pinned", false, path),
                deletedAt = optionalTimestamp(item, "deletedAt", path),
                folder = optionalString(item, "folder", "", path),
                locked = false,
                passwordHash = "",
                title = optionalString(item, "title", "", path),
                account = optionalString(item, "account", "", path),
                password = optionalString(item, "password", "", path),
            )
        }
        return memos.values.toList()
    }

    private fun parseSummaries(array: JSONArray): List<SummaryItem> {
        val summaries = linkedMapOf<String, SummaryItem>()
        for (index in 0 until array.length()) {
            val path = "summaries[$index]"
            val item = requireObject(array, index, path)
            val dateKey = requireString(item, "dateKey", "$path.dateKey", false)
            requireDateKey(dateKey, path)
            summaries[dateKey] = SummaryItem(
                dateKey = dateKey,
                content = requireString(item, "content", "$path.content"),
                updatedAt = requireLong(item, "updatedAt", "$path.updatedAt"),
                mood = optionalString(item, "mood", "", path).takeIf { it.isNotBlank() },
            )
        }
        return summaries.values.toList()
    }

    private fun parseAiConversations(array: JSONArray): JSONArray {
        val sanitized = sanitizeAiArray(array)
        val conversations = linkedMapOf<String, JSONObject>()
        for (index in 0 until sanitized.length()) {
            val path = "aiConversations[$index]"
            val conversation = requireObject(sanitized, index, path)
            val id = requireString(conversation, "id", "$path.id", false)
            val aiVersion = optionalInt(conversation, "schemaVersion", 1, path)
            if (aiVersion !in 1..AI_SCHEMA_VERSION) invalid("$path.schemaVersion 不受支持")
            val scene = optionalString(conversation, "scene", AiScene.FREE.name, path)
            if (AiScene.entries.none { it.name == scene }) invalid("$path.scene 值无效")
            optionalString(conversation, "title", "", path)
            optionalTimestamp(conversation, "createdAt", path)
            optionalTimestamp(conversation, "updatedAt", path)
            optionalBoolean(conversation, "pinned", false, path)
            optionalString(conversation, "sourceText", "", path)
            optionalString(conversation, "providedContext", "", path)
            when (val options = conversation.opt("contextOptions")) {
                null, JSONObject.NULL -> Unit
                is JSONObject -> {
                    optionalBoolean(options, "todayTasks", false, "$path.contextOptions")
                    optionalBoolean(options, "todayHabits", false, "$path.contextOptions")
                    optionalBoolean(options, "rangeEnabled", false, "$path.contextOptions")
                    listOf("rangeStart", "rangeEnd").forEach { key ->
                        val value = optionalString(options, key, "", "$path.contextOptions")
                        if (value.isNotBlank()) requireDateKey(value, "$path.contextOptions.$key")
                    }
                }
                else -> invalid("$path.contextOptions 必须是对象")
            }
            val messages = requireArray(conversation, "messages", "$path.messages")
            for (messageIndex in 0 until messages.length()) {
                val messagePath = "$path.messages[$messageIndex]"
                val message = requireObject(messages, messageIndex, messagePath)
                requireString(message, "id", "$messagePath.id", false)
                val role = requireString(message, "role", "$messagePath.role", false)
                if (role !in AI_ROLES) invalid("$messagePath.role 值无效")
                requireString(message, "content", "$messagePath.content")
                optionalTimestamp(message, "createdAt", messagePath)
                val status = optionalString(message, "status", "done", messagePath)
                if (status !in AI_MESSAGE_STATUSES) invalid("$messagePath.status 值无效")
                optionalString(message, "error", "", messagePath)
                optionalString(message, "parentId", "", messagePath)
            }
            conversations[id] = conversation
        }
        return JSONArray().apply { conversations.values.forEach { put(it) } }
    }

    private fun parseSettings(json: JSONObject): Map<String, Any> {
        val result = mutableMapOf<String, Any>()
        json.keys().forEach { key ->
            val path = "settings.$key"
            when (key) {
                KEY_THEME -> {
                    val theme = requireString(json, key, path, false)
                    val mapped = AppSettings.themeForKey(theme)
                        ?: invalid("$path 值无效")
                    result[key] = mapped.key
                }
                KEY_DARK_MODE -> {
                    val mode = requireInt(json, key, path)
                    if (mode !in setOf(
                            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                            AppCompatDelegate.MODE_NIGHT_NO,
                            AppCompatDelegate.MODE_NIGHT_YES,
                        )
                    ) {
                        invalid("$path 值无效")
                    }
                    result[key] = mode
                }
                // v2.3.0 起存储告警固定为 90%，忽略旧备份中的自定义阈值。
                KEY_STORAGE_THRESHOLD -> Unit
                KEY_FONT_SCALE -> {
                    val scale = requireNumber(json, key, path).toFloat()
                    if (scale !in ALLOWED_FONT_SCALES) invalid("$path 值无效")
                    result[key] = scale
                }
                KEY_AMOLED, KEY_ORANGE_LEGACY -> Unit
                KEY_NOTIFY_TASKS, KEY_NOTIFY_HABITS, KEY_NOTIFY_STORAGE,
                -> result[key] = requireBoolean(json, key, path)
            }
        }
        return result
    }

    private fun taskToJson(task: TaskItem): JSONObject = JSONObject().apply {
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
                task.checkIns.forEach { (dateKey, value) -> put(dateKey, value) }
            }.toString(),
        )
        put("generatedFromId", task.generatedFromId.orEmpty())
        put("priority", task.priority.name)
        put("category", task.category?.name.orEmpty())
        put("dueAt", task.dueAt ?: 0L)
        put(
            "subtasks",
            JSONArray().apply {
                task.subtasks.forEach { subtask ->
                    put(
                        JSONObject().apply {
                            put("id", subtask.id)
                            put("title", subtask.title)
                            put("done", subtask.done)
                        },
                    )
                }
            }.toString(),
        )
    }

    private fun habitRecordsToJson(tasks: List<TaskItem>): JSONArray = JSONArray().apply {
        tasks.filter { it.isHabit }.forEach { task ->
            task.checkIns.forEach { (dateKey, value) ->
                put(
                    JSONObject().apply {
                        put("taskId", task.id)
                        put("dateKey", dateKey)
                        put("value", value)
                    },
                )
            }
        }
    }

    private fun memoToJson(memo: MemoItem): JSONObject = JSONObject().apply {
        put("id", memo.id)
        put("content", memo.content)
        put("createdAt", memo.createdAt)
        put("updatedAt", memo.updatedAt)
        put("richHtml", memo.richHtml)
        put("tags", memo.tags.joinToString(MEMO_SEPARATOR))
        put("linkedDate", memo.linkedDate.orEmpty())
        put("linkedTaskId", memo.linkedTaskId.orEmpty())
        put("pinned", memo.pinned)
        put("deletedAt", memo.deletedAt ?: 0L)
        put("folder", memo.folder)
        // 密码本字段：随普通备份导出，便于换机恢复账号密码。
        put("title", memo.title)
        put("account", memo.account)
        put("password", memo.password)
        // 普通备份不携带附件、密码哈希或无法解锁的加密标记。
        put("locked", false)
    }

    private fun summaryToJson(summary: SummaryItem): JSONObject = JSONObject().apply {
        put("dateKey", summary.dateKey)
        put("content", summary.content)
        put("updatedAt", summary.updatedAt)
        put("mood", summary.mood.orEmpty())
    }

    private fun exportSettings(): JSONObject = JSONObject().apply {
        put(KEY_THEME, AppSettings.currentTheme(appContext).key)
        put(KEY_DARK_MODE, AppSettings.darkModePreference(appContext))
        put(KEY_STORAGE_THRESHOLD, AppSettings.STORAGE_THRESHOLD)
        put(KEY_FONT_SCALE, AppSettings.fontScale(appContext).toDouble())
        put(KEY_NOTIFY_TASKS, AppSettings.notifyTasks(appContext))
        put(KEY_NOTIFY_HABITS, AppSettings.notifyHabits(appContext))
        put(KEY_NOTIFY_STORAGE, AppSettings.notifyStorage(appContext))
    }

    private fun saveSummaries(
        recordStore: RecordStore,
        summaries: List<SummaryItem>,
        replace: Boolean,
    ) {
        if (replace && !recordPreferences.edit().remove(KEY_SUMMARIES).commit()) {
            throw IOException("无法准备替换每日总结")
        }
        summaries.forEach { summary ->
            recordStore.saveSummary(summary.dateKey, summary.content, summary.mood)
        }
        // saveSummary 会刷新修改时间；恢复原时间戳以避免合法字段被导入破坏。
        val importedTimes = summaries.associate { it.dateKey to it.updatedAt }
        val saved = recordStore.loadSummaries()
        val raw = JSONArray().apply {
            saved.forEach { summary ->
                put(summaryToJson(summary).apply {
                    put("updatedAt", importedTimes[summary.dateKey] ?: summary.updatedAt)
                })
            }
        }
        if (!recordPreferences.edit().putString(KEY_SUMMARIES, raw.toString()).commit()) {
            throw IOException("无法保存每日总结")
        }
    }

    private fun applySettings(settings: Map<String, Any>, replace: Boolean) {
        val editor = settingsPreferences.edit()
        if (replace) SAFE_SETTING_KEYS.forEach(editor::remove)
        settings.forEach { (key, value) -> editor.putKnownValue(key, value) }
        if (!editor.commit()) throw IOException("无法恢复应用设置")
    }

    private fun captureSnapshot(aiChatStore: AiChatStore): StoreSnapshot = StoreSnapshot(
        rawTasks = taskPreferences.getString(KEY_TASKS, null),
        rawMemos = recordPreferences.getString(KEY_MEMOS, null),
        rawSummaries = recordPreferences.getString(KEY_SUMMARIES, null),
        rawSettings = SAFE_SETTING_KEYS.associateWith { settingsPreferences.all[it] },
        rawAiConversations = aiChatStore.exportBackup().toString(),
    )

    private fun restoreSnapshot(snapshot: StoreSnapshot, aiChatStore: AiChatStore) {
        check(taskPreferences.edit().putOrRemove(KEY_TASKS, snapshot.rawTasks).commit()) {
            "恢复任务失败"
        }
        val recordEditor = recordPreferences.edit()
            .putOrRemove(KEY_MEMOS, snapshot.rawMemos)
            .putOrRemove(KEY_SUMMARIES, snapshot.rawSummaries)
        check(recordEditor.commit()) { "恢复记录失败" }
        val settingsEditor = settingsPreferences.edit()
        snapshot.rawSettings.forEach { (key, value) ->
            if (value == null) settingsEditor.remove(key) else settingsEditor.putKnownValue(key, value)
        }
        check(settingsEditor.commit()) { "恢复设置失败" }
        aiChatStore.importBackup(JSONArray(snapshot.rawAiConversations), true)
    }

    private fun syncReminders(
        previous: List<TaskItem>,
        target: List<TaskItem>,
        imported: List<TaskItem>,
        replace: Boolean,
    ) {
        val importedIds = imported.mapTo(mutableSetOf()) { it.id }
        val idsToCancel = if (replace) previous.map { it.id } else importedIds.toList()
        idsToCancel.forEach { ReminderScheduler.cancel(appContext, it) }
        target.filter { task ->
            !task.isCompleted && task.reminderAt != null &&
                (replace || task.id in importedIds)
        }.forEach { ReminderScheduler.schedule(appContext, it) }
    }

    private fun readBackup(uri: Uri): String {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("无法打开所选备份")
        val output = ByteArrayOutputStream()
        input.use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_BACKUP_BYTES) {
                    throw BackupValidationException("备份文件过大，最大支持 32 MB")
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun currentAppVersion(): String = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
    }.getOrNull().takeUnless { it.isNullOrBlank() } ?: "unknown"

    private fun sanitizeAiArray(source: JSONArray): JSONArray {
        val result = JSONArray()
        for (index in 0 until source.length()) {
            result.put(sanitizeAiValue(source.opt(index)))
        }
        return result
    }

    private fun sanitizeAiValue(value: Any?): Any = when (value) {
        is JSONObject -> JSONObject().apply {
            value.keys().forEach { key ->
                if (key.lowercase(Locale.US) !in SENSITIVE_JSON_KEYS) {
                    put(key, sanitizeAiValue(value.opt(key)))
                }
            }
        }
        is JSONArray -> JSONArray().apply {
            for (index in 0 until value.length()) put(sanitizeAiValue(value.opt(index)))
        }
        JSONObject.NULL -> JSONObject.NULL
        null -> JSONObject.NULL
        else -> value
    }

    private data class StoreSnapshot(
        val rawTasks: String?,
        val rawMemos: String?,
        val rawSummaries: String?,
        val rawSettings: Map<String, Any?>,
        val rawAiConversations: String,
    )

    private fun mergeTasks(
        current: List<TaskItem>,
        imported: List<TaskItem>,
        replace: Boolean,
    ): List<TaskItem> {
        if (replace) return imported
        val merged = linkedMapOf<String, TaskItem>()
        current.forEach { merged[it.id] = it }
        imported.forEach { incoming ->
            val existing = merged[incoming.id]
            if (existing?.isHabit == true && incoming.isHabit) {
                val checkIns = existing.checkIns.toMutableMap()
                checkIns.putAll(incoming.checkIns)
                incoming.checkIns = checkIns
            }
            merged[incoming.id] = incoming
        }
        return merged.values.toList()
    }

    private fun mergeMemos(
        current: List<MemoItem>,
        imported: List<MemoItem>,
        replace: Boolean,
    ): List<MemoItem> {
        if (replace) return imported
        val merged = linkedMapOf<String, MemoItem>()
        current.forEach { merged[it.id] = it }
        imported.forEach { incoming ->
            val existing = merged[incoming.id]
            if (existing?.locked == true) {
                // 普通备份不含访问密码，合并且不能借此解除现有备忘的访问保护。
                incoming.locked = true
                incoming.passwordHash = existing.passwordHash
            }
            merged[incoming.id] = incoming
        }
        return merged.values.toList()
    }

    private fun <T> mergeById(
        current: List<T>,
        imported: List<T>,
        replace: Boolean,
        id: (T) -> String,
    ): List<T> {
        val merged = linkedMapOf<String, T>()
        if (!replace) current.forEach { merged[id(it)] = it }
        imported.forEach { merged[id(it)] = it }
        return merged.values.toList()
    }

    private fun SharedPreferences.Editor.putOrRemove(key: String, value: String?) =
        if (value == null) remove(key) else putString(key, value)

    private fun SharedPreferences.Editor.putKnownValue(key: String, value: Any) {
        require(key in SAFE_SETTING_KEYS) { "未知设置键" }
        when (value) {
            is String -> putString(key, value)
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is Float -> putFloat(key, value)
            else -> throw IllegalArgumentException("设置类型无效")
        }
    }

    private fun requireObject(parent: JSONObject, key: String, path: String): JSONObject =
        parent.opt(key) as? JSONObject ?: invalid("$path 必须是对象")

    private fun requireObject(array: JSONArray, index: Int, path: String): JSONObject =
        array.opt(index) as? JSONObject ?: invalid("$path 必须是对象")

    private fun requireArray(parent: JSONObject, key: String, path: String): JSONArray =
        parent.opt(key) as? JSONArray ?: invalid("$path 必须是数组")

    private fun requireString(
        parent: JSONObject,
        key: String,
        path: String,
        allowBlank: Boolean = true,
    ): String {
        val value = parent.opt(key) as? String ?: invalid("$path 必须是字符串")
        if (!allowBlank && value.isBlank()) invalid("$path 不能为空")
        return value
    }

    private fun optionalString(
        parent: JSONObject,
        key: String,
        default: String,
        path: String,
    ): String = when (val value = parent.opt(key)) {
        null, JSONObject.NULL -> default
        is String -> value
        else -> invalid("$path.$key 必须是字符串")
    }

    private fun requireBoolean(parent: JSONObject, key: String, path: String): Boolean =
        parent.opt(key) as? Boolean ?: invalid("$path 必须是布尔值")

    private fun optionalBoolean(
        parent: JSONObject,
        key: String,
        default: Boolean,
        path: String,
    ): Boolean = when (val value = parent.opt(key)) {
        null, JSONObject.NULL -> default
        is Boolean -> value
        else -> invalid("$path.$key 必须是布尔值")
    }

    private fun requireNumber(parent: JSONObject, key: String, path: String): Number =
        parent.opt(key) as? Number ?: invalid("$path 必须是数字")

    private fun requireLong(parent: JSONObject, key: String, path: String): Long {
        val number = requireNumber(parent, key, path)
        val result = number.toLong()
        if (number.toDouble() != result.toDouble()) invalid("$path 必须是整数")
        return result
    }

    private fun requireInt(parent: JSONObject, key: String, path: String): Int {
        val result = requireLong(parent, key, path)
        if (result !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
            invalid("$path 超出整数范围")
        }
        return result.toInt()
    }

    private fun optionalInt(
        parent: JSONObject,
        key: String,
        default: Int,
        path: String,
    ): Int = when (parent.opt(key)) {
        null, JSONObject.NULL -> default
        else -> requireInt(parent, key, "$path.$key")
    }

    private fun optionalNonNegativeInt(parent: JSONObject, key: String, path: String): Int {
        val value = optionalInt(parent, key, 0, path)
        if (value < 0) invalid("$path.$key 不能为负数")
        return value
    }

    private fun optionalTimestamp(parent: JSONObject, key: String, path: String): Long? {
        val value = when (parent.opt(key)) {
            null, JSONObject.NULL -> return null
            else -> requireLong(parent, key, "$path.$key")
        }
        if (value < 0L) invalid("$path.$key 不能为负数")
        return value.takeIf { it > 0L }
    }

    private fun requireDateKey(value: String, path: String) {
        val valid = DATE_KEY_REGEX.matches(value) && runCatching {
            java.time.LocalDate.parse(value)
        }.isSuccess
        if (!valid) invalid("$path 的 dateKey 必须是有效的 yyyy-MM-dd 日期")
    }

    private fun parseObject(raw: String, path: String): JSONObject = try {
        JSONObject(raw)
    } catch (error: Exception) {
        throw BackupValidationException("$path 不是有效对象", error)
    }

    private fun parseArray(raw: String, path: String): JSONArray = try {
        JSONArray(raw)
    } catch (error: Exception) {
        throw BackupValidationException("$path 不是有效数组", error)
    }

    private fun invalid(message: String): Nothing = throw BackupValidationException(message)

    companion object {
        private const val CURRENT_SCHEMA_VERSION = 1
        private const val AI_SCHEMA_VERSION = 2
        private const val MAX_BACKUP_BYTES = 32 * 1024 * 1024
        private const val SAFETY_BACKUP_DIRECTORY = "backups"
        private const val APP_SETTINGS_PREFERENCES = "app_settings"
        private const val TASK_PREFERENCES = "today_tasks"
        private const val RECORD_PREFERENCES = "records"
        private const val KEY_TASKS = "tasks"
        private const val KEY_MEMOS = "memos"
        private const val KEY_SUMMARIES = "summaries"
        private const val MEMO_SEPARATOR = "\u001F"

        private const val KEY_THEME = "app_theme"
        private const val KEY_ORANGE_LEGACY = "orange_theme"
        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_STORAGE_THRESHOLD = "storage_threshold"
        private const val KEY_FONT_SCALE = "font_scale"
        private const val KEY_AMOLED = "amoled_dark"
        private const val KEY_NOTIFY_TASKS = "notify_tasks"
        private const val KEY_NOTIFY_HABITS = "notify_habits"
        private const val KEY_NOTIFY_STORAGE = "notify_storage"

        private val SAFE_SETTING_KEYS = setOf(
            KEY_THEME,
            KEY_DARK_MODE,
            KEY_FONT_SCALE,
            KEY_NOTIFY_TASKS,
            KEY_NOTIFY_HABITS,
            KEY_NOTIFY_STORAGE,
        )
        private val ALLOWED_FONT_SCALES = setOf(0.85f, 1.0f, 1.15f, 1.3f)
        private val AI_ROLES = setOf("user", "assistant")
        private val AI_MESSAGE_STATUSES = setOf(
            "sending",
            "generating",
            "failed",
            "stopped",
            "done",
        )
        private val DATE_KEY_REGEX = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val SENSITIVE_JSON_KEYS = setOf(
            "api_key",
            "apikey",
            "authorization",
            "password",
            "passwordhash",
            "password_hash",
            "draft",
            "draftcontent",
            "cachedimage",
            "cacheimage",
            "cachedimages",
            "cacheimages",
            "imagepath",
            "imagepaths",
        )
    }
}
