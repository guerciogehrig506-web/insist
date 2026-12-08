package com.example.insist

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.example.insist.databinding.ViewAlertBinding
import com.google.android.material.snackbar.Snackbar

/**
 * Ant Design Alert 风格的全局提示栏：
 * 浅色圆角卡片 + 主题色图标 + 深色文案 + 可选操作按钮。
 * 复用 Snackbar 的弹出/消失动画与手势。
 */
object AppAlert {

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
        val snackbar = Snackbar.make(
            anchor,
            "",
            if (onAction != null) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT,
        )
        val container = snackbar.view as? ViewGroup
        if (container == null) {
            snackbar.setText(message)
            snackbar.show()
            return
        }
        container.setBackgroundColor(Color.TRANSPARENT)
        container.setPadding(0, 0, 0, 0)
        container.elevation = 0f

        val binding = ViewAlertBinding.inflate(
            LayoutInflater.from(anchor.context),
            container,
            false,
        )
        binding.alertMessage.text = message
        if (actionRes != null && onAction != null) {
            binding.alertAction.text = anchor.context.getString(actionRes)
            binding.alertAction.visibility = View.VISIBLE
            binding.alertAction.setOnClickListener {
                snackbar.dismiss()
                onAction()
            }
        }
        container.addView(binding.root)
        snackbar.show()
    }
}
