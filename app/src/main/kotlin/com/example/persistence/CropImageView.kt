package com.example.persistence

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * 方形头像裁剪视图：支持拖动与双指缩放，裁剪框外的区域以半透明遮罩覆盖。
 */
class CropImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var bitmap: Bitmap? = null
    private val frame = RectF()
    private val density = resources.displayMetrics.density
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }
    private val overlayPaint = Paint().apply { color = 0xB3000000.toInt() }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private var scale = 1f
    private var minScale = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val target = (scale * detector.scaleFactor).coerceIn(minScale, minScale * 4f)
                val factor = target / scale
                if (factor == 1f) return true
                val focusX = detector.focusX
                val focusY = detector.focusY
                offsetX = focusX - (focusX - offsetX) * factor
                offsetY = focusY - (focusY - offsetY) * factor
                scale = target
                clampOffsets()
                invalidate()
                return true
            }
        },
    )

    fun setBitmap(value: Bitmap) {
        bitmap = value
        if (!frame.isEmpty) {
            resetTransform()
        } else {
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val size = min(w, h) - 32f * density
        val centerX = w / 2f
        val centerY = h / 2f
        frame.set(
            centerX - size / 2f,
            centerY - size / 2f,
            centerX + size / 2f,
            centerY + size / 2f,
        )
        resetTransform()
    }

    private fun resetTransform() {
        val bmp = bitmap ?: return
        if (frame.isEmpty) return
        minScale = max(frame.width() / bmp.width, frame.height() / bmp.height)
        scale = minScale
        offsetX = frame.centerX() - bmp.width * scale / 2f
        offsetY = frame.centerY() - bmp.height * scale / 2f
        clampOffsets()
        invalidate()
    }

    private fun clampOffsets() {
        val bmp = bitmap ?: return
        val scaledWidth = bmp.width * scale
        val scaledHeight = bmp.height * scale
        offsetX = offsetX.coerceIn(frame.right - scaledWidth, frame.left)
        offsetY = offsetY.coerceIn(frame.bottom - scaledHeight, frame.top)
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return

        canvas.save()
        canvas.clipRect(frame)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(offsetX, offsetY)
        }
        canvas.drawBitmap(bmp, matrix, bitmapPaint)
        canvas.restore()

        val path = Path().apply { fillType = Path.FillType.EVEN_ODD }
        path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        path.addRect(frame, Path.Direction.CW)
        canvas.drawPath(path, overlayPaint)
        canvas.drawRect(frame, framePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragging && !scaleDetector.isInProgress) {
                    offsetX += event.x - lastX
                    offsetY += event.y - lastY
                    lastX = event.x
                    lastY = event.y
                    clampOffsets()
                    invalidate()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    fun croppedBitmap(outputSize: Int = 512): Bitmap? {
        val bmp = bitmap ?: return null
        if (frame.isEmpty) return null
        val left = ((frame.left - offsetX) / scale).toInt().coerceIn(0, bmp.width - 1)
        val top = ((frame.top - offsetY) / scale).toInt().coerceIn(0, bmp.height - 1)
        val right = ((frame.right - offsetX) / scale).toInt().coerceIn(left + 1, bmp.width)
        val bottom = ((frame.bottom - offsetY) / scale).toInt().coerceIn(top + 1, bmp.height)
        val region = Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
        return Bitmap.createScaledBitmap(region, outputSize, outputSize, true)
    }
}
