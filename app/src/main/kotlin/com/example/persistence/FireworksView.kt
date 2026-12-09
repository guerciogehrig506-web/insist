package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 轻量烟花粒子层：在指定位置绽放一圈带重力与阻尼的火花，并伴随扩散光环。
 * 本身不响应触摸，仅负责绘制。
 */
class FireworksView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val color: Int,
        val radius: Float,
        val life: Float,
        var age: Float = 0f,
    )

    private class Burst(
        val originX: Float,
        val originY: Float,
        val particles: MutableList<Particle>,
        var age: Float = 0f,
    )

    private val bursts = mutableListOf<Burst>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private var animator: ValueAnimator? = null
    private var lastFrameMs = 0L

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    fun burst(x: Float, y: Float) {
        val particles = MutableList(PARTICLE_COUNT) {
            val angle = Random.nextFloat() * (Math.PI * 2).toFloat()
            val speed = (MIN_SPEED + Random.nextFloat() * (MAX_SPEED - MIN_SPEED)) * density
            Particle(
                x = x,
                y = y,
                vx = cos(angle) * speed,
                vy = sin(angle) * speed,
                color = COLORS[Random.nextInt(COLORS.size)],
                radius = (2.2f + Random.nextFloat() * 2.2f) * density,
                life = 0.55f + Random.nextFloat() * 0.35f,
            )
        }
        bursts.add(Burst(x, y, particles))
        ensureAnimator()
    }

    private fun ensureAnimator() {
        if (animator?.isRunning == true) return
        lastFrameMs = SystemClock.elapsedRealtime()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 60_000L
            interpolator = LinearInterpolator()
            addUpdateListener { tick() }
            start()
        }
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val dt = (now - lastFrameMs).coerceAtMost(50L) / 1000f
        lastFrameMs = now
        val gravity = 1500f * density
        val iterator = bursts.iterator()
        while (iterator.hasNext()) {
            val burst = iterator.next()
            burst.age += dt
            val particleIterator = burst.particles.iterator()
            while (particleIterator.hasNext()) {
                val particle = particleIterator.next()
                particle.age += dt
                if (particle.age >= particle.life) {
                    particleIterator.remove()
                    continue
                }
                particle.vy += gravity * dt
                particle.x += particle.vx * dt
                particle.y += particle.vy * dt
                particle.vx *= DRAG
                particle.vy *= DRAG
            }
            if (burst.particles.isEmpty() && burst.age >= RING_LIFE) iterator.remove()
        }
        invalidate()
        if (bursts.isEmpty()) {
            animator?.cancel()
            animator = null
        }
    }

    /**
     * 覆盖层不参与父布局 wrap_content 的高度计算：
     * 非精确测量时高度记为 0，避免把卡片撑满整个视口；
     * 父布局尺寸确定后会以 EXACTLY 重新测量，此时再铺满卡片。
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            0
        }
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        bursts.forEach { burst ->
            if (burst.age < RING_LIFE) {
                val progress = burst.age / RING_LIFE
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f * density * (1f - progress)
                paint.color = 0xFFFFFFFF.toInt()
                paint.alpha = ((1f - progress) * 120).toInt()
                canvas.drawCircle(
                    burst.originX,
                    burst.originY,
                    130f * density * progress,
                    paint,
                )
            }
            burst.particles.forEach { particle ->
                val lifeLeft = 1f - particle.age / particle.life
                paint.style = Paint.Style.FILL
                paint.color = particle.color
                paint.alpha = (lifeLeft * 255).toInt().coerceIn(0, 255)
                canvas.drawCircle(
                    particle.x,
                    particle.y,
                    particle.radius * (0.5f + 0.5f * lifeLeft),
                    paint,
                )
            }
        }
        paint.style = Paint.Style.FILL
        paint.alpha = 255
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        bursts.clear()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val PARTICLE_COUNT = 26
        const val MIN_SPEED = 260f
        const val MAX_SPEED = 760f
        const val RING_LIFE = 0.4f
        const val DRAG = 0.985f
        val COLORS = intArrayOf(
            0xFFFFFFFF.toInt(),
            0xFFFFD54F.toInt(),
            0xFFFF8A65.toInt(),
            0xFF4FC3F7.toInt(),
            0xFFF48FB1.toInt(),
        )
    }
}
