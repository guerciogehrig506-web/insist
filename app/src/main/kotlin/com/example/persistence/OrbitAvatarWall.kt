package com.example.persistence

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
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

/** 头像墙中的一个入口，点击后由 AI 页决定进入哪个模型/场景。 */
internal data class WallUser(
    val id: String,
    val name: String,
    val avatar: AiAvatar,
)

/**
 * 来自开源 OrbitAvatarWall 的完整实现：
 * 蜂窝排列 + 双指缩放 + 拖动阻尼 + 边缘气泡压缩 + 惯性滑动。
 */
@Composable
internal fun OrbitAvatarWall(
    users: List<WallUser>,
    modifier: Modifier = Modifier,
    onUserClick: (WallUser) -> Unit,
) {
    var zoom by rememberSaveable { mutableFloatStateOf(1.5f) }
    var offset by rememberSaveable(stateSaver = OffsetSaver) { mutableStateOf(Offset.Zero) }
    var motionJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val hostView = LocalView.current

    val avatarSize = 56.dp
    val gap = 6.dp

    val geometry = remember(users.size, density) {
        with(density) { calculateWallGeometry(users.size, avatarSize.toPx(), gap.toPx()) }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val canvasHeight = maxWidth.coerceAtMost(380.dp)
        val viewport = with(density) { Size(maxWidth.toPx(), canvasHeight.toPx()) }
        val inset = with(density) { 8.dp.toPx() }
        val available = Size(viewport.width - inset * 2, viewport.height - inset * 2)
        val fitScale = geometry.fitScale(available)
        val center = Offset(viewport.width / 2, viewport.height / 2)

        LaunchedEffect(geometry, viewport) {
            motionJob?.cancel()
            offset = constrainOffset(offset, geometry.panLimit(available, fitScale * zoom))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(canvasHeight)
                .clip(MaterialTheme.shapes.extraLarge)
                .pointerInput(geometry, viewport) {
                    val maxVelocity = 6000.dp.toPx().let { Velocity(it, it) }
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        // 触点落在蜂窝卡片内时，阻止外层 ViewPager2 抢走手势；
                        // 卡片之外的区域仍可正常左右切页。
                        hostView.parent?.requestDisallowInterceptTouchEvent(true)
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
                        var ownsGesture = false
                        var latest: PointerEvent

                        // 在 Initial 阶段先于头像子节点处理事件：只有位移超过
                        // touchSlop 后才由头像墙接管并消费，未拖动时点击照常生效。
                        do {
                            latest = awaitPointerEvent(PointerEventPass.Initial)
                            val pan = latest.calculatePan()
                            val pressedCount = latest.changes.count { it.pressed }

                            if (pressedCount == 1 && pan != Offset.Zero) {
                                latest.changes.firstOrNull { it.pressed }
                                    ?.let { pointer -> tracker.addPointerInputChange(pointer) }
                            }
                            if (!ownsGesture) {
                                drag += pan
                                if (pressedCount >= 2 || drag.getDistance() > slop) {
                                    ownsGesture = true
                                }
                            }

                            if (ownsGesture) {
                                val nextZoom = (zoom * latest.calculateZoom()).coerceIn(0.6f, 3f)
                                val centroid = latest.calculateCentroid(useCurrent = false)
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
                                latest.changes.forEach { it.consume() }
                            }
                        } while (latest.changes.any { it.pressed })

                        hostView.parent?.requestDisallowInterceptTouchEvent(false)
                        if (!ownsGesture) return@awaitEachGesture
                        val velocity = tracker.calculateVelocity(maxVelocity)
                        val initialVelocity = Offset(velocity.x, velocity.y).let {
                            if (it.getDistance() < 50.dp.toPx()) Offset.Zero else it
                        }
                        motionJob = scope.launch {
                            var currentOffset = offset
                            var currentVel = initialVelocity
                            val limit = geometry.panLimit(available, fitScale * zoom)
                            while (currentVel.getDistance() > 10f) {
                                currentVel *= 0.95f
                                currentOffset = constrainOffset(
                                    currentOffset + currentVel * 0.016f,
                                    limit,
                                )
                                offset = currentOffset
                                delay(16)
                            }
                            // 惯性结束后平滑收回边界内，避免卡片停在越界的阻尼位置
                            val snapped = constrainOffset(offset, limit)
                            if (offset != snapped) {
                                val start = offset
                                val steps = 10
                                for (step in 1..steps) {
                                    offset = lerp(start, snapped, step / steps.toFloat())
                                    delay(14)
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 边缘渐变，保持与源码一致的径向柔化
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                            ),
                            radius = viewport.width * 0.7f,
                        ),
                    ),
            )

            users.forEachIndexed { index, user ->
                key(user.id) {
                    AvatarItem(
                        user = user,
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
                                alpha = wallEdgeAlpha(bubble.position, viewport)
                            }
                            .clip(CircleShape)
                            .semantics {
                                contentDescription = buildString {
                                    append(user.name)
                                    user.avatar.provider?.let { append("，${it.label}") }
                                    if (user.avatar.model.isNotBlank()) {
                                        append(' ').append(user.avatar.model)
                                    }
                                }
                            }
                            .clickable { onUserClick(user) },
                    )
                }
            }

            // 叠在最上层的白色边缘虚化：强度已调低，靠近边缘时轻微淡出即可
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.radialGradient(
                            colorStops = arrayOf(
                                0f to Color.Transparent,
                                0.68f to Color.Transparent,
                                0.86f to MaterialTheme.colorScheme.surface.copy(alpha = 0.16f),
                                0.96f to MaterialTheme.colorScheme.surface.copy(alpha = 0.42f),
                                1f to MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            ),
                            radius = min(viewport.width, viewport.height) * 0.46f,
                        ),
                    ),
            )
        }
    }
}

/** 优先使用服务商高清矢量图标；暂无图标的入口保留渐变字母占位。 */
@Composable
private fun AvatarItem(user: WallUser, modifier: Modifier = Modifier) {
    val iconRes = user.avatar.iconRes
    Box(
        modifier = modifier
            .background(
                if (iconRes != null) Color.White else MaterialTheme.colorScheme.surfaceVariant,
            )
            .clip(CircleShape)
            .then(
                if (iconRes != null) {
                    Modifier.border(1.dp, Color(0x14000000), CircleShape)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (iconRes != null) {
            Image(
                painter = painterResource(iconRes),
                contentDescription = user.name,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(13.dp),
                contentScale = ContentScale.Fit,
                colorFilter = ColorFilter.tint(user.avatar.colors.first()),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(user.avatar.colors)),
            )
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val baseSize = maxWidth.value
                val fontSize = when {
                    user.avatar.monogram.length <= 1 -> baseSize * 0.40f
                    user.avatar.monogram.length == 2 -> baseSize * 0.28f
                    else -> baseSize * 0.22f
                }
                BasicText(
                    text = user.avatar.monogram,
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

/** 六边形（蜂窝状）数学排列算法。 */
private fun calculateWallGeometry(count: Int, avatarSize: Float, gap: Float): WallGeometry {
    if (count == 0) return WallGeometry(emptyList(), Size(avatarSize, avatarSize))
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

/** 围绕中心缩放。 */
private fun zoomAround(offset: Offset, centroid: Offset, pan: Offset, ratio: Float): Offset =
    (offset - centroid) * ratio + centroid + pan

/** 边界限制。 */
private fun constrainOffset(offset: Offset, limit: Offset): Offset = Offset(
    if (limit.x == 0f) 0f else offset.x.coerceIn(-limit.x, limit.x),
    if (limit.y == 0f) 0f else offset.y.coerceIn(-limit.y, limit.y),
)

/** 拖拽时的边缘阻尼。 */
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

/** 边缘“鱼眼/气泡”压缩算法。 */
private data class WallBubbleTransform(val position: Offset, val scale: Float)

private fun wallBubbleTransform(position: Offset, viewport: Size): WallBubbleTransform {
    val distance = max(
        abs(position.x) / (viewport.width / 2),
        abs(position.y) / (viewport.height / 2),
    )
    if (distance <= 0.3f) return WallBubbleTransform(position, 1f)

    val edgeDistance = distance - 0.3f
    val curve = tanh(edgeDistance / 0.42f)
    val compressedDistance = 0.3f + 0.35f * edgeDistance + 0.65f * 0.42f * curve
    val scale = 0.35f + 0.65f * (1f - curve * curve)
    return WallBubbleTransform(position * (compressedDistance / distance), scale)
}

/** 越靠近画布边缘，头像透明度越低，配合上层白色渐变形成虚化。 */
private fun wallEdgeAlpha(position: Offset, viewport: Size): Float {
    val distance = max(
        abs(position.x) / (viewport.width / 2),
        abs(position.y) / (viewport.height / 2),
    )
    val edge = ((distance - 0.55f) / 0.45f).coerceIn(0f, 1f)
    return 1f - 0.42f * edge
}
