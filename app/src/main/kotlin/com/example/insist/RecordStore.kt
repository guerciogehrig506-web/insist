package com.example.insist

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class MemoItem(
    val id: String,
    var content: String,
    val createdAt: Long,
    var updatedAt: Long,
)

data class SummaryItem(
    val dateKey: String,
    var content: String,
    var updatedAt: Long,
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
                        ),
                    )
                }
            }.sortedByDescending { it.updatedAt }.toMutableList()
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

    fun saveSummary(dateKey: String, content: String) {
        val summaries = loadSummaries()
        val existing = summaries.firstOrNull { it.dateKey == dateKey }
        if (existing == null) {
            summaries.add(SummaryItem(dateKey, content, System.currentTimeMillis()))
        } else {
            existing.content = content
            existing.updatedAt = System.currentTimeMillis()
        }
        val array = JSONArray()
        summaries.forEach { summary ->
            array.put(
                JSONObject().apply {
                    put("dateKey", summary.dateKey)
                    put("content", summary.content)
                    put("updatedAt", summary.updatedAt)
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
