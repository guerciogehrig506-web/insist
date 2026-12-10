package com.example.persistence

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.matchParentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 从 Activity 主题取出的颜色，让 Compose 集群与原生主题保持一致。 */
data class ClusterColors(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val background: Color,
    val outlineVariant: Color,
    val isDark: Boolean,
)

internal fun clusterColorsFrom(context: Context): ClusterColors {
    fun themeColor(attr: Int, fallback: Int): Int =
        MaterialColors.getColor(context, attr, fallback)

    val isDark =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    return ClusterColors(
        primary = Color(themeColor(MaterialR.attr.colorPrimary, 0xFF6750A4.toInt())),
        onPrimary = Color(themeColor(MaterialR.attr.colorOnPrimary, 0xFFFFFFFF.toInt())),
        primaryContainer = Color(
            themeColor(MaterialR.attr.colorPrimaryContainer, 0xFFEADDFF.toInt()),
        ),
        onPrimaryContainer = Color(
            themeColor(MaterialR.attr.colorOnPrimaryContainer, 0xFF21005D.toInt()),
        ),
        surface = Color(themeColor(MaterialR.attr.colorSurface, 0xFFFFFBFE.toInt())),
        onSurface = Color(themeColor(MaterialR.attr.colorOnSurface, 0xFF1C1B1F.toInt())),
        surfaceVariant = Color(themeColor(MaterialR.attr.colorSurfaceVariant, 0xFFE7E0EC.toInt())),
        onSurfaceVariant = Color(
            themeColor(MaterialR.attr.colorOnSurfaceVariant, 0xFF49454F.toInt()),
        ),
        background = Color(themeColor(MaterialR.attr.colorSurface, 0xFFFFFBFE.toInt())),
        outlineVariant = Color(
            themeColor(MaterialR.attr.colorOutlineVariant, 0xFFCAC4D0.toInt()),
        ),
        isDark = isDark,
    )
}

@Composable
internal fun AiClusterTheme(colors: ClusterColors, content: @Composable () -> Unit) {
    val scheme: ColorScheme = if (colors.isDark) {
        androidx.compose.material3.darkColorScheme(
            primary = colors.primary,
            onPrimary = colors.onPrimary,
            primaryContainer = colors.primaryContainer,
            onPrimaryContainer = colors.onPrimaryContainer,
            surface = colors.surface,
            onSurface = colors.onSurface,
            surfaceVariant = colors.surfaceVariant,
            onSurfaceVariant = colors.onSurfaceVariant,
            background = colors.background,
            onBackground = colors.onSurface,
            outlineVariant = colors.outlineVariant,
        )
    } else {
        androidx.compose.material3.lightColorScheme(
            primary = colors.primary,
            onPrimary = colors.onPrimary,
            primaryContainer = colors.primaryContainer,
            onPrimaryContainer = colors.onPrimaryContainer,
            surface = colors.surface,
            onSurface = colors.onSurface,
            surfaceVariant = colors.surfaceVariant,
            onSurfaceVariant = colors.onSurfaceVariant,
            background = colors.background,
            onBackground = colors.onSurface,
            outlineVariant = colors.outlineVariant,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

private const val MIN_SCALE = 0.55f
private const val MAX_SCALE = 3.6f

/**
 * iOS Watch 表盘风格头像集群：
 * Layout 按黄金角极坐标排布头像；pointerInput 支持双指缩放与单指拖动；点击头像选择模型。
 */
@Composable
internal fun AiModelClusterScreen(
    avatars: List<AiModelAvatar>,
    selectedId: String?,
    statusText: String,
    onSelect: (AiModelAvatar) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val selectedAvatar = remember(avatars, selectedId) {
        avatars.firstOrNull { it.id == selectedId }
    }

    val avatarSize = 52.dp
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val topPadding = if (isLandscape) 8.dp else 24.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.surface, colors.background))),
    ) {
        // 顶栏：标题 / 状态 / 设置入口
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = topPadding, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI 模型",
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = statusText,
                    fontSize = 12.sp,
                    color = colors.primary,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    drawCircle(color = colors.onSurfaceVariant, style = Stroke(width = 2.dp.toPx()))
                    drawCircle(color = colors.onSurfaceVariant, radius = 4.dp.toPx())
                }
            }
        }

        // 集群可视区域
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 8.dp),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(240.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            listOf(colors.primary.copy(alpha = 0.06f), Color.Transparent),
                        ),
                    ),
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val old = scale
                            val new = (old * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                            scale = new
                            // 以手势中心为锚点缩放，保持视觉稳定
                            offset = Offset(
                                centroid.x - (centroid.x - offset.x) * new / old,
                                centroid.y - (centroid.y - offset.y) * new / old,
                            )
                            offset += pan
                        }
                    },
            ) {
                PolarAvatarCluster(
                    avatars = avatars,
                    selectedId = selectedId,
                    avatarSize = avatarSize,
                    primaryColor = colors.primary,
                    onSurfaceVariant = colors.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                    onClick = { onSelect(it) },
                )
            }
        }

        // 底部提示
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            selectedAvatar?.let {
                Text(
                    text = "当前模型：${it.label}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(2.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HintChip("拖动浏览", colors)
                Spacer(Modifier.width(8.dp))
                HintChip("双指缩放", colors)
                Spacer(Modifier.width(8.dp))
                HintChip("点击开始", colors)
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.surfaceVariant.copy(alpha = 0.6f))
                        .clickable {
                            scale = 1f
                            offset = Offset.Zero
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("重置", fontSize = 12.sp, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun HintChip(text: String, colors: ColorScheme) {
    Surface(shape = RoundedCornerShape(50), color = colors.surfaceVariant.copy(alpha = 0.6f)) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** 极坐标（黄金角螺旋）布局，把头像密集排布成表盘集群。 */
@Composable
private fun PolarAvatarCluster(
    avatars: List<AiModelAvatar>,
    selectedId: String?,
    avatarSize: Dp,
    primaryColor: Color,
    onSurfaceVariant: Color,
    modifier: Modifier = Modifier,
    onClick: (AiModelAvatar) -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            avatars.forEach { avatar ->
                AvatarNode(
                    avatar = avatar,
                    selected = selectedId == avatar.id,
                    size = avatarSize,
                    primaryColor = primaryColor,
                    onSurfaceVariant = onSurfaceVariant,
                    onClick = { onClick(avatar) },
                )
            }
        },
    ) { measurables, constraints ->
        val itemWidth = avatarSize.roundToPx()
        val itemHeight = (avatarSize + 16.dp).roundToPx()
        val placeables = measurables.map {
            it.measure(
                androidx.compose.ui.layout.Constraints.fixed(itemWidth, itemHeight),
            )
        }
        val cx = constraints.maxWidth / 2f
        val cy = constraints.maxHeight / 2f
        val step = avatarSize.toPx() * 0.82f
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { i, placeable ->
                val angle = Math.toRadians(137.508 * i)
                val radius = step * sqrt(i.toDouble())
                val x = (cx + radius * cos(angle)).toInt() - placeable.width / 2
                val y = (cy + radius * sin(angle)).toInt() - placeable.height / 2
                placeable.placeRelative(x, y)
            }
        }
    }
}

@Composable
private fun AvatarNode(
    avatar: AiModelAvatar,
    selected: Boolean,
    size: Dp,
    primaryColor: Color,
    onSurfaceVariant: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(avatar.color),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = avatar.emoji,
                fontSize = (size.value * 0.45f).sp,
                color = Color.White,
            )
            if (selected) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    drawCircle(
                        color = primaryColor,
                        radius = this.size.minDimension / 2f - 1.dp.toPx(),
                        style = Stroke(width = 3.dp.toPx()),
                    )
                }
            }
        }
        Text(
            text = avatar.label,
            fontSize = 10.sp,
            color = onSurfaceVariant,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(size),
        )
    }
}
