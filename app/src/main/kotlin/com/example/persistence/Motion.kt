package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import java.util.WeakHashMap

/**
 * 全 App 动效 Token。
 *
 * 把时长与缓动集中到一处，翻页、分段切换、卡片入场、数字滚动等场景节奏一致，
 * 整体观感更「成套」而不是各写各的。同时提供「系统关闭动画」检测：当用户在
 * 无障碍设置里把动画缩放调成 0 时，装饰性动效应直接跳过，只保留必要反馈。
 */
object Motion {
    /** 轻量反馈：按压、颜色过渡 */
    const val FAST = 140L

    /** 常规过渡：淡入淡出、位移动画 */
    const val BASE = 220L

    /** 较大的层级变化：分段指示器滑动、回弹 */
    const val SLOW = 320L

    /** 入场编排（淡入 + 上移）的总时长 */
    const val ENTRANCE = 420L

    /** 标准缓动：起步快、收尾稳，适合绝大多数「进入」类动画 */
    val Standard: Interpolator = DecelerateInterpolator()

    /** 回弹缓动：用于指示器、缩放收尾，多一点弹性但不夸张 */
    val Spring: Interpolator = OvershootInterpolator(1.15f)

    /** 系统「动画时长缩放」为 0 时，视为用户要求减少动画。 */
    fun reducedMotion(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        return scale == 0f
    }
}

/**
 * 列表入场编排：只对「本轮新出现」的条目播放淡入 + 上移。
 *
 * 容器里的行需要把稳定 id 写进 `tag`，这样重复刷新（勾选、搜索）时已存在的行不会重播，
 * 只有真正新增的行才会有入场动作。
 */
fun ViewGroup.playListEntrance(
    seenIds: MutableSet<String>,
    stepMs: Long = 55L,
    maxSteps: Int = 8,
) {
    if (Motion.reducedMotion(context)) return
    val offset = 8f * resources.displayMetrics.density
    var order = 0
    for (i in 0 until childCount) {
        val row = getChildAt(i)
        val id = row.tag as? String ?: continue
        if (!seenIds.add(id)) continue
        row.animate().cancel()
        row.alpha = 0f
        row.translationY = offset
        row.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(order.coerceAtMost(maxSteps - 1) * stepMs)
            .setDuration(Motion.ENTRANCE)
            .setInterpolator(Motion.Standard)
            .start()
        order++
    }
}

/** 单个卡片的入场：淡入 + 8dp 上移，[delayMs] 用于错峰编排。 */
fun View.playEntranceAnim(delayMs: Long = 0L) {
    if (Motion.reducedMotion(context)) return
    val offset = 8f * resources.displayMetrics.density
    animate().cancel()
    alpha = 0f
    translationY = offset
    animate()
        .alpha(1f)
        .translationY(0f)
        .setStartDelay(delayMs)
        .setDuration(Motion.ENTRANCE)
        .setInterpolator(Motion.Standard)
        .start()
}

private val numberAnimators = WeakHashMap<TextView, ValueAnimator>()

/**
 * 数字滚动：从当前文本里的数字过渡到 [target]，变化过程中保持等宽排版。
 * 用于完成度、统计数量一类会跳变的位置。
 */
fun TextView.rollNumberTo(target: Int, suffix: String = "", durationMs: Long = 420L) {
    val from = text.toString().filter { it.isDigit() }.toIntOrNull() ?: 0
    numberAnimators[this]?.cancel()
    if (Motion.reducedMotion(context) || from == target) {
        text = "$target$suffix"
        return
    }
    val animator = ValueAnimator.ofInt(from, target).apply {
        duration = durationMs
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { text = "${it.animatedValue}$suffix" }
    }
    numberAnimators[this] = animator
    animator.start()
}

/** 轻柔呼吸：用于「生成中」这类持续状态的提示，结束时调用 [stopSoftPulse]。 */
fun View.startSoftPulse() {
    if (Motion.reducedMotion(context)) return
    animate().cancel()
    animate()
        .alpha(0.55f)
        .setDuration(900L)
        .setInterpolator(Motion.Standard)
        .withEndAction {
            animate()
                .alpha(1f)
                .setDuration(900L)
                .withEndAction { startSoftPulse() }
                .start()
        }
        .start()
}

fun View.stopSoftPulse() {
    animate().cancel()
    alpha = 1f
}
