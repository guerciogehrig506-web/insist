package com.example.persistence

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator

/**
 * 顶部卡片的物理按压反馈：
 * 1. 依据触点位置绕卡片中心倾斜，触点一侧向屏幕内下沉；
 * 2. 松手后带回弹的弹簧复位；
 * 3. 按下瞬间在触点处绽放烟花。
 */
object CardTouchEffect {

    private const val MAX_TILT_DEG = 7f

    @SuppressLint("ClickableViewAccessibility")
    fun attach(card: View, fireworks: FireworksView) {
        card.cameraDistance = 12000f * card.resources.displayMetrics.density
        var resetAnimator: ValueAnimator? = null

        fun springBack() {
            resetAnimator?.cancel()
            val startX = card.rotationX
            val startY = card.rotationY
            resetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 420L
                interpolator = OvershootInterpolator(1.6f)
                addUpdateListener {
                    val progress = it.animatedValue as Float
                    card.rotationX = startX * (1f - progress)
                    card.rotationY = startY * (1f - progress)
                }
                start()
            }
        }

        card.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resetAnimator?.cancel()
                    applyTilt(view, event)
                    fireworks.burst(event.x, event.y)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    applyTilt(view, event)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.performClick()
                    springBack()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    springBack()
                    true
                }
                else -> false
            }
        }
    }

    private fun applyTilt(view: View, event: MotionEvent) {
        if (view.width == 0 || view.height == 0) return
        val normalizedX = (event.x / view.width * 2f - 1f).coerceIn(-1f, 1f)
        val normalizedY = (event.y / view.height * 2f - 1f).coerceIn(-1f, 1f)
        // 触点一侧向屏幕内旋转（下沉），符合按压的物理直觉
        view.rotationY = normalizedX * MAX_TILT_DEG
        view.rotationX = -normalizedY * MAX_TILT_DEG
    }
}
