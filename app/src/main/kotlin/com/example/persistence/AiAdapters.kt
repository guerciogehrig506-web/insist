package com.example.persistence

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.persistence.databinding.ViewAiMessageBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.linkify.LinkifyPlugin
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class AiMessageAction {
    COPY,
    COPY_CODE,
    SHARE,
    RETRY,
    DELETE,
    TO_MEMO,
    PREVIEW,
}

internal class AiMessageAdapter(
    context: Context,
    private val onAction: (AiChatMessage, AiMessageAction) -> Unit,
) : RecyclerView.Adapter<AiMessageAdapter.Holder>() {
    private val markwon: Markwon = Markwon.builder(context)
        .usePlugin(TablePlugin.create(context))
        .usePlugin(LinkifyPlugin.create())
        .build()
    private var items = listOf<AiChatMessage>()
    private var scene = AiScene.FREE

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = items[position].id.hashCode().toLong()

    override fun getItemCount(): Int = items.size

    fun submit(messages: List<AiChatMessage>, conversationScene: AiScene) {
        val sameRows = items.map { it.id } == messages.map { it.id } && scene == conversationScene
        val previous = items
        items = messages
        scene = conversationScene
        if (sameRows) {
            messages.indices.forEach { index ->
                if (previous[index] != messages[index]) notifyItemChanged(index)
            }
        } else {
            notifyDataSetChanged()
        }
    }

    fun update(message: AiChatMessage) {
        val index = items.indexOfFirst { it.id == message.id }
        if (index >= 0) {
            items = items.toMutableList().apply { this[index] = message }
            notifyItemChanged(index)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ViewAiMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    inner class Holder(private val binding: ViewAiMessageBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(message: AiChatMessage) {
            val isUser = message.role == "user"
            val context = binding.root.context
            val columnParams = binding.messageColumn.layoutParams as FrameLayout.LayoutParams
            columnParams.gravity = if (isUser) Gravity.END else Gravity.START
            binding.messageColumn.layoutParams = columnParams
            binding.messageText.setBackgroundResource(
                if (isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_ai,
            )
            binding.messageText.setTextColor(
                MaterialColors.getColor(
                    binding.messageText,
                    if (isUser) com.google.android.material.R.attr.colorOnPrimaryContainer
                    else com.google.android.material.R.attr.colorOnSurface,
                ),
            )
            val visibleText = message.content.ifBlank {
                if (message.status == AiMessageStatus.GENERATING) "正在思考…" else ""
            }
            if (isUser) binding.messageText.setText(visibleText)
            else markwon.setMarkdown(binding.messageText, visibleText)
            binding.messageText.contentDescription = (if (isUser) "我：" else "AI：") + visibleText

            val status = when (message.status) {
                AiMessageStatus.SENDING -> "发送中…"
                AiMessageStatus.GENERATING -> "正在生成 ▍"
                AiMessageStatus.FAILED -> "失败：${message.error.ifBlank { "请重试" }}"
                AiMessageStatus.STOPPED -> "已停止 · ${message.error.ifBlank { "内容已保留" }}"
                AiMessageStatus.DONE -> ""
            }
            binding.statusText.text = status
            binding.statusText.visibility = if (status.isEmpty()) View.GONE else View.VISIBLE
            if (message.status == AiMessageStatus.FAILED) {
                binding.statusText.setTextColor(
                    MaterialColors.getColor(
                        binding.statusText,
                        androidx.appcompat.R.attr.colorError,
                    ),
                )
            } else {
                binding.statusText.setTextColor(
                    MaterialColors.getColor(
                        binding.statusText,
                        com.google.android.material.R.attr.colorOnSurfaceVariant,
                    ),
                )
            }

            binding.actionContainer.removeAllViews()
            val actions = mutableListOf<AiMessageAction>()
            if (message.content.isNotBlank()) actions += AiMessageAction.COPY
            if (!isUser && containsCodeBlock(message.content)) actions += AiMessageAction.COPY_CODE
            if (message.content.isNotBlank()) actions += AiMessageAction.SHARE
            if (message.status == AiMessageStatus.FAILED ||
                message.status == AiMessageStatus.STOPPED
            ) actions += AiMessageAction.RETRY
            if (!isUser && message.content.isNotBlank()) actions += AiMessageAction.TO_MEMO
            if (!isUser && message.content.isNotBlank() &&
                message.status != AiMessageStatus.GENERATING &&
                scene in setOf(
                    AiScene.TODAY_PLAN,
                    AiScene.TASK_BREAKDOWN,
                    AiScene.MEMO_POLISH,
                    AiScene.REVIEW,
                    AiScene.WEEKLY_REPORT,
                )
            ) actions += AiMessageAction.PREVIEW
            actions += AiMessageAction.DELETE
            actions.forEach { action ->
                binding.actionContainer.addView(actionButton(context, action, message))
            }
            binding.actionScroll.visibility = if (actions.isEmpty()) View.GONE else View.VISIBLE
        }

        private fun actionButton(
            context: Context,
            action: AiMessageAction,
            message: AiChatMessage,
        ): View {
            val label = when (action) {
                AiMessageAction.COPY -> "复制"
                AiMessageAction.COPY_CODE -> "复制代码"
                AiMessageAction.SHARE -> "分享"
                AiMessageAction.RETRY -> "重试"
                AiMessageAction.DELETE -> "删除"
                AiMessageAction.TO_MEMO -> "转备忘"
                AiMessageAction.PREVIEW -> when (scene) {
                    AiScene.TODAY_PLAN, AiScene.TASK_BREAKDOWN -> "预览导入"
                    AiScene.MEMO_POLISH -> "原文 / 结果"
                    AiScene.REVIEW, AiScene.WEEKLY_REPORT -> "编辑保存"
                    AiScene.FREE -> "预览"
                }
            }
            return MaterialButton(
                context,
                null,
                androidx.appcompat.R.attr.borderlessButtonStyle,
            ).apply {
                text = label
                contentDescription = "${label}这条${if (message.role == "user") "用户" else "AI"}消息"
                minWidth = 0
                minHeight = 48
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                val horizontalPadding = (12 * resources.displayMetrics.density).toInt()
                setPadding(horizontalPadding, 0, horizontalPadding, 0)
                setOnClickListener { onAction(message, action) }
            }
        }

        private fun containsCodeBlock(content: String): Boolean = content.contains("```")
    }
}

internal class AiConversationAdapter(
    private val onOpen: (AiConversation) -> Unit,
    private val onManage: (AiConversation, View) -> Unit,
) : RecyclerView.Adapter<AiConversationAdapter.Holder>() {
    private var items = listOf<AiConversation>()

    fun submit(conversations: List<AiConversation>) {
        items = conversations
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(4), dp(12))
            setBackgroundResource(R.drawable.bg_ai_card)
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, dp(5), 0, dp(5)) }
            minimumHeight = dp(82)
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val summary = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), dp(8), 0)
        }
        val time = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(4), 0, 0)
        }
        texts.addView(title)
        texts.addView(summary)
        texts.addView(time)
        val manage = MaterialButton(
            context,
            null,
            androidx.appcompat.R.attr.borderlessButtonStyle,
        ).apply {
            text = "管理"
            contentDescription = "管理会话"
            minWidth = dp(64)
            minHeight = dp(48)
        }
        root.addView(texts)
        root.addView(manage)
        return Holder(root, title, summary, time, manage)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val conversation = items[position]
        holder.title.text = (if (conversation.pinned) "置顶 · " else "") + conversation.title
        val last = conversation.messages.lastOrNull()
        holder.summary.text = last?.content?.takeIf { it.isNotBlank() }
            ?: last?.error?.takeIf { it.isNotBlank() }
            ?: "暂无消息，点击继续${AiScenario.title(conversation.scene)}"
        holder.time.text = "${AiScenario.title(conversation.scene)} · " +
            SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())
                .format(Date(conversation.updatedAt))
        holder.root.contentDescription = holder.title.text.toString() + "。" +
            holder.summary.text.toString() + "。" + holder.time.text.toString()
        holder.root.setOnClickListener { onOpen(conversation) }
        holder.manage.setOnClickListener { onManage(conversation, holder.manage) }
    }

    override fun getItemCount(): Int = items.size

    internal class Holder(
        val root: LinearLayout,
        val title: TextView,
        val summary: TextView,
        val time: TextView,
        val manage: MaterialButton,
    ) : RecyclerView.ViewHolder(root)
}

internal fun extractCodeBlocks(content: String): String {
    val regex = Regex("```[^\\n`]*\\n?([\\s\\S]*?)```")
    return regex.findAll(content).map { it.groupValues[1].trim() }
        .filter { it.isNotEmpty() }.joinToString("\n\n")
}
