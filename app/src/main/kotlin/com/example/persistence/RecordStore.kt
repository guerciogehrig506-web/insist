package com.example.persistence

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class MemoItem(
    val id: String,
    var content: String,
    val createdAt: Long,
    var updatedAt: Long,
    var richHtml: String = "",
    var tags: List<String> = emptyList(),
    var imagePaths: List<String> = emptyList(),
    var linkedDate: String? = null,
    var linkedTaskId: String? = null,
    var pinned: Boolean = false,
    var deletedAt: Long? = null,
    var folder: String = "",
    var locked: Boolean = false,
    var passwordHash: String = "",
    var title: String = "",
    var account: String = "",
    var password: String = "",
)

data class SummaryItem(
    val dateKey: String,
    var content: String,
    var updatedAt: Long,
    var mood: String? = null,
)

class RecordStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun loadMemos(): MutableList<MemoItem> {
        val raw = preferences.getString(KEY_MEMOS, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        MemoItem(
                            id = item.getString("id"),
                            content = item.getString("content"),
                            createdAt = item.optLong("createdAt", 0L),
                            updatedAt = item.optLong("updatedAt", 0L),
                            richHtml = item.optString("richHtml"),
                            tags = item.optString("tags")
                                .split("\u001F")
                                .filter { it.isNotBlank() },
                            imagePaths = runCatching {
                                val raw = item.optString("imagePaths")
                                val list = if (raw.isNotBlank()) {
                                    raw.split("\u001F").filter { it.isNotBlank() }
                                } else {
                                    emptyList()
                                }
                                list.ifEmpty {
                                    listOfNotNull(
                                        item.optString("imagePath").takeIf { it.isNotBlank() },
                                    )
                                }
                            }.getOrDefault(emptyList()),
                            linkedDate = item.optString("linkedDate").takeIf { it.isNotBlank() },
                            linkedTaskId = item.optString("linkedTaskId").takeIf { it.isNotBlank() },
                            pinned = item.optBoolean("pinned", false),
                            deletedAt = item.optLong("deletedAt", 0L).takeIf { it > 0L },
                            folder = item.optString("folder"),
                            locked = item.optBoolean("locked", false),
                            passwordHash = item.optString("passwordHash"),
                            title = item.optString("title"),
                            account = item.optString("account"),
                            password = item.optString("password"),
                        ),
                    )
                }
            }.sortedByDescending { it.updatedAt }.onEach { memo ->
                // 旧版备忘升级为密码本：标题为空时用正文首行兜底，避免记录“消失”。
                if (memo.title.isBlank() && memo.content.isNotBlank()) {
                    memo.title = memo.content.lineSequence().first().take(40)
                }
            }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveMemos(memos: List<MemoItem>) {
        val array = JSONArray()
        memos.forEach { memo ->
            array.put(
                JSONObject().apply {
                    put("id", memo.id)
                    put("content", memo.content)
                    put("createdAt", memo.createdAt)
                    put("updatedAt", memo.updatedAt)
                    put("richHtml", memo.richHtml)
                    put("tags", memo.tags.joinToString("\u001F"))
                    put("imagePaths", memo.imagePaths.joinToString("\u001F"))
                    put("linkedDate", memo.linkedDate.orEmpty())
                    put("linkedTaskId", memo.linkedTaskId.orEmpty())
                    put("pinned", memo.pinned)
                    put("deletedAt", memo.deletedAt ?: 0L)
                    put("folder", memo.folder)
                    put("locked", memo.locked)
                    put("passwordHash", memo.passwordHash)
                    put("title", memo.title)
                    put("account", memo.account)
                    put("password", memo.password)
                },
            )
        }
        preferences.edit { putString(KEY_MEMOS, array.toString()) }
    }

    fun loadSummaries(): MutableList<SummaryItem> {
        val raw = preferences.getString(KEY_SUMMARIES, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        SummaryItem(
                            dateKey = item.getString("dateKey"),
                            content = item.getString("content"),
                            updatedAt = item.optLong("updatedAt", 0L),
                            mood = item.optString("mood").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }.sortedByDescending { it.dateKey }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun findSummary(dateKey: String): SummaryItem? =
        loadSummaries().firstOrNull { it.dateKey == dateKey }

    fun saveSummary(dateKey: String, content: String, mood: String? = null) {
        val summaries = loadSummaries()
        val existing = summaries.firstOrNull { it.dateKey == dateKey }
        if (existing == null) {
            summaries.add(SummaryItem(dateKey, content, System.currentTimeMillis(), mood))
        } else {
            existing.content = content
            existing.updatedAt = System.currentTimeMillis()
            existing.mood = mood
        }
        val array = JSONArray()
        summaries.forEach { summary ->
            array.put(
                JSONObject().apply {
                    put("dateKey", summary.dateKey)
                    put("content", summary.content)
                    put("updatedAt", summary.updatedAt)
                    put("mood", summary.mood.orEmpty())
                },
            )
        }
        preferences.edit { putString(KEY_SUMMARIES, array.toString()) }
    }

    private companion object {
        const val PREFERENCES_NAME = "records"
        const val KEY_MEMOS = "memos"
        const val KEY_SUMMARIES = "summaries"
    }
}
