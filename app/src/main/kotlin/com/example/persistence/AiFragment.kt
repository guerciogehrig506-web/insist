package com.example.persistence

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.DialogApiKeyBinding
import com.example.persistence.databinding.FragmentAiBinding
import com.example.persistence.databinding.ViewAiMessageBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class AiMessage(val role: String, var content: String)

/** 内存内保存的对话，切换 tab 后仍可继续。 */
internal object AiChatHistory {
    val messages = mutableListOf<AiMessage>()
    var greeted = false
}

class AiFragment : Fragment() {

    private var _binding: FragmentAiBinding? = null
    private val binding get() = _binding!!

    private val preferences by lazy {
        requireContext().getSharedPreferences(AI_PREFERENCES, Context.MODE_PRIVATE)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAiBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.apiKeyButton.setOnClickListener { showApiKeyDialog() }
        binding.sendButton.setOnClickListener { sendMessage() }
        binding.messageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage()
                true
            } else {
                false
            }
        }

        AiChatHistory.messages.forEach { renderBubble(it) }
        if (!AiChatHistory.greeted) {
            AiChatHistory.greeted = true
            appendMessage("assistant", getString(R.string.ai_greeting))
        }
        scrollToBottom()
    }

    private fun sendMessage() {
        val text = binding.messageInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val apiKey = preferences.getString(KEY_API_KEY, null)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            AppAlert.show(binding.root, R.string.ai_api_key_missing)
            showApiKeyDialog()
            return
        }

        binding.messageInput.setText("")
        appendMessage("user", text)
        val placeholder = AiMessage("assistant", getString(R.string.ai_thinking))
        AiChatHistory.messages += placeholder
        val bubble = renderBubble(placeholder)
        setSending(true)
        scrollToBottom()

        Thread {
            val result = runCatching { requestCompletion(apiKey) }
            binding.root.post {
                if (_binding == null) return@post
                setSending(false)
                placeholder.content = result.getOrElse { error ->
                    getString(R.string.ai_error, error.message ?: "")
                }
                bubble.messageText.text = placeholder.content
                scrollToBottom()
            }
        }.start()
    }

    private fun setSending(sending: Boolean) {
        binding.sendButton.isEnabled = !sending
        binding.messageInput.isEnabled = !sending
        binding.sendButton.alpha = if (sending) 0.5f else 1f
    }

    private fun appendMessage(role: String, content: String): AiMessage {
        val message = AiMessage(role, content)
        AiChatHistory.messages += message
        renderBubble(message)
        return message
    }

    private fun renderBubble(message: AiMessage): ViewAiMessageBinding {
        val item = ViewAiMessageBinding.inflate(
            layoutInflater,
            binding.chatContainer,
            false,
        )
        val isUser = message.role == "user"
        item.messageText.text = message.content
        item.messageText.setBackgroundResource(
            if (isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_ai,
        )
        item.messageText.setTextColor(
            MaterialColors.getColor(
                item.messageText,
                if (isUser) {
                    com.google.android.material.R.attr.colorOnPrimaryContainer
                } else {
                    com.google.android.material.R.attr.colorOnSurface
                },
            ),
        )
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = if (isUser) Gravity.END else Gravity.START
        }
        item.messageText.layoutParams = params
        binding.chatContainer.addView(item.root)
        return item
    }

    private fun scrollToBottom() {
        binding.chatScroll.post {
            if (_binding != null) binding.chatScroll.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun requestCompletion(apiKey: String): String {
        val payload = JSONObject().apply {
            put("model", MODEL)
            put("stream", false)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                    AiChatHistory.messages.forEach { message ->
                        if (message.content.isNotBlank()) {
                            put(
                                JSONObject()
                                    .put("role", message.role)
                                    .put("content", message.content),
                            )
                        }
                    }
                },
            )
        }

        val connection = URL(API_URL).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer $apiKey")

            connection.outputStream.use { output ->
                output.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val detail = runCatching {
                    JSONObject(body).getJSONObject("error").getString("message")
                }.getOrNull()
                throw IllegalStateException(detail ?: "HTTP $code")
            }

            return JSONObject(body)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        } finally {
            connection.disconnect()
        }
    }

    private fun showApiKeyDialog() {
        val dialogBinding = DialogApiKeyBinding.inflate(layoutInflater)
        dialogBinding.apiKeyInput.setText(preferences.getString(KEY_API_KEY, "").orEmpty())
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ai_api_key_title)
            .setView(dialogBinding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val key = dialogBinding.apiKeyInput.text?.toString()?.trim().orEmpty()
                preferences.edit { putString(KEY_API_KEY, key) }
                AppAlert.show(binding.root, R.string.ai_api_key_saved)
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val AI_PREFERENCES = "ai_settings"
        const val KEY_API_KEY = "api_key"
        const val API_URL = "https://api.deepseek.com/chat/completions"
        const val MODEL = "deepseek-chat"
        const val SYSTEM_PROMPT =
            "你是 insist 应用里的 AI 助手，风格简洁、真诚、务实，回答使用简体中文。"
    }
}
