package com.example.persistence

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlinx.coroutines.coroutineScope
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
 * iOS 表盘蜂窝头像墙（移植自 eltavine/Duck-Detector-Refactoring 的 ContributorWall）：
 * 蜂窝排列 + 双指缩放 + 拖动阻尼 + 边缘气泡压缩 + 惯性滑动 + 边缘 DstIn 淡出。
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
    val decay = rememberSplineBasedDecay<Float>()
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
                .clip(RoundedCornerShape(30.dp))
                .wallEdgeFade()
                .pointerInput(geometry, viewport) {
                    val maximumVelocity = 6000.dp.toPx().let { Velocity(it, it) }
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        // 触点落在蜂窝卡片内时，阻止外层 ViewPager2 抢走手势；
                        // 卡片之外的区域仍可正常左右切页（替代上游的 pagerSwipeExclusion）。
                        hostView.parent?.requestDisallowInterceptTouchEvent(true)
                        val stoppingMotion = motionJob?.isActive == true
                        motionJob?.cancel()
                        if (stoppingMotion) down.consume()

                        val tracker = VelocityTracker()
                        var trackedPosition = Offset.Zero
                        var pointerCount = 1
                        tracker.addPointerInputChange(down)
                        var rawOffset = unresistOffset(
                            offset,
                            geometry.panLimit(available, fitScale * zoom),
                            viewport,
                        )
                        var velocityHandoff: WallVelocityHandoff? = null
                        var releaseTimeMillis = down.uptimeMillis
                        var drag = Offset.Zero
                        var ownsGesture = stoppingMotion

                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pan = event.calculatePan()
                            val pressedCount = event.changes.count { it.pressed }
                            val previousEventTimeMillis = releaseTimeMillis
                            releaseTimeMillis = event.changes.first().uptimeMillis
                            if (pressedCount > 0 && pressedCount != pointerCount) {
                                velocityHandoff = if (pointerCount > 1 && pressedCount == 1) {
                                    val velocity = tracker.calculateVelocity(maximumVelocity)
                                    WallVelocityHandoff(
                                        Offset(velocity.x, velocity.y),
                                        previousEventTimeMillis,
                                    )
                                } else {
                                    null
                                }
                                tracker.resetTracking()
                                trackedPosition = Offset.Zero
                            }
                            if (pressedCount == 1 && pan != Offset.Zero) {
                                velocityHandoff = null
                            }
                            if (pressedCount == 1 || pressedCount == 0 && pointerCount == 1) {
                                val pointer = event.changes.firstOrNull { it.pressed }
                                    ?: event.changes.first { it.previousPressed }
                                tracker.addPointerInputChange(pointer)
                            } else if (pressedCount > 1) {
                                trackedPosition += pan
                                tracker.addPosition(
                                    event.changes.first().uptimeMillis,
                                    trackedPosition,
                                )
                            }
                            pointerCount = pressedCount
                            drag += pan
                            if (pressedCount >= 2 || drag.getDistance() > viewConfiguration.touchSlop) {
                                ownsGesture = true
                            }
                            if (ownsGesture) {
                                val nextZoom =
                                    (zoom * event.calculateZoom()).coerceIn(MinWallZoom, MaxWallZoom)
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

                        hostView.parent?.requestDisallowInterceptTouchEvent(false)
                        if (ownsGesture) {
                            val velocity = tracker.calculateVelocity(maximumVelocity)
                            val releasedVelocity = velocityHandoff?.velocityAtRelease(releaseTimeMillis)
                                ?: Offset(velocity.x, velocity.y)
                            val initialVelocity = releasedVelocity.let {
                                if (it.getDistance() < 50.dp.toPx()) Offset.Zero else it
                            }
                            motionJob = scope.launch {
                                settleContributorWall(
                                    initialOffset = offset,
                                    initialVelocity = initialVelocity,
                                    limit = geometry.panLimit(available, fitScale * zoom),
                                    viewport = viewport,
                                    decay = decay,
                                ) { offset = it }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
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
        }
    }
}

/** 仅跨越紧接着的抬指事件保留速度，停住手指后不再沿用先前惯性。 */
private data class WallVelocityHandoff(val velocity: Offset, val uptimeMillis: Long) {
    fun velocityAtRelease(releaseTimeMillis: Long): Offset? =
        velocity.takeIf { releaseTimeMillis - uptimeMillis in 0L..40L }
}

private suspend fun settleContributorWall(
    initialOffset: Offset,
    initialVelocity: Offset,
    limit: Offset,
    viewport: Size,
    decay: DecayAnimationSpec<Float>,
    onFrame: (Offset) -> Unit,
) = coroutineScope {
    var current = initialOffset
    launch {
        settleAxis(initialOffset.x, initialVelocity.x, limit.x, viewport.width, decay) {
            current = current.copy(x = it)
            onFrame(current)
        }
    }
    launch {
        settleAxis(initialOffset.y, initialVelocity.y, limit.y, viewport.height, decay) {
            current = current.copy(y = it)
            onFrame(current)
        }
    }
}

private suspend fun settleAxis(
    initial: Float,
    velocity: Float,
    bound: Float,
    extent: Float,
    decay: DecayAnimationSpec<Float>,
    onFrame: (Float) -> Unit,
) {
    val rebound = spring<Float>(dampingRatio = 0.85f, stiffness = 220f)
    if (abs(initial) > bound) {
        animate(initial, initial.coerceIn(-bound, bound), animationSpec = rebound) { value, _ ->
            onFrame(value)
        }
        return
    }
    if (velocity == 0f || bound == 0f) return
    val motion = AnimationState(initialValue = initial, initialVelocity = velocity)
    motion.animateDecay(decay) {
        onFrame(resistWallAxis(value, bound, extent))
        if (abs(value) > bound) cancelAnimation()
    }
    if (abs(motion.value) > bound) {
        motion.animateTo(
            targetValue = motion.value.coerceIn(-bound, bound),
            animationSpec = rebound,
            sequentialAnimation = true,
        ) { onFrame(resistWallAxis(value, bound, extent)) }
    }
}

/** 边缘用 DstIn 渐变把头像淡出到透明，透出底层卡片背景（与上游 wallEdgeFade 一致）。 */
private fun Modifier.wallEdgeFade(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val fade = 36.dp.toPx().coerceAtMost(size.minDimension / 4)
            fun stops(fraction: Float) = arrayOf(
                0f to Color.Transparent,
                fraction * 0.4f to Color.Black.copy(alpha = 0.35f),
                fraction to Color.Black,
                1f - fraction to Color.Black,
                1f - fraction * 0.4f to Color.Black.copy(alpha = 0.35f),
                1f to Color.Transparent,
            )
            val horizontal = Brush.horizontalGradient(*stops(fade / size.width))
            val vertical = Brush.verticalGradient(*stops(fade / size.height))
            onDrawWithContent {
                drawContent()
                drawRect(horizontal, blendMode = BlendMode.DstIn)
                drawRect(vertical, blendMode = BlendMode.DstIn)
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

private const val MinWallZoom = 0.6f
private const val MaxWallZoom = 3f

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

/** 拖拽时的边缘阻尼（单轴）。 */
private fun resistWallAxis(value: Float, bound: Float, extent: Float): Float {
    val overflow = abs(value) - bound
    if (overflow <= 0f) return value
    val travel = extent * 0.18f
    return sign(value) * (bound + travel * overflow / (travel + overflow))
}

/** 拖拽时的边缘阻尼。 */
private fun resistOffset(offset: Offset, limit: Offset, viewport: Size): Offset = Offset(
    resistWallAxis(offset.x, limit.x, viewport.width),
    resistWallAxis(offset.y, limit.y, viewport.height),
)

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
