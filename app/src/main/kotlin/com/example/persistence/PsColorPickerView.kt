package com.example.persistence

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * Photoshop 风格拾色器：左侧为饱和度(S)×明度(V)的二维色块，右侧为色相(H)竖条。
 * 拖动即可实时选色，颜色变化通过 [onColorChanged] 回调。
 */
class PsColorPickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var hue = 0f          // 0..360
    private var saturation = 1f   // 0..1
    private var value = 1f        // 0..1

    var onColorChanged: ((Int) -> Unit)? = null

    private val svRect = RectF()
    private val hueRect = RectF()

    private val svBasePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val svValuePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val huePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x33000000
    }
    private val thumbOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val thumbInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF333333.toInt()
    }

    private val hsvTmp = FloatArray(3)
    private var touchMode = TouchMode.NONE

    private enum class TouchMode { NONE, SV, HUE }

    fun setColor(color: Int) {
        Color.colorToHSV(color, hsvTmp)
        hue = hsvTmp[0].coerceIn(0f, 360f)
        saturation = hsvTmp[1].coerceIn(0f, 1f)
        value = hsvTmp[2].coerceIn(0f, 1f)
        invalidate()
    }

    fun getColor(): Int {
        hsvTmp[0] = hue
        hsvTmp[1] = saturation
        hsvTmp[2] = value
        return Color.HSVToColor(hsvTmp)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val density = resources.displayMetrics.density
        borderPaint.strokeWidth = 1f * density
        thumbOuter.strokeWidth = 3f * density
        thumbInner.strokeWidth = 2f * density

        val pad = 8 * density
        val barWidth = 26 * density
        val gap = 12 * density
        val availableW = w - pad * 2
        val availableH = h - pad * 2
        val side = min(availableW - barWidth - gap, availableH).coerceAtLeast(0f)
        val contentW = side + gap + barWidth
        val left = pad + ((availableW - contentW) / 2f).coerceAtLeast(0f)
        val top = pad + ((availableH - side) / 2f).coerceAtLeast(0f)
        svRect.set(left, top, left + side, top + side)
        hueRect.set(svRect.right + gap, top, svRect.right + gap + barWidth, top + side)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (svRect.isEmpty || hueRect.isEmpty) return
        val density = resources.displayMetrics.density

        // SV 方块：底层 白→纯色 水平渐变，叠加 透明→黑 垂直渐变模拟明度
        val hueColor = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        svBasePaint.shader = LinearGradient(
            svRect.left, svRect.top, svRect.right, svRect.top,
            Color.WHITE, hueColor, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(svRect, svBasePaint)
        svValuePaint.shader = LinearGradient(
            svRect.left, svRect.top, svRect.left, svRect.bottom,
            0x00000000, 0xFF000000, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(svRect, svValuePaint)
        canvas.drawRect(svRect, borderPaint)

        // 色相竖条
        val spectrum = intArrayOf(
            Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
            Color.BLUE, Color.MAGENTA, Color.RED,
        )
        huePaint.shader = LinearGradient(
            0f, hueRect.top, 0f, hueRect.bottom,
            spectrum, null, Shader.TileMode.CLAMP,
        )
        val radius = 6f * density
        canvas.drawRoundRect(hueRect, radius, radius, huePaint)
        canvas.drawRoundRect(hueRect, radius, radius, borderPaint)

        // SV 选中指示（白+深灰双环，保证在任意底色上可见）
        val cx = svRect.left + saturation * svRect.width()
        val cy = svRect.bottom - value * svRect.height()
        canvas.drawCircle(cx, cy, 10f * density, thumbOuter)
        canvas.drawCircle(cx, cy, 7f * density, thumbInner)

        // 色相选中指示
        val hy = hueRect.top + (hue / 360f) * hueRect.height()
        val hx = hueRect.centerX()
        canvas.drawCircle(hx, hy, 9f * density, thumbOuter)
        canvas.drawCircle(hx, hy, 6f * density, thumbInner)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchMode = when {
                    svRect.contains(event.x, event.y) -> TouchMode.SV
                    hueRect.contains(event.x, event.y) -> TouchMode.HUE
                    else -> TouchMode.NONE
                }
                if (touchMode == TouchMode.NONE) return false
                updateFromEvent(event)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (touchMode == TouchMode.NONE) return false
                updateFromEvent(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touchMode = TouchMode.NONE
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromEvent(event: MotionEvent) {
        when (touchMode) {
            TouchMode.SV -> {
                saturation = ((event.x - svRect.left) / svRect.width()).coerceIn(0f, 1f)
                value = (1f - (event.y - svRect.top) / svRect.height()).coerceIn(0f, 1f)
                invalidate()
                onColorChanged?.invoke(getColor())
            }
            TouchMode.HUE -> {
                hue = ((event.y - hueRect.top) / hueRect.height() * 360f).coerceIn(0f, 360f)
                invalidate()
                onColorChanged?.invoke(getColor())
            }
            TouchMode.NONE -> Unit
        }
    }
}
