package com.example.persistence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Paint.ANTI_ALIAS_FLAG
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.google.android.material.color.MaterialColors

/**
 * 悬浮胶囊式底部导航：移动端优先，适配多个目的地。
 *
 * · 当前激活项以弹簧动画水平展开，显示「彩色胶囊容器 + 图标 + 简短标签」；
 * · 未激活项保持紧凑，仅显示图标；
 * · 按压时有缩放反馈，触控目标不小于 44dp；
 * · 标签单行不换行（超出裁剪），并随宽度变化平滑过渡。
 *
 * 展开/收起全部通过内部 expansion fraction 驱动，宽度与内容在同一帧内计算，避免二次布局跳动。
 */
class CapsuleNavView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class Item(
        val id: Int,
        val icon: Drawable,
        val label: CharSequence,
    )

    var onItemSelectedListener: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val minTouchTarget = 44f * density

    private val iconSize = 22f * density
    private val gap = 8f * density
    private val hPad = 16f * density
    private val vPad = 7f * density

    private val labelPaint = Paint(ANTI_ALIAS_FLAG).apply {
        textSize = 12f * density
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }
    private val capsulePaint = Paint(ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val capsuleRect = RectF()

    private val colorPrimaryContainer by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimaryContainer)
    }
    private val colorOnPrimaryContainer by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimaryContainer)
    }
    private val colorIconInactive by lazy {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
    }

    private var items: List<Item> = emptyList()
    private var selectedId: Int = -1

    private var fractions = FloatArray(0)
    private var pressScales = FloatArray(0)
    private val lefts = ArrayList<Float>()
    private val widths = ArrayList<Float>()

    private var fractionAnimator: ValueAnimator? = null
    private var pressAnimator: ValueAnimator? = null
    private var pressedIndex = -1

    /**
     * 无障碍：把整条导航拆成「每个标签一个虚拟节点」，读屏可逐个聚焦并双击选中，
     * 而不是把整条导航当作一个无意义的节点。
     */
    private val touchHelper: ExploreByTouchHelper = object : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val index = itemIndexAt(x)
            return if (index in items.indices) index else ExploreByTouchHelper.INVALID_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            for (i in items.indices) virtualViewIds.add(i)
        }

        override fun onPopulateNodeForVirtualView(
            virtualViewId: Int,
            node: AccessibilityNodeInfoCompat,
        ) {
            val item = items.getOrNull(virtualViewId) ?: return
            node.contentDescription = item.label
            node.className = "android.widget.Button"
            node.isClickable = true
            node.isFocusable = true
            node.isEnabled = true
            node.isSelected = item.id == selectedId
            val left = lefts.getOrNull(virtualViewId)?.toInt() ?: 0
            val w = widths.getOrNull(virtualViewId)?.toInt() ?: width
            val right = (left + w).coerceAtLeast(left + 1)
            node.setBoundsInParent(Rect(left, 0, right, height))
        }

        override fun onPerformActionForVirtualView(
            virtualViewId: Int,
            action: Int,
            arguments: Bundle?,
        ): Boolean {
            if (action == AccessibilityNodeInfoCompat.ACTION_CLICK) {
                val item = items.getOrNull(virtualViewId) ?: return false
                performClick()
                onItemSelectedListener?.invoke(item.id)
                sendEventForVirtualView(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                return true
            }
            return false
        }
    }

    init {
        isClickable = true
        isFocusable = true
        ViewCompat.setAccessibilityDelegate(this, touchHelper)
    }

    fun setItems(list: List<Item>) {
        items = list
        fractions = FloatArray(list.size)
        pressScales = FloatArray(list.size) { 1f }
        if (selectedId != -1) {
            val idx = list.indexOfFirst { it.id == selectedId }
            if (idx >= 0) fractions[idx] = 1f
        }
        requestLayout()
        invalidate()
    }

    fun setSelected(id: Int, animate: Boolean) {
        selectedId = id
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) return
        val target = FloatArray(items.size) { if (it == idx) 1f else 0f }
        if (!animate) {
            fractionAnimator?.cancel()
            fractions = target
            requestLayout()
            invalidate()
            notifyAccessibilitySelection(idx)
            return
        }
        animateFractions(target)
        notifyAccessibilitySelection(idx)
    }

    /** 选中变化后通知无障碍层，更新虚拟节点的选中态并播报。 */
    private fun notifyAccessibilitySelection(index: Int) {
        if (items.isEmpty() || lefts.size != items.size) return
        touchHelper.invalidateVirtualView(index)
        touchHelper.sendEventForVirtualView(index, AccessibilityEvent.TYPE_VIEW_SELECTED)
    }

    private fun animateFractions(target: FloatArray) {
        fractionAnimator?.cancel()
        val start = fractions.copyOf()
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 360L
            interpolator = OvershootInterpolator(1.3f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                for (i in fractions.indices) {
                    fractions[i] = start[i] + (target[i] - start[i]) * t
                }
                requestLayout()
                invalidate()
            }
        }
        fractionAnimator = animator
        animator.start()
    }

    private fun expandedWidth(item: Item): Float =
        hPad * 2f + iconSize + gap + labelPaint.measureText(item.label.toString())

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (64f * density).toInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        computeGeometry()
        // 位置/宽度变化后刷新虚拟节点的边界，保证读屏点击区域准确
        touchHelper.invalidateRoot()
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        return touchHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)
    }

    private fun computeGeometry() {
        lefts.clear()
        widths.clear()
        val n = items.size
        if (n == 0 || width == 0) return
        val avail = (width - paddingLeft - paddingRight).toFloat().coerceAtLeast(0f)
        val base = avail / n

        val raw = FloatArray(n) { i ->
            val f = fractions.getOrElse(i) { 0f }.coerceIn(0f, 1.2f)
            val expanded = expandedWidth(items[i]).coerceAtLeast(base)
            base + (expanded - base) * f
        }
        val sum = raw.sum()
        val factor = if (sum > avail && sum > 0f) avail / sum else 1f
        var x = paddingLeft.toFloat()
        if (sum < avail) x += (avail - sum) / 2f
        for (i in 0 until n) {
            val w = raw[i] * factor
            lefts.add(x)
            widths.add(w)
            x += w
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (items.size != lefts.size || items.isEmpty()) return
        for (i in items.indices) {
            drawItem(canvas, i, lefts[i], widths[i])
        }
    }

    private fun drawItem(canvas: Canvas, index: Int, x: Float, w: Float) {
        if (w <= 0f) return
        val f = fractions.getOrElse(index) { 0f }.coerceIn(0f, 1f)
        val centerY = height / 2f

        canvas.save()
        canvas.clipRect(x, 0f, x + w, height.toFloat())

        // 按压缩放：围绕条目中心缩放
        val scale = pressScales.getOrElse(index) { 1f }
        if (scale != 1f) {
            val cx = x + w / 2f
            val cy = centerY
            canvas.translate(cx, cy)
            canvas.scale(scale, scale)
            canvas.translate(-cx, -cy)
        }

        // 激活项的彩色胶囊容器（随展开进度淡入）
        if (f > 0.01f) {
            val inset = 1f * density
            val top = vPad
            val bottom = height - vPad
            val radius = (bottom - top) / 2f
            capsuleRect.set(x + inset, top, x + w - inset, bottom)
            // 容器色 → 略微加深的同族色：比纯色填充多一点层次，同时保证文字对比度
            capsulePaint.shader = LinearGradient(
                capsuleRect.left,
                capsuleRect.top,
                capsuleRect.right,
                capsuleRect.bottom,
                colorPrimaryContainer,
                blendColor(colorPrimaryContainer, colorOnPrimaryContainer, 0.16f),
                Shader.TileMode.CLAMP,
            )
            capsulePaint.alpha = (f * 255).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(capsuleRect, radius, radius, capsulePaint)
            capsulePaint.shader = null
            capsulePaint.alpha = 255
        }

        // 图标：未激活居中，激活后移到左侧引导位
        val collapsedCenterX = x + w / 2f
        val expandedCenterX = x + hPad + iconSize / 2f
        val iconCenterX = collapsedCenterX + (expandedCenterX - collapsedCenterX) * f
        val iconCenterY = centerY
        val half = iconSize / 2f
        val icon = items[index].icon
        val tint = blendColor(colorIconInactive, colorOnPrimaryContainer, f)
        icon.mutate().apply {
            setTint(tint)
            setBounds(
                (iconCenterX - half).toInt(),
                (iconCenterY - half).toInt(),
                (iconCenterX + half).toInt(),
                (iconCenterY + half).toInt(),
            )
            alpha = 255
            draw(canvas)
        }

        // 标签：紧随图标右侧，单行不换行，随展开进度淡入
        if (f > 0.01f) {
            labelPaint.color = withAlpha(colorOnPrimaryContainer, (f * 255).toInt())
            val labelX = iconCenterX + half + gap
            val baseline = centerY - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(items[index].label.toString(), labelX, baseline, labelPaint)
        }

        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val index = itemIndexAt(event.x)
                if (index >= 0) {
                    pressedIndex = index
                    animatePress(index, 0.9f, 90L, spring = false)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val index = itemIndexAt(event.x)
                if (index != pressedIndex) {
                    if (pressedIndex >= 0) animatePress(pressedIndex, 1f, 150L, spring = true)
                    pressedIndex = index
                    if (index >= 0) animatePress(index, 0.9f, 90L, spring = false)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val index = itemIndexAt(event.x)
                if (pressedIndex >= 0) animatePress(pressedIndex, 1f, 180L, spring = true)
                if (index >= 0 && index == pressedIndex) {
                    performClick()
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onItemSelectedListener?.invoke(items[index].id)
                }
                pressedIndex = -1
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (pressedIndex >= 0) animatePress(pressedIndex, 1f, 180L, spring = true)
                pressedIndex = -1
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun itemIndexAt(x: Float): Int {
        for (i in lefts.indices) {
            val left = lefts[i]
            if (x >= left && x <= left + widths.getOrElse(i) { 0f }) return i
        }
        // 触控容错：命中条目间隙时吸附到最近条目
        if (lefts.isEmpty()) return -1
        var nearest = 0
        var minDist = Float.MAX_VALUE
        for (i in lefts.indices) {
            val center = lefts[i] + widths.getOrElse(i) { 0f } / 2f
            val d = kotlin.math.abs(x - center)
            if (d < minDist) {
                minDist = d
                nearest = i
            }
        }
        return nearest
    }

    private fun animatePress(index: Int, target: Float, duration: Long, spring: Boolean) {
        pressAnimator?.cancel()
        val from = pressScales.getOrElse(index) { 1f }
        val animator = ValueAnimator.ofFloat(from, target).apply {
            this.duration = duration
            interpolator = if (spring) OvershootInterpolator(2.4f) else DecelerateInterpolator()
            addUpdateListener { anim ->
                pressScales[index] = anim.animatedValue as Float
                invalidate()
            }
        }
        pressAnimator = animator
        animator.start()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun blendColor(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * f).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * f).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f).toInt()
        return Color.argb(255, r, g, b)
    }

    override fun onDetachedFromWindow() {
        fractionAnimator?.cancel()
        pressAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
