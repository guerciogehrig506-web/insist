package com.example.persistence

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** 清单（购物清单）中的一项：标题 + 勾选状态，勾选后用于划线与动画展示。 */
data class ChecklistItem(
    val id: String,
    var title: String,
    var checked: Boolean,
    val createdAt: Long,
)

/**
 * 清单数据存储：保存在应用私有 SharedPreferences 中，
 * 与密码本、日历数据互不影响，卸载或清除数据时一并移除。
 */
class ChecklistStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun loadChecklists(): MutableList<ChecklistItem> {
        val raw = preferences.getString(KEY_CHECKLISTS, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        ChecklistItem(
                            id = item.getString("id"),
                            title = item.optString("title"),
                            checked = item.optBoolean("checked", false),
                            createdAt = item.optLong("createdAt", 0L),
                        ),
                    )
                }
            }.filter { it.title.isNotBlank() }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveChecklists(items: List<ChecklistItem>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("checked", item.checked)
                    put("createdAt", item.createdAt)
                },
            )
        }
        preferences.edit { putString(KEY_CHECKLISTS, array.toString()) }
    }

    private companion object {
        const val PREFERENCES_NAME = "checklist_records"
        const val KEY_CHECKLISTS = "checklists"
    }
}
