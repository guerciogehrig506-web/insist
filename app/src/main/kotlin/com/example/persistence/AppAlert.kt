package com.example.persistence

import android.app.Dialog
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.example.persistence.databinding.ViewAlertBinding

/**
 * Ant Design Alert 风格的全局提示栏：
 * 浅色圆角卡片 + 主题色图标 + 深色文案 + 可选操作按钮。
 * 以浮层形式挂在内容根布局上，水平居中、左右等距、圆角完整、轻阴影。
 */
object AppAlert {

    private const val SHORT_DURATION = 2200L
    private const val LONG_DURATION = 4000L
    private var currentView: View? = null

    fun show(
        anchor: View,
        messageRes: Int,
        actionRes: Int? = null,
        onAction: (() -> Unit)? = null,
    ) {
        show(anchor, anchor.context.getString(messageRes), actionRes, onAction)
    }

    fun show(
        anchor: View,
        message: CharSequence,
        actionRes: Int? = null,
        onAction: (() -> Unit)? = null,
    ) {
        val content = anchor.rootView.findViewById<ViewGroup>(android.R.id.content) ?: return
        currentView?.let { content.removeView(it) }
        currentView = null

        val density = anchor.resources.displayMetrics.density
        val binding = ViewAlertBinding.inflate(LayoutInflater.from(anchor.context))
        binding.alertMessage.text = message
        val view = binding.root

        if (actionRes != null && onAction != null) {
            binding.alertAction.text = anchor.context.getString(actionRes)
            binding.alertAction.visibility = View.VISIBLE
            binding.alertAction.setOnClickListener {
                dismiss(content, view)
                onAction()
            }
        }

        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ).apply {
            marginStart = (16 * density).toInt()
            marginEnd = (16 * density).toInt()
            // 悬浮于底部胶囊导航之上
            bottomMargin = (100 * density).toInt()
        }
        content.addView(view, params)
        currentView = view

        view.alpha = 0f
        view.translationY = 24 * density
        view.animate().alpha(1f).translationY(0f).setDuration(180L).start()

        view.postDelayed(
            { dismiss(content, view) },
            if (onAction != null) LONG_DURATION else SHORT_DURATION,
        )
    }

    private fun dismiss(content: ViewGroup, view: View) {
        if (currentView === view) currentView = null
        view.animate()
            .alpha(0f)
            .setDuration(160L)
            .withEndAction { content.removeView(view) }
            .start()
    }
}

/**
 * 计划弹窗同款窗口外观：纯白不透明圆角表面、柔和弥散阴影、底层模糊与统一遮罩。
 * @param whiteBackground true 时窗口背景为纯白圆角卡片（MaterialAlertDialog 等自带表面的弹窗）；
 *                        false 时窗口背景透明，由内容根布局自带白色卡片（自定义浮层弹窗）。
 */
fun Dialog.applyPlanWindowStyle(whiteBackground: Boolean = true) {
    window?.let { w ->
        if (whiteBackground) {
            w.setBackgroundDrawableResource(R.drawable.bg_dialog_surface)
        } else {
            w.setBackgroundDrawableResource(android.R.color.transparent)
        }
        w.setDimAmount(0.32f)
        w.decorView.elevation = 24f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val params = w.attributes
            params.blurBehindRadius = 32
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            w.attributes = params
        }
    }
}
