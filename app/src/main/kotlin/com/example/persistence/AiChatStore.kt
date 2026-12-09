package com.example.persistence

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AiMessageStatus(val wireValue: String) {
    SENDING("sending"),
    GENERATING("generating"),
    FAILED("failed"),
    STOPPED("stopped"),
    DONE("done");

    companion object {
        fun from(value: String?): AiMessageStatus = entries.firstOrNull {
            it.wireValue == value
        } ?: DONE
    }
}

data class AiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val status: AiMessageStatus = AiMessageStatus.DONE,
    val error: String = "",
    val parentId: String = "",
)

data class AiConversation(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val scene: AiScene,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val pinned: Boolean = false,
    val draft: String = "",
    val sourceText: String = "",
    val providedContext: String = "",
    val contextOptions: AiContextOptions = AiContextOptions(),
    val messages: List<AiChatMessage> = emptyList(),
)

/** 会话使用带 schemaVersion 的本地 JSON；该类不读取也不导出 API Key。 */
class AiChatStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
    private val lock = Any()
    private var conversations: MutableList<AiConversation>? = null

    fun listConversations(): List<AiConversation> = synchronized(lock) {
        loaded().sortedWith(compareByDescending<AiConversation> { it.pinned }
            .thenByDescending { it.updatedAt }).map { it.copy() }
    }

    fun getConversation(id: String): AiConversation? = synchronized(lock) {
        loaded().firstOrNull { it.id == id }?.let(::copyConversation)
    }

    fun createConversation(
        scene: AiScene,
        sourceText: String = "",
        contextText: String = "",
    ): AiConversation = synchronized(lock) {
        val conversation = AiConversation(
            title = "${AiScenario.title(scene)}会话",
            scene = scene,
            sourceText = sourceText,
            providedContext = contextText,
        )
        loaded().add(conversation)
        persistLocked()
        copyConversation(conversation)
    }

    fun renameConversation(id: String, title: String) = synchronized(lock) {
        val clean = title.trim().take(60)
        if (clean.isNotEmpty()) {
            findLocked(id)?.let { updateLocked(id, it.copy(title = clean, updatedAt = now())) }
        }
    }

    fun setPinned(id: String, pinned: Boolean) = synchronized(lock) {
        findLocked(id)?.let { updateLocked(id, it.copy(pinned = pinned, updatedAt = now())) }
    }

    fun saveDraft(id: String, draft: String) = synchronized(lock) {
        findLocked(id)?.let { updateLocked(id, it.copy(draft = draft)) }
    }

    fun updateContextOptions(id: String, options: AiContextOptions) = synchronized(lock) {
        findLocked(id)?.let { updateLocked(id, it.copy(contextOptions = options)) }
    }

    fun setSourceTextIfBlank(id: String, sourceText: String) = synchronized(lock) {
        findLocked(id)?.let {
            if (it.sourceText.isBlank()) updateLocked(id, it.copy(sourceText = sourceText))
        }
    }

    fun deleteConversation(id: String) = synchronized(lock) {
        val list = loaded()
        if (list.removeAll { it.id == id }) persistLocked()
    }

    fun clear() = synchronized(lock) {
        loaded().clear()
        persistLocked()
    }

    fun beginRequest(conversationId: String, text: String): Pair<AiChatMessage, AiChatMessage>? =
        synchronized(lock) {
            val conversation = findLocked(conversationId) ?: return@synchronized null
            val user = AiChatMessage(
                role = ROLE_USER,
                content = text,
                status = AiMessageStatus.SENDING,
            )
            val assistant = AiChatMessage(
                role = ROLE_ASSISTANT,
                content = "",
                status = AiMessageStatus.GENERATING,
                parentId = user.id,
            )
            val isFirstUser = conversation.messages.none {
                it.role == ROLE_USER && it.content.isNotBlank()
            }
            val title = if (isFirstUser) text.lineSequence().first().trim().take(36)
                .ifBlank { conversation.title } else conversation.title
            updateLocked(
                conversationId,
                conversation.copy(
                    title = title,
                    draft = "",
                    updatedAt = now(),
                    messages = conversation.messages + user + assistant,
                ),
            )
            user to assistant
        }

    fun prepareRetry(conversationId: String, userId: String, assistantId: String?) =
        synchronized(lock) {
            val conversation = findLocked(conversationId) ?: return@synchronized null
            val user = conversation.messages.firstOrNull { it.id == userId && it.role == ROLE_USER }
                ?: return@synchronized null
            val assistant = assistantId?.let { id ->
                conversation.messages.firstOrNull { it.id == id && it.role == ROLE_ASSISTANT }
            } ?: AiChatMessage(
                role = ROLE_ASSISTANT,
                content = "",
                status = AiMessageStatus.GENERATING,
                parentId = user.id,
            )
            val messages = conversation.messages.map {
                when (it.id) {
                    user.id -> it.copy(status = AiMessageStatus.SENDING, error = "")
                    assistant.id -> it.copy(
                        content = "",
                        status = AiMessageStatus.GENERATING,
                        error = "",
                        parentId = user.id,
                    )
                    else -> it
                }
            }.let { list ->
                if (list.any { it.id == assistant.id }) list else list + assistant.copy(
                    content = "",
                    status = AiMessageStatus.GENERATING,
                    parentId = user.id,
                )
            }
            updateLocked(
                conversationId,
                conversation.copy(messages = messages, updatedAt = now()),
            )
            user to assistant
        }

    fun appendContent(conversationId: String, messageId: String, delta: String) = synchronized(lock) {
        if (delta.isEmpty()) return@synchronized
        mutateMessage(conversationId, messageId) {
            it.copy(content = it.content + delta, status = AiMessageStatus.GENERATING)
        }
    }

    fun setMessageState(
        conversationId: String,
        messageId: String,
        status: AiMessageStatus,
        error: String = "",
    ) = synchronized(lock) {
        mutateMessage(conversationId, messageId) { it.copy(status = status, error = error) }
    }

    fun deleteMessage(conversationId: String, messageId: String) = synchronized(lock) {
        val conversation = findLocked(conversationId) ?: return@synchronized
        updateLocked(
            conversationId,
            conversation.copy(
                messages = conversation.messages.filterNot { it.id == messageId },
                updatedAt = now(),
            ),
        )
    }

    fun exportBackup(): JSONArray = synchronized(lock) {
        JSONArray().apply {
            loaded().forEach { conversation -> put(conversationToJson(conversation)) }
        }
    }

    /** 先完整解析再替换内存与磁盘，任何非法条目都不会造成部分导入。 */
    fun importBackup(data: JSONArray, replace: Boolean) = synchronized(lock) {
        val imported = mutableListOf<AiConversation>()
        for (index in 0 until data.length()) {
            val item = data.optJSONObject(index)
                ?: throw IllegalArgumentException("第 ${index + 1} 个会话格式无效")
            val version = item.optInt("schemaVersion", 1)
            if (version > SCHEMA_VERSION || version < 1) {
                throw IllegalArgumentException("不支持的 AI 备份版本：$version")
            }
            imported += conversationFromJson(item)
        }
        val current = if (replace) mutableListOf() else loaded()
        imported.forEach { incoming ->
            current.removeAll { it.id == incoming.id }
            current += incoming
        }
        conversations = current
        persistLocked()
    }

    private fun loaded(): MutableList<AiConversation> {
        conversations?.let { return it }
        val raw = preferences.getString(KEY_CONVERSATIONS, null)
        val parsed = mutableListOf<AiConversation>()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val array = if (raw.trimStart().startsWith("[")) {
                    JSONArray(raw)
                } else {
                    JSONObject(raw).optJSONArray("conversations") ?: JSONArray()
                }
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let { parsed += conversationFromJson(it) }
                }
            }
        }
        // 进程被杀后不存在仍在执行的本地请求，恢复为可重试的停止状态。
        conversations = parsed.map { conversation ->
            conversation.copy(messages = conversation.messages.map { message ->
                when (message.status) {
                    AiMessageStatus.SENDING, AiMessageStatus.GENERATING -> message.copy(
                        status = AiMessageStatus.STOPPED,
                        error = "上次生成因应用退出而停止",
                    )
                    else -> message
                }
            })
        }.toMutableList()
        return conversations!!
    }

    private fun findLocked(id: String): AiConversation? = loaded().firstOrNull { it.id == id }

    private fun updateLocked(id: String, value: AiConversation) {
        val list = loaded()
        val index = list.indexOfFirst { it.id == id }
        if (index >= 0) {
            list[index] = value
            persistLocked()
        }
    }

    private fun mutateMessage(
        conversationId: String,
        messageId: String,
        transform: (AiChatMessage) -> AiChatMessage,
    ) {
        val conversation = findLocked(conversationId) ?: return
        var found = false
        val messages = conversation.messages.map {
            if (it.id == messageId) {
                found = true
                transform(it)
            } else it
        }
        if (found) {
            updateLocked(conversationId, conversation.copy(messages = messages, updatedAt = now()))
        }
    }

    private fun persistLocked() {
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("conversations", JSONArray().apply {
                loaded().forEach { put(conversationToJson(it)) }
            })
        }
        preferences.edit().putString(KEY_CONVERSATIONS, root.toString()).commit()
    }

    private fun conversationToJson(conversation: AiConversation) = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("id", conversation.id)
        put("title", conversation.title)
        put("scene", conversation.scene.name)
        put("createdAt", conversation.createdAt)
        put("updatedAt", conversation.updatedAt)
        put("pinned", conversation.pinned)
        put("draft", conversation.draft)
        put("sourceText", conversation.sourceText)
        put("providedContext", conversation.providedContext)
        put("contextOptions", JSONObject().apply {
            put("todayTasks", conversation.contextOptions.todayTasks)
            put("todayHabits", conversation.contextOptions.todayHabits)
            put("rangeEnabled", conversation.contextOptions.rangeEnabled)
            put("rangeStart", conversation.contextOptions.rangeStart)
            put("rangeEnd", conversation.contextOptions.rangeEnd)
        })
        put("messages", JSONArray().apply {
            conversation.messages.forEach { message ->
                put(JSONObject().apply {
                    put("id", message.id)
                    put("role", message.role)
                    put("content", message.content)
                    put("createdAt", message.createdAt)
                    put("status", message.status.wireValue)
                    put("error", message.error)
                    put("parentId", message.parentId)
                })
            }
        })
    }

    private fun conversationFromJson(item: JSONObject): AiConversation {
        val id = item.optString("id").ifBlank { UUID.randomUUID().toString() }
        val scene = AiScenario.scene(item.optString("scene"))
        val createdAt = item.optLong("createdAt", now()).takeIf { it > 0L } ?: now()
        val options = item.optJSONObject("contextOptions")
        val messages = mutableListOf<AiChatMessage>()
        val array = item.optJSONArray("messages") ?: JSONArray()
        for (index in 0 until array.length()) {
            val message = array.optJSONObject(index) ?: continue
            val role = message.optString("role")
            if (role != ROLE_USER && role != ROLE_ASSISTANT) continue
            messages += AiChatMessage(
                id = message.optString("id").ifBlank { UUID.randomUUID().toString() },
                role = role,
                content = message.optString("content"),
                createdAt = message.optLong("createdAt", createdAt),
                status = AiMessageStatus.from(message.optString("status")),
                error = message.optString("error").take(500),
                parentId = message.optString("parentId"),
            )
        }
        return AiConversation(
            id = id,
            title = item.optString("title").trim().take(60)
                .ifBlank { "${AiScenario.title(scene)}会话" },
            scene = scene,
            createdAt = createdAt,
            updatedAt = item.optLong("updatedAt", createdAt),
            pinned = item.optBoolean("pinned", false),
            draft = item.optString("draft"),
            sourceText = item.optString("sourceText"),
            providedContext = item.optString("providedContext"),
            contextOptions = AiContextOptions(
                todayTasks = options?.optBoolean("todayTasks", false) ?: false,
                todayHabits = options?.optBoolean("todayHabits", false) ?: false,
                rangeEnabled = options?.optBoolean("rangeEnabled", false) ?: false,
                rangeStart = options?.optString("rangeStart").orEmpty(),
                rangeEnd = options?.optString("rangeEnd").orEmpty(),
            ),
            messages = messages,
        )
    }

    private fun copyConversation(value: AiConversation) = value.copy(messages = value.messages)

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val PREFERENCES_NAME = "ai_chats_v2"
        const val KEY_CONVERSATIONS = "conversations"
        const val SCHEMA_VERSION = 2
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
    }
}
