package com.example.persistence

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 头像集群中的一个 AI 入口：头像负责选模型，点击后创建对应场景的会话。 */
internal data class AiAvatar(
    val id: String,
    val title: String,
    val subtitle: String,
    val provider: AiProvider,
    val model: String,
    val scene: AiScene,
    val monogram: String,
    val colors: List<Color>,
    val isProviderEntry: Boolean = false,
    val iconRes: Int? = null,
)

internal data class AiClusterUiState(
    val provider: AiProvider,
    val model: String,
    val hasKey: Boolean,
    val avatarId: String,
)

internal object AiAvatarCatalog {
    val all: List<AiAvatar> = listOf(
        AiAvatar(
            id = "provider-deepseek",
            title = "DeepSeek",
            subtitle = "点击开始对话 · deepseek-chat",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-chat",
            scene = AiScene.FREE,
            monogram = "DS",
            colors = listOf(Color(0xFF2F80ED), Color(0xFF56CCF2)),
            isProviderEntry = true,
            iconRes = R.drawable.ic_ai_deepseek,
        ),
        AiAvatar(
            id = "provider-chatgpt",
            title = "ChatGPT",
            subtitle = "点击开始对话 · gpt-4o-mini",
            provider = AiProvider.OPENAI,
            model = "gpt-4o-mini",
            scene = AiScene.FREE,
            monogram = "GPT",
            colors = listOf(Color(0xFF10A37F), Color(0xFF34D399)),
            isProviderEntry = true,
            iconRes = R.drawable.ic_ai_openai,
        ),
        AiAvatar(
            id = "provider-kimi",
            title = "Kimi",
            subtitle = "点击开始对话 · moonshot-v1-8k",
            provider = AiProvider.KIMI,
            model = "moonshot-v1-8k",
            scene = AiScene.FREE,
            monogram = "KIMI",
            colors = listOf(Color(0xFF1E3A8A), Color(0xFF06B6D4)),
            isProviderEntry = true,
            iconRes = R.drawable.ic_ai_kimi,
        ),
        AiAvatar(
            id = "provider-gemini",
            title = "Gemini",
            subtitle = "点击开始对话 · gemini-2.0-flash",
            provider = AiProvider.GEMINI,
            model = "gemini-2.0-flash",
            scene = AiScene.FREE,
            monogram = "GEM",
            colors = listOf(Color(0xFF4285F4), Color(0xFFA142F4)),
            isProviderEntry = true,
            iconRes = R.drawable.ic_ai_gemini,
        ),
        AiAvatar(
            id = "provider-glm",
            title = "GLM",
            subtitle = "点击开始对话 · glm-4-flash",
            provider = AiProvider.GLM,
            model = "glm-4-flash",
            scene = AiScene.FREE,
            monogram = "GLM",
            colors = listOf(Color(0xFF0EA5E9), Color(0xFF1E40AF)),
            isProviderEntry = true,
        ),
        AiAvatar(
            id = "provider-qwen",
            title = "Qwen",
            subtitle = "点击开始对话 · qwen-plus",
            provider = AiProvider.QWEN,
            model = "qwen-plus",
            scene = AiScene.FREE,
            monogram = "QWEN",
            colors = listOf(Color(0xFF8B5CF6), Color(0xFFEC4899)),
            isProviderEntry = true,
            iconRes = R.drawable.ic_ai_qwen,
        ),
        AiAvatar(
            id = "provider-minimax",
            title = "MiniMax",
            subtitle = "点击开始对话 · abab6.5s-chat",
            provider = AiProvider.MINIMAX,
            model = "abab6.5s-chat",
            scene = AiScene.FREE,
            monogram = "MM",
            colors = listOf(Color(0xFFFF8A3D), Color(0xFFE11D48)),
            isProviderEntry = true,
            iconRes = R.drawable.ic_ai_minimax,
        ),
        AiAvatar(
            id = "provider-grok",
            title = "Grok",
            subtitle = "点击开始对话 · grok-2-latest",
            provider = AiProvider.GROK,
            model = "grok-2-latest",
            scene = AiScene.FREE,
            monogram = "GROK",
            colors = listOf(Color(0xFF52525B), Color(0xFF18181B)),
            isProviderEntry = true,
        ),
        AiAvatar(
            id = "ds-chat",
            title = "DeepSeek 对话",
            subtitle = "自由问答，不附带本地数据",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-chat",
            scene = AiScene.FREE,
            monogram = "DS",
            colors = listOf(Color(0xFFFF6E9C), Color(0xFF8A5CFF)),
        ),
        AiAvatar(
            id = "ds-reasoner",
            title = "DeepSeek 深度思考",
            subtitle = "推理型模型，适合复杂问题",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-reasoner",
            scene = AiScene.FREE,
            monogram = "R1",
            colors = listOf(Color(0xFF4F7CFF), Color(0xFF8E5BFF)),
        ),
        AiAvatar(
            id = "ds-plan",
            title = "今日规划",
            subtitle = "按优先级安排可执行的一天",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-chat",
            scene = AiScene.TODAY_PLAN,
            monogram = "今",
            colors = listOf(Color(0xFFFFA24C), Color(0xFFFF5E7E)),
        ),
        AiAvatar(
            id = "ds-breakdown",
            title = "任务拆解",
            subtitle = "拆成 2–8 个可执行子任务",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-chat",
            scene = AiScene.TASK_BREAKDOWN,
            monogram = "拆",
            colors = listOf(Color(0xFF2BD9C5), Color(0xFF1E88E5)),
        ),
        AiAvatar(
            id = "ds-polish",
            title = "备忘润色",
            subtitle = "润色、缩写或整理清单",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-chat",
            scene = AiScene.MEMO_POLISH,
            monogram = "润",
            colors = listOf(Color(0xFFC471ED), Color(0xFFF64F8D)),
        ),
        AiAvatar(
            id = "ds-review",
            title = "每日复盘",
            subtitle = "基于真实记录整理收获",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-chat",
            scene = AiScene.REVIEW,
            monogram = "复",
            colors = listOf(Color(0xFF5AC8FA), Color(0xFF4A6CF7)),
        ),
        AiAvatar(
            id = "ds-weekly",
            title = "周报草稿",
            subtitle = "汇总本周进展与下周计划",
            provider = AiProvider.DEEPSEEK,
            model = "deepseek-chat",
            scene = AiScene.WEEKLY_REPORT,
            monogram = "报",
            colors = listOf(Color(0xFF34C759), Color(0xFF0FA3A3)),
        ),
        AiAvatar(
            id = "gpt-mini-chat",
            title = "GPT-4o mini",
            subtitle = "快速响应的日常助手",
            provider = AiProvider.OPENAI,
            model = "gpt-4o-mini",
            scene = AiScene.FREE,
            monogram = "4o",
            colors = listOf(Color(0xFF6EE7B7), Color(0xFF059669)),
        ),
        AiAvatar(
            id = "gpt-4o-chat",
            title = "GPT-4o",
            subtitle = "更强的通用对话模型",
            provider = AiProvider.OPENAI,
            model = "gpt-4o",
            scene = AiScene.FREE,
            monogram = "G4",
            colors = listOf(Color(0xFF60A5FA), Color(0xFF3730A3)),
        ),
        AiAvatar(
            id = "gpt-41-chat",
            title = "GPT-4.1 mini",
            subtitle = "轻量且均衡的新模型",
            provider = AiProvider.OPENAI,
            model = "gpt-4.1-mini",
            scene = AiScene.FREE,
            monogram = "41",
            colors = listOf(Color(0xFFFFB86B), Color(0xFFEF4444)),
        ),
        AiAvatar(
            id = "gpt-plan",
            title = "GPT 今日规划",
            subtitle = "用 GPT 生成今日计划",
            provider = AiProvider.OPENAI,
            model = "gpt-4o-mini",
            scene = AiScene.TODAY_PLAN,
            monogram = "G今",
            colors = listOf(Color(0xFFA3E635), Color(0xFF16A34A)),
        ),
        AiAvatar(
            id = "gpt-breakdown",
            title = "GPT 任务拆解",
            subtitle = "用 GPT 拆解复杂任务",
            provider = AiProvider.OPENAI,
            model = "gpt-4o",
            scene = AiScene.TASK_BREAKDOWN,
            monogram = "G拆",
            colors = listOf(Color(0xFFE879F9), Color(0xFF7C3AED)),
        ),
    )
}

@Composable
internal fun AvatarClusterHome(
    state: AiClusterUiState,
    onAvatarClick: (AiAvatar) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val titleColor = if (dark) Color(0xFFF2F2F7) else Color(0xFF1C1C1E)
    val secondaryColor = if (dark) Color(0xFF9A9AA3) else Color(0xFF6E6E73)
    val cardColor = Color.White
    val cardBorder = Color(0x14000000)
    val pillColor = if (dark) Color(0xFF2C2C2E) else Color(0x0F000000)
    val onlineColor = Color(0xFF34C759)
    val offlineColor = Color(0xFFFF9F0A)
    val wallUsers = remember {
        AiAvatarCatalog.all.map { avatar ->
            WallUser(id = avatar.id, name = avatar.title, avatar = avatar)
        }
    }
    val quickAvatars = remember {
        listOf("ds-plan", "ds-breakdown", "ds-polish").mapNotNull { id ->
            AiAvatarCatalog.all.firstOrNull { it.id == id }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val showQuickActions = maxHeight >= 560.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BasicText(
                        text = "AI 助手",
                        style = TextStyle(
                            color = titleColor,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (state.hasKey) onlineColor else offlineColor),
                        )
                        Spacer(Modifier.width(6.dp))
                        BasicText(
                            text = if (state.hasKey) {
                                "${state.provider.label} · ${state.model}"
                            } else {
                                "未配置 ${state.provider.label} Key"
                            },
                            style = TextStyle(color = secondaryColor, fontSize = 12.sp),
                            maxLines = 1,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(50))
                        .background(pillColor)
                        .clickable(onClick = onSettings)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .semantics { contentDescription = "AI 设置" },
                ) {
                    BasicText(
                        text = "设置",
                        style = TextStyle(
                            color = titleColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val side = minOf(maxWidth, maxHeight).coerceAtMost(380.dp)
                Box(
                    modifier = Modifier
                        .size(side)
                        .clip(RoundedCornerShape(30.dp))
                        .background(cardColor)
                        .border(1.dp, cardBorder, RoundedCornerShape(30.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    MaterialTheme(
                        colorScheme = if (dark) {
                            darkColorScheme(surface = Color.White, surfaceVariant = pillColor)
                        } else {
                            lightColorScheme(surface = Color.White, surfaceVariant = pillColor)
                        },
                    ) {
                        OrbitAvatarWall(
                            users = wallUsers,
                            onUserClick = { onAvatarClick(it.avatar) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(12.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.78f))
                            .border(1.dp, Color(0x12000000), RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        BasicText(
                            text = "拖动浏览 · 双指缩放 · 点击对话",
                            style = TextStyle(color = Color(0xFF6E6E73), fontSize = 11.sp),
                            maxLines = 1,
                        )
                    }
                }
            }
            if (showQuickActions) {
                Spacer(Modifier.height(18.dp))
                BasicText(
                    text = "快捷入口",
                    style = TextStyle(
                        color = titleColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    quickAvatars.forEach { avatar ->
                        QuickSceneChip(
                            avatar = avatar,
                            dark = dark,
                            onClick = { onAvatarClick(avatar) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
        }
    }
}

@Composable
private fun QuickSceneChip(
    avatar: AiAvatar,
    dark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labelColor = if (dark) Color(0xFFF2F2F7) else Color(0xFF1C1C1E)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (dark) Color(0xFF1B1B1E) else Color.White)
            .border(
                1.dp,
                if (dark) Color(0xFF2C2C2E) else Color(0x0F000000),
                RoundedCornerShape(18.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(avatar.colors)),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = avatar.monogram,
                style = TextStyle(
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(6.dp))
        BasicText(
            text = avatar.title,
            style = TextStyle(
                color = labelColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
        )
    }
}

