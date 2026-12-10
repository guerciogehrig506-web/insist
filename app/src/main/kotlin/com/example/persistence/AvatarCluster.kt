package com.example.persistence

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tanh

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
    var zoom by rememberSaveable { mutableFloatStateOf(1.5f) }
    var offset by rememberSaveable(stateSaver = OffsetSaver) { mutableStateOf(Offset.Zero) }
    var motionJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val avatars = AiAvatarCatalog.all
    val avatarSize = 56.dp
    val gap = 6.dp
    val geometry = remember(avatars.size, density) {
        with(density) { calculateWallGeometry(avatars.size, avatarSize.toPx(), gap.toPx()) }
    }

    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        val viewport = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
        val inset = with(density) { 8.dp.toPx() }
        val available = Size(
            (viewport.width - inset * 2f).coerceAtLeast(1f),
            (viewport.height - inset * 2f).coerceAtLeast(1f),
        )
        val fitScale = geometry.fitScale(available)
        val center = Offset(viewport.width / 2f, viewport.height / 2f)

        LaunchedEffect(geometry, viewport) {
            motionJob?.cancel()
            offset = constrainOffset(offset, geometry.panLimit(available, fitScale * zoom))
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(geometry, viewport) {
                    val maxVelocity = Velocity(6000.dp.toPx(), 6000.dp.toPx())
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        val stoppingMotion = motionJob?.isActive == true
                        motionJob?.cancel()
                        if (stoppingMotion) down.consume()

                        val tracker = VelocityTracker()
                        tracker.addPointerInputChange(down)
                        var rawOffset = unresistOffset(
                            offset,
                            geometry.panLimit(available, fitScale * zoom),
                            viewport,
                        )
                        var drag = Offset.Zero
                        var ownsGesture = stoppingMotion

                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pan = event.calculatePan()
                            val pressedCount = event.changes.count { it.pressed }

                            if (pressedCount == 1 && pan != Offset.Zero) {
                                val pointer = event.changes.firstOrNull { it.pressed }
                                    ?: event.changes.first { it.previousPressed }
                                tracker.addPointerInputChange(pointer)
                            }
                            drag += pan

                            if (pressedCount >= 2 || drag.getDistance() > viewConfiguration.touchSlop) {
                                ownsGesture = true
                            }

                            if (ownsGesture) {
                                val nextZoom = (zoom * event.calculateZoom()).coerceIn(0.75f, 3f)
                                val centroid = event.calculateCentroid(useCurrent = false)
                                if (centroid != Offset.Unspecified) {
                                    rawOffset = zoomAround(
                                        rawOffset,
                                        centroid - center,
                                        pan,
                                        nextZoom / zoom,
                                    )
                                }
                                zoom = nextZoom
                                offset = resistOffset(
                                    rawOffset,
                                    geometry.panLimit(available, fitScale * zoom),
                                    viewport,
                                )
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })

                        if (ownsGesture) {
                            val velocity = tracker.calculateVelocity(maxVelocity)
                            val stopThreshold = 80.dp.toPx()
                            val initialVelocity = Offset(velocity.x, velocity.y).let {
                                if (it.getDistance() < stopThreshold) Offset.Zero else it
                            }
                            motionJob = scope.launch {
                                var currentOffset = offset
                                val limit = geometry.panLimit(available, fitScale * zoom)
                                var currentVelocity = initialVelocity
                                while (currentVelocity.getDistance() > 12f) {
                                    currentVelocity *= 0.95f
                                    currentOffset += currentVelocity * 0.016f
                                    offset = constrainOffset(currentOffset, limit)
                                    delay(16)
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            avatars.forEachIndexed { index, avatar ->
                key(avatar.id) {
                    AvatarBubble(
                        avatar = avatar,
                        selected = avatar.id == state.avatarId,
                        onClick = { onAvatarClick(avatar) },
                        modifier = Modifier
                            .size(avatarSize)
                            .graphicsLayer {
                                val scale = fitScale * zoom
                                val bubble = wallBubbleTransform(
                                    geometry.centers[index] * scale + offset,
                                    viewport,
                                )
                                scaleX = scale * bubble.scale
                                scaleY = scaleX
                                translationX = bubble.position.x
                                translationY = bubble.position.y
                            },
                    )
                }
            }
        }
    }
}

private val OffsetSaver = listSaver<Offset, Float>(
    save = { listOf(it.x, it.y) },
    restore = { Offset(it[0], it[1]) },
)

private data class WallGeometry(val centers: List<Offset>, val contentSize: Size) {
    fun fitScale(viewport: Size): Float =
        min(viewport.width / contentSize.width, viewport.height / contentSize.height)
            .coerceAtMost(1f)

    fun panLimit(viewport: Size, scale: Float): Offset = Offset(
        max(0f, (contentSize.width * scale - viewport.width) / 2f),
        max(0f, (contentSize.height * scale - viewport.height) / 2f),
    )
}

/** 六边形（蜂窝状）排列：按距离中心排序，头像越多越向外扩散。 */
private fun calculateWallGeometry(count: Int, avatarSize: Float, gap: Float): WallGeometry {
    if (count <= 0) return WallGeometry(emptyList(), Size(avatarSize, avatarSize))
    var radius = 0
    while (1 + 3 * radius * (radius + 1) < count) radius++
    val spacing = avatarSize + gap

    val pairs = buildList {
        for (r in -radius..radius) {
            for (q in -radius..radius) {
                if (abs(q + r) <= radius && (r > 0 || r == 0 && q > 0)) {
                    val point = Offset((q + r / 2f) * spacing, r * spacing * sqrt(3f) / 2f)
                    add((q * q + q * r + r * r) to point)
                }
            }
        }
    }.sortedWith(compareBy<Pair<Int, Offset>> { it.first }.thenBy { atan2(it.second.y, it.second.x) })

    val centers = (listOf(Offset.Zero) + pairs.flatMap { listOf(it.second, -it.second) }).take(count)
    val minX = centers.minOf { it.x }
    val maxX = centers.maxOf { it.x }
    val minY = centers.minOf { it.y }
    val maxY = centers.maxOf { it.y }

    return WallGeometry(
        centers = centers,
        contentSize = Size(
            max(abs(minX), abs(maxX)) * 2f + avatarSize,
            max(abs(minY), abs(maxY)) * 2f + avatarSize,
        ),
    )
}

private fun zoomAround(offset: Offset, centroid: Offset, pan: Offset, ratio: Float): Offset =
    (offset - centroid) * ratio + centroid + pan

private fun constrainOffset(offset: Offset, limit: Offset): Offset = Offset(
    if (limit.x == 0f) 0f else offset.x.coerceIn(-limit.x, limit.x),
    if (limit.y == 0f) 0f else offset.y.coerceIn(-limit.y, limit.y),
)

private fun resistOffset(offset: Offset, limit: Offset, viewport: Size): Offset {
    fun resistAxis(value: Float, bound: Float, extent: Float): Float {
        val overflow = abs(value) - bound
        if (overflow <= 0f) return value
        val travel = extent * 0.18f
        return sign(value) * (bound + travel * overflow / (travel + overflow))
    }
    return Offset(
        resistAxis(offset.x, limit.x, viewport.width),
        resistAxis(offset.y, limit.y, viewport.height),
    )
}

private fun unresistOffset(offset: Offset, limit: Offset, viewport: Size): Offset {
    fun restore(value: Float, bound: Float, extent: Float): Float {
        val overflow = abs(value) - bound
        if (overflow <= 0f) return value
        val travel = extent * 0.18f
        val visibleOverflow = overflow.coerceAtMost(travel * 0.999f)
        return sign(value) * (bound + travel * visibleOverflow / (travel - visibleOverflow))
    }
    return Offset(
        restore(offset.x, limit.x, viewport.width),
        restore(offset.y, limit.y, viewport.height),
    )
}

/** 靠近边缘的头像缩小并向内压缩，形成“气泡/鱼眼”式的表盘观感。 */
private data class WallBubbleTransform(val position: Offset, val scale: Float)

private fun wallBubbleTransform(position: Offset, viewport: Size): WallBubbleTransform {
    val distance = max(
        abs(position.x) / (viewport.width / 2f),
        abs(position.y) / (viewport.height / 2f),
    )
    if (distance <= 0.3f) return WallBubbleTransform(position, 1f)

    val edgeDistance = distance - 0.3f
    val curve = tanh(edgeDistance / 0.42f)
    val compressedDistance = 0.3f + 0.35f * edgeDistance + 0.65f * 0.42f * curve
    val scale = 0.35f + 0.65f * (1f - curve * curve)
    return WallBubbleTransform(position * (compressedDistance / distance), scale)
}

@Composable
private fun AvatarBubble(
    avatar: AiAvatar,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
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
