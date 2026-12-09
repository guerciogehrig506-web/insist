package com.example.persistence

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class MemoDraft(
    val content: String,
    val richHtml: String,
    val tagsText: String,
    val folder: String,
    val imagePaths: List<String>,
    val linkedDate: String?,
    val linkedTaskId: String?,
    val locked: Boolean,
    val passwordHash: String,
    val selectionStart: Int,
    val selectionEnd: Int,
    val scrollY: Int,
    val updatedAt: Long,
)

class MemoDraftStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(memoId: String?): MemoDraft? {
        val raw = preferences.getString(draftKey(memoId), null) ?: return null
        return runCatching {
            val item = JSONObject(raw)
            val images = mutableListOf<String>()
            val imageArray = item.optJSONArray("imagePaths") ?: JSONArray()
            for (index in 0 until imageArray.length()) {
                imageArray.optString(index).takeIf { it.isNotBlank() }?.let(images::add)
            }
            MemoDraft(
                content = item.optString("content"),
                richHtml = item.optString("richHtml"),
                tagsText = item.optString("tagsText"),
                folder = item.optString("folder"),
                imagePaths = images,
                linkedDate = item.optString("linkedDate").takeIf { it.isNotBlank() },
                linkedTaskId = item.optString("linkedTaskId").takeIf { it.isNotBlank() },
                locked = item.optBoolean("locked", false),
                passwordHash = item.optString("passwordHash"),
                selectionStart = item.optInt("selectionStart", -1),
                selectionEnd = item.optInt("selectionEnd", -1),
                scrollY = item.optInt("scrollY", 0).coerceAtLeast(0),
                updatedAt = item.optLong("updatedAt", 0L),
            )
        }.getOrNull()
    }

    fun save(memoId: String?, draft: MemoDraft): Boolean = runCatching {
        val item = JSONObject().apply {
            put("content", draft.content)
            put("richHtml", draft.richHtml)
            put("tagsText", draft.tagsText)
            put("folder", draft.folder)
            put("imagePaths", JSONArray().apply { draft.imagePaths.forEach { put(it) } })
            put("linkedDate", draft.linkedDate.orEmpty())
            put("linkedTaskId", draft.linkedTaskId.orEmpty())
            put("locked", draft.locked)
            put("passwordHash", draft.passwordHash)
            put("selectionStart", draft.selectionStart)
            put("selectionEnd", draft.selectionEnd)
            put("scrollY", draft.scrollY)
            put("updatedAt", draft.updatedAt)
        }
        preferences.edit().putString(draftKey(memoId), item.toString()).commit()
    }.getOrDefault(false)

    fun clear(memoId: String?) {
        preferences.edit().remove(draftKey(memoId)).commit()
    }

    private fun draftKey(memoId: String?): String = "draft_${memoId ?: NEW_MEMO_KEY}"

    private companion object {
        const val PREFERENCES_NAME = "memo_editor_drafts"
        const val NEW_MEMO_KEY = "new"
    }
}
