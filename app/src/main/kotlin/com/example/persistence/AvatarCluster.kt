package com.example.persistence

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
    val cardColor = if (dark) Color(0xFF1B1B1E) else Color(0xFFF6F6F8)
    val cardBorder = if (dark) Color(0xFF2C2C2E) else Color(0x0F000000)
    val pillColor = if (dark) Color(0xFF2C2C2E) else Color(0x0F000000)
    val onlineColor = Color(0xFF34C759)
    val offlineColor = Color(0xFFFF9F0A)

    Column(
        modifier = modifier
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
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(30.dp))
                .background(cardColor)
                .border(1.dp, cardBorder, RoundedCornerShape(30.dp)),
        ) {
            ZoomableAvatarCluster(
                state = state,
                onAvatarClick = onAvatarClick,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        BasicText(
            text = "拖动浏览 · 双指缩放 · 点击头像开始对话",
            modifier = Modifier.fillMaxWidth(),
            style = TextStyle(
                color = secondaryColor,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            ),
        )
        Spacer(Modifier.height(22.dp))
    }
}

@Composable
private fun ZoomableAvatarCluster(
    state: AiClusterUiState,
    onAvatarClick: (AiAvatar) -> Unit,
    modifier: Modifier = Modifier,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val oldScale = scale
                    val newScale = (oldScale * zoom).coerceIn(0.8f, 3.5f)
                    val ratio = newScale / oldScale
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val next = offset + pan + (centroid - center) * (1f - ratio)
                    val limitX = size.width * (newScale - 1f) / 2f + size.width * 0.18f
                    val limitY = size.height * (newScale - 1f) / 2f + size.height * 0.18f
                    offset = Offset(
                        next.x.coerceIn(-limitX, limitX),
                        next.y.coerceIn(-limitY, limitY),
                    )
                    scale = newScale
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        ) {
            AvatarClusterLayout(
                state = state,
                avatars = AiAvatarCatalog.all,
                onAvatarClick = onAvatarClick,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun AvatarClusterLayout(
    state: AiClusterUiState,
    avatars: List<AiAvatar>,
    onAvatarClick: (AiAvatar) -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            avatars.forEach { avatar ->
                AvatarBubble(
                    avatar = avatar,
                    selected = avatar.id == state.avatarId,
                    onClick = { onAvatarClick(avatar) },
                )
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val diameter = min(width, height).toFloat()
        val specs = clusterSpecs(avatars.size, diameter)
        val placeables = measurables.mapIndexed { index, measurable ->
            val spec = specs[index]
            val size = spec.size.roundToInt().coerceAtLeast(1)
            measurable.measure(Constraints.fixed(size, size)) to spec
        }
        layout(width, height) {
            placeables.forEach { (placeable, spec) ->
                val cx = width / 2f + cos(spec.angle) * spec.radius
                val cy = height / 2f + sin(spec.angle) * spec.radius
                placeable.place(
                    (cx - placeable.width / 2f).roundToInt(),
                    (cy - placeable.height / 2f).roundToInt(),
                )
            }
        }
    }
}

private data class BubbleSpec(val size: Float, val radius: Float, val angle: Float)

/** 极坐标布局：中心 1 个 + 第一圈 5 个 + 第二圈其余头像。 */
private fun clusterSpecs(count: Int, diameter: Float): List<BubbleSpec> {
    if (count <= 0) return emptyList()
    val specs = MutableList(count) { BubbleSpec(diameter * 0.24f, 0f, 0f) }
    var index = 1
    val ringOneCount = minOf(5, count - index).coerceAtLeast(0)
    if (ringOneCount > 0) {
        val size = diameter * 0.18f
        val radius = diameter * 0.225f
        for (slot in 0 until ringOneCount) {
            val degrees = -90f + slot * 360f / ringOneCount
            specs[index++] = BubbleSpec(size, radius, degrees.toRadians())
        }
    }
    val ringTwoCount = count - index
    if (ringTwoCount > 0) {
        val size = diameter * 0.15f
        val radius = diameter * 0.395f
        val start = -90f + 180f / ringTwoCount
        for (slot in 0 until ringTwoCount) {
            val degrees = start + slot * 360f / ringTwoCount
            specs[index++] = BubbleSpec(size, radius, degrees.toRadians())
        }
    }
    return specs
}

private fun Float.toRadians(): Float = (this * PI / 180.0).toFloat()

@Composable
private fun AvatarBubble(
    avatar: AiAvatar,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(CircleShape)
            .background(Brush.linearGradient(avatar.colors))
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = "${avatar.title}，${avatar.provider.label} ${avatar.model}" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.5f)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.22f), Color.Transparent),
                    ),
                ),
        )
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val baseSize = maxWidth.value
            val fontSize = when {
                avatar.monogram.length <= 1 -> baseSize * 0.40f
                avatar.monogram.length == 2 -> baseSize * 0.28f
                else -> baseSize * 0.22f
            }
            BasicText(
                text = avatar.monogram,
                style = TextStyle(
                    color = Color.White,
                    fontSize = fontSize.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.22f),
                        offset = Offset(0f, 2f),
                        blurRadius = 4f,
                    ),
                ),
                maxLines = 1,
            )
        }
    }
}
