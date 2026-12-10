package com.example.persistence

import androidx.compose.ui.graphics.Color

/**
 * 头像集群中的一个 AI 模型入口。
 * 每个头像对应一个真实可用的 (服务商, 模型) 组合；点击即选中并打开对话。
 */
data class AiModelAvatar(
    val id: String,
    val label: String,
    val provider: AiProvider,
    val model: String,
    val color: Color,
    val emoji: String,
    val isCustom: Boolean = false,
) {
    companion object {
        val entries: List<AiModelAvatar> = listOf(
            AiModelAvatar(
                id = "deepseek-chat",
                label = "DeepSeek Chat",
                provider = AiProvider.DEEPSEEK,
                model = "deepseek-chat",
                color = Color(0xFF2DB55D),
                emoji = "💬",
            ),
            AiModelAvatar(
                id = "deepseek-reasoner",
                label = "DeepSeek R1",
                provider = AiProvider.DEEPSEEK,
                model = "deepseek-reasoner",
                color = Color(0xFF4F46E5),
                emoji = "🧠",
            ),
            AiModelAvatar(
                id = "gpt-4o-mini",
                label = "GPT-4o mini",
                provider = AiProvider.OPENAI,
                model = "gpt-4o-mini",
                color = Color(0xFF10A37F),
                emoji = "⚡",
            ),
            AiModelAvatar(
                id = "gpt-4o",
                label = "GPT-4o",
                provider = AiProvider.OPENAI,
                model = "gpt-4o",
                color = Color(0xFF2563EB),
                emoji = "🤖",
            ),
            AiModelAvatar(
                id = "gpt-4.1",
                label = "GPT-4.1",
                provider = AiProvider.OPENAI,
                model = "gpt-4.1",
                color = Color(0xFF7C3AED),
                emoji = "✨",
            ),
            AiModelAvatar(
                id = "gpt-4.1-mini",
                label = "GPT-4.1 mini",
                provider = AiProvider.OPENAI,
                model = "gpt-4.1-mini",
                color = Color(0xFF0EA5E9),
                emoji = "🌱",
            ),
            AiModelAvatar(
                id = "gpt-4.1-nano",
                label = "GPT-4.1 nano",
                provider = AiProvider.OPENAI,
                model = "gpt-4.1-nano",
                color = Color(0xFF14B8A6),
                emoji = "🍃",
            ),
            AiModelAvatar(
                id = "gpt-4-turbo",
                label = "GPT-4 turbo",
                provider = AiProvider.OPENAI,
                model = "gpt-4-turbo",
                color = Color(0xFFF59E0B),
                emoji = "🌟",
            ),
            AiModelAvatar(
                id = "gpt-3.5-turbo",
                label = "GPT-3.5 turbo",
                provider = AiProvider.OPENAI,
                model = "gpt-3.5-turbo",
                color = Color(0xFFEF4444),
                emoji = "🚀",
            ),
            AiModelAvatar(
                id = "o3-mini",
                label = "o3 mini",
                provider = AiProvider.OPENAI,
                model = "o3-mini",
                color = Color(0xFFEC4899),
                emoji = "🔮",
            ),
            AiModelAvatar(
                id = "custom",
                label = "自定义模型",
                provider = AiProvider.DEEPSEEK,
                model = "",
                color = Color(0xFF64748B),
                emoji = "➕",
                isCustom = true,
            ),
        )

        /** 根据当前选中的服务商与模型找到对应头像（用于高亮）。 */
        fun match(provider: AiProvider, model: String): AiModelAvatar? =
            entries.firstOrNull { !it.isCustom && it.provider == provider && it.model == model }
    }
}
