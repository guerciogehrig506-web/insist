/*
 * From Uiverse.io by SelfMadeSystem - https://uiverse.io/SelfMadeSystem/warm-lion-64
 * MIT License, Copyright (c) SelfMadeSystem (SelfMadeSystem), SelfMadeSystem (SelfMadeSystem)
 */

package com.example.persistence

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * AI 页背景：蓝色雨丝在被近黑点阵遮罩过滤后，以模糊 + 高亮 + 色相旋转的方式透出。
 *
 * 对应 warm-lion-64 的两层结构：
 * - 底层：黑底 + 300×H 的径向渐变雨丝平铺，150s 线性下移；
 * - 上层：8dp 点阵遮罩（2dp 透明圆孔、其余近黑），对下层做 blur/brightness/hue-rotate。
 * CSS 的 backdrop-filter 在此用离屏位图降采样模糊 + ColorMatrix 近似。
 */
class AiRainBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 页面不可见时停止动画，避免 ViewPager 预加载的页面持续刷新。 */
    var isActive: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            lastFrameTime = 0L
            invalidate()
        }

    private data class RainLayer(
        val shader: BitmapShader,
        val matrix: Matrix,
        val tileHeightPx: Float,
        val startPx: Float,
        val speedPxPerSecond: Float,
        val offsetXPx: Float,
    )

    private val density = resources.displayMetrics.density
    private val unit = density * RENDER_SCALE

    private val layers: List<RainLayer> by lazy {
        LAYOUTS.flatMapIndexed { index, spec ->
            val tile = buildTile(spec[TILE_HEIGHT], spec[TILE_HEIGHT] * unit)
            listOf(index * 25f, index * 25f + 3f).map { offsetXDp ->
                RainLayer(
                    shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT),
                    matrix = Matrix(),
                    tileHeightPx = tile.height.toFloat(),
                    startPx = spec[START] * unit,
                    speedPxPerSecond = spec[DISTANCE] * unit / RAIN_PERIOD_SECONDS,
                    offsetXPx = offsetXDp * unit,
                )
            }
        }
    }

    private val dotMask: BitmapShader by lazy {
        val size = max(1, (GRID_DP * density).roundToInt())
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(MASK_COLOR)
        val hole = Paint(Paint.ANTI_ALIAS_FLAG)
        hole.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        canvas.drawCircle(size / 2f, size / 2f, HOLE_RADIUS_DP * density, hole)
        BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private val rainPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val blurPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private val colorMatrix = ColorMatrix()
    private val brightnessMatrix = ColorMatrix().apply {
        setScale(BRIGHTNESS, BRIGHTNESS, BRIGHTNESS, 1f)
    }
    private val viewRect = Rect()
    private val rainRect = Rect()
    private val blurRect = Rect()

    private var rainBitmap: Bitmap? = null
    private var rainCanvas: Canvas? = null
    private var blurBitmap: Bitmap? = null
    private var blurCanvas: Canvas? = null
    private var elapsedSeconds = 0f
    private var lastFrameTime = 0L

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val rainW = max(1, (w * RENDER_SCALE).roundToInt())
        val rainH = max(1, (h * RENDER_SCALE).roundToInt())
        rainBitmap?.recycle()
        blurBitmap?.recycle()
        val rain = Bitmap.createBitmap(rainW, rainH, Bitmap.Config.ARGB_8888)
        rainBitmap = rain
        rainCanvas = Canvas(rain)
        val blurW = max(1, rainW / BLUR_DOWNSCALE)
        val blurH = max(1, rainH / BLUR_DOWNSCALE)
        val blur = Bitmap.createBitmap(blurW, blurH, Bitmap.Config.ARGB_8888)
        blurBitmap = blur
        blurCanvas = Canvas(blur)
        viewRect.set(0, 0, w, h)
        rainRect.set(0, 0, rainW, rainH)
        blurRect.set(0, 0, blurW, blurH)
    }

    override fun onDraw(canvas: Canvas) {
        val rain = rainBitmap ?: return
        val blur = blurBitmap ?: return

        if (isActive) {
            val now = SystemClock.uptimeMillis()
            if (lastFrameTime != 0L) {
                elapsedSeconds += (now - lastFrameTime) / 1000f
            }
            lastFrameTime = now
            postInvalidateOnAnimation()
        }

        // 底层：黑底 + 雨丝平铺下移（CSS animation: hi 150s linear infinite）
        rainCanvas?.drawColor(Color.BLACK)
        val phase = elapsedSeconds % RAIN_PERIOD_SECONDS
        layers.forEach { layer ->
            val y = (layer.startPx + layer.speedPxPerSecond * phase) % layer.tileHeightPx
            layer.matrix.setTranslate(layer.offsetXPx, y)
            layer.shader.setLocalMatrix(layer.matrix)
            rainPaint.shader = layer.shader
            rainCanvas?.drawRect(
                0f,
                0f,
                rain.width.toFloat(),
                rain.height.toFloat(),
                rainPaint,
            )
        }

        // backdrop-filter: blur(1em)：降采样等效模糊
        blurCanvas?.drawBitmap(rain, null, blurRect, blurPaint)

        // 点阵遮罩：近黑铺满，仅在 2dp 圆孔处透出 brightness(6) 与色相循环的雨丝
        canvas.drawColor(MASK_COLOR)
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        colorMatrix.setRotate(
            0,
            (elapsedSeconds % HUE_PERIOD_SECONDS) * 360f / HUE_PERIOD_SECONDS,
        )
        colorMatrix.postConcat(brightnessMatrix)
        glowPaint.colorFilter = ColorMatrixColorFilter(colorMatrix)
        canvas.drawBitmap(blur, null, viewRect, glowPaint)
        maskPaint.shader = dotMask
        canvas.drawRect(viewRect, maskPaint)
        canvas.restoreToCount(layer)
    }

    override fun onDetachedFromWindow() {
        lastFrameTime = 0L
        super.onDetachedFromWindow()
    }

    private fun buildTile(heightDp: Float, heightPx: Float): Bitmap {
        val width = max(1, (TILE_WIDTH_DP * unit).roundToInt())
        val height = max(1, heightPx.roundToInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 雨丝：4dp × 100dp 的椭圆径向渐变，中心落在瓦片下边界
        val radiusX = STREAK_RADIUS_X_DP * unit
        val radiusY = STREAK_RADIUS_Y_DP * unit
        paint.shader = RadialGradient(
            0f,
            0f,
            1f,
            STREAK_COLOR,
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.save()
        canvas.scale(radiusX, radiusY)
        val centerY = height / radiusY
        canvas.drawCircle(0f, centerY, 1f, paint)
        canvas.drawCircle(width / radiusX, centerY, 1f, paint)
        canvas.restore()

        // 瓦片中央的小亮点
        val dotRadius = DOT_RADIUS_DP * unit
        paint.shader = RadialGradient(
            0f,
            0f,
            dotRadius,
            intArrayOf(STREAK_COLOR, STREAK_COLOR, Color.TRANSPARENT),
            floatArrayOf(0f, 0.66f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(width / 2f, height / 2f, dotRadius, paint)
        return bitmap
    }

    private companion object {
        const val TILE_WIDTH_DP = 300f
        const val STREAK_RADIUS_X_DP = 4f
        const val STREAK_RADIUS_Y_DP = 100f
        const val DOT_RADIUS_DP = 1.5f
        const val GRID_DP = 8f
        const val HOLE_RADIUS_DP = 2f
        const val STREAK_COLOR = 0xFF0099FF.toInt()
        const val MASK_COLOR = 0xFF0A0A0A.toInt()
        const val BRIGHTNESS = 6f
        const val RAIN_PERIOD_SECONDS = 150f
        const val HUE_PERIOD_SECONDS = 10f
        const val RENDER_SCALE = 0.34f
        const val BLUR_DOWNSCALE = 3

        const val TILE_HEIGHT = 0
        const val START = 1
        const val DISTANCE = 2

        /** 每组：瓦片高度 / 起始偏移 / 150s 内的下移距离（单位 dp）。 */
        val LAYOUTS = listOf(
            floatArrayOf(235f, 220f, 6580f),
            floatArrayOf(252f, 24f, 13608f),
            floatArrayOf(150f, 16f, 5400f),
            floatArrayOf(253f, 224f, 16951f),
            floatArrayOf(204f, 19f, 5100f),
            floatArrayOf(134f, 120f, 8308f),
            floatArrayOf(179f, 31f, 9845f),
            floatArrayOf(299f, 235f, 13156f),
            floatArrayOf(215f, 121f, 14620f),
            floatArrayOf(281f, 224f, 18546f),
            floatArrayOf(158f, 26f, 5056f),
            floatArrayOf(210f, 75f, 6300f),
        )
    }
}
