// From Uiverse.io by SelfMadeSystem - https://uiverse.io/SelfMadeSystem/pretty-treefrog-77
// MIT License, Copyright (c) SelfMadeSystem (SelfMadeSystem)
package com.example.persistence

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.min

/**
 * Uiverse「You.com Animated」loader 的 Android 实现，字形替换为 LOVE。
 *
 * 上游用 SVG 描边 + `stroke-dasharray` / `stroke-dashoffset` / `transform: rotate`
 * 组合出字母依次绘制与旋转的循环动画；这里改用 [Path] + [DashPathEffect]
 * 与逐帧旋转还原同样的节奏，画布固定在 264 × 64 的设计坐标系里再整体缩放。
 */
class YouComLoaderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val startNanos = System.nanoTime()
    private var animating = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val lPath = Path().apply {
        moveTo(10f, 5f)
        lineTo(10f, 57f)
        lineTo(54f, 57f)
    }

    private val oPath = Path().apply {
        addCircle(32f, 32f, 27f, Path.Direction.CW)
    }

    private val vPath = Path().apply {
        moveTo(6f, 6f)
        lineTo(32f, 58f)
        lineTo(58f, 6f)
    }

    private val ePath = Path().apply {
        moveTo(54f, 6f)
        lineTo(12f, 6f)
        lineTo(12f, 58f)
        lineTo(54f, 58f)
        moveTo(12f, 31f)
        lineTo(46f, 31f)
    }

    // 上游 pathLength="360"，因此各字形都按自身长度归一化后再套用相同的 dash 节奏
    private val lDashScale = measureLength(lPath) / PATH_LENGTH
    private val oDashScale = measureLength(oPath) / PATH_LENGTH
    private val vDashScale = measureLength(vPath) / PATH_LENGTH
    private val eDashScale = measureLength(ePath) / PATH_LENGTH

    private val lShader: Shader = LinearGradient(
        0f, 62f, 0f, 2f,
        intArrayOf(0xFF973BED.toInt(), 0xFF007CFF.toInt()),
        null,
        Shader.TileMode.CLAMP,
    )
    private val oShader: Shader = LinearGradient(
        0f, 0f, 0f, 64f,
        intArrayOf(0xFFFFC800.toInt(), 0xFFFF00FF.toInt()),
        null,
        Shader.TileMode.CLAMP,
    )
    private val vShader: Shader = LinearGradient(
        0f, 2f, 0f, 62f,
        intArrayOf(0xFF00E0ED.toInt(), 0xFF00DA72.toInt()),
        null,
        Shader.TileMode.CLAMP,
    )

    private val rotationMatrix = Matrix()
    private val rotatedPath = Path()
    private val dashArray = FloatArray(4)

    fun start() {
        if (animating) return
        animating = true
        postInvalidateOnAnimation()
    }

    fun stop() {
        animating = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val desiredWidth = (CONTENT_WIDTH * density).toInt()
        val desiredHeight = (CONTENT_HEIGHT * density).toInt()
        setMeasuredDimension(
            View.resolveSize(desiredWidth, widthMeasureSpec),
            View.resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width / CONTENT_WIDTH, height / CONTENT_HEIGHT)
        if (scale <= 0f) return

        val elapsed = (System.nanoTime() - startNanos) / 1_000_000_000f
        val dashCycle = (elapsed % DASH_DURATION) / DASH_DURATION
        updateDashArray(dashCycle)
        val dashOffset = DASH_OFFSET_FROM + (DASH_OFFSET_TO - DASH_OFFSET_FROM) * dashCycle
        val spin = spinDegrees((elapsed % SPIN_DURATION) / SPIN_DURATION)

        canvas.save()
        canvas.translate((width - CONTENT_WIDTH * scale) * 0.5f, (height - CONTENT_HEIGHT * scale) * 0.5f)
        canvas.scale(scale, scale)

        drawGlyph(canvas, lPath, lDashScale, STROKE_GLYPH, lShader, 0f, dashOffset, 0f)
        drawGlyph(canvas, oPath, oDashScale, STROKE_O, oShader, 64f, dashOffset, spin)
        drawGlyph(canvas, vPath, vDashScale, STROKE_GLYPH, vShader, 136f, dashOffset, 0f)
        drawGlyph(canvas, ePath, eDashScale, STROKE_GLYPH, lShader, 200f, dashOffset, 0f)

        canvas.restore()
        if (animating) postInvalidateOnAnimation()
    }

    private fun drawGlyph(
        canvas: Canvas,
        path: Path,
        dashScale: Float,
        strokeWidth: Float,
        shader: Shader,
        offsetX: Float,
        dashOffset: Float,
        rotation: Float,
    ) {
        canvas.save()
        canvas.translate(offsetX, 0f)
        paint.strokeWidth = strokeWidth
        paint.shader = shader
        paint.pathEffect = DashPathEffect(
            floatArrayOf(
                dashArray[0] * dashScale,
                dashArray[1] * dashScale,
                dashArray[2] * dashScale,
                dashArray[3] * dashScale,
            ),
            dashOffset * dashScale,
        )
        if (rotation != 0f) {
            rotationMatrix.setRotate(rotation, 32f, 32f)
            rotatedPath.reset()
            path.transform(rotationMatrix, rotatedPath)
            canvas.drawPath(rotatedPath, paint)
        } else {
            canvas.drawPath(path, paint)
        }
        canvas.restore()
    }

    private fun updateDashArray(cycle: Float) {
        val from: FloatArray
        val to: FloatArray
        val fraction: Float
        if (cycle < 0.5f) {
            from = DASH_START
            to = DASH_MIDDLE
            fraction = EASE_IN_OUT.getInterpolation(cycle * 2f)
        } else {
            from = DASH_MIDDLE
            to = DASH_END
            fraction = EASE_IN_OUT.getInterpolation((cycle - 0.5f) * 2f)
        }
        for (index in dashArray.indices) {
            dashArray[index] = from[index] + (to[index] - from[index]) * fraction
        }
    }

    private fun spinDegrees(progress: Float): Float {
        var index = 0
        for (i in 1 until SPIN_TIMES.size) {
            if (progress >= SPIN_TIMES[i]) index = i
        }
        if (index >= SPIN_TIMES.lastIndex) return SPIN_VALUES.last()
        val start = SPIN_TIMES[index]
        val end = SPIN_TIMES[index + 1]
        val local = ((progress - start) / (end - start)).coerceIn(0f, 1f)
        val eased = EASE_IN_OUT.getInterpolation(local)
        return SPIN_VALUES[index] + (SPIN_VALUES[index + 1] - SPIN_VALUES[index]) * eased
    }

    private fun measureLength(path: Path): Float {
        val measure = PathMeasure()
        measure.setPath(path, false)
        var total = 0f
        do {
            total += measure.length
        } while (measure.nextContour())
        return total
    }

    private companion object {
        const val CONTENT_WIDTH = 264f
        const val CONTENT_HEIGHT = 64f
        const val PATH_LENGTH = 360f
        const val STROKE_GLYPH = 8f
        const val STROKE_O = 10f
        const val DASH_DURATION = 2f
        const val DASH_OFFSET_FROM = 365f
        const val DASH_OFFSET_TO = 5f
        const val SPIN_DURATION = 8f

        val DASH_START = floatArrayOf(0f, 1f, 359f, 0f)
        val DASH_MIDDLE = floatArrayOf(0f, 359f, 1f, 0f)
        val DASH_END = floatArrayOf(359f, 1f, 0f, 0f)

        val SPIN_TIMES = floatArrayOf(0f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.75f, 0.875f, 1f)
        val SPIN_VALUES = floatArrayOf(0f, 270f, 270f, 540f, 540f, 810f, 810f, 1080f, 1080f)

        val EASE_IN_OUT = PathInterpolator(0.42f, 0f, 0.58f, 1f)
    }
}
