package com.example.littleclicker.ui

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.example.littleclicker.autoclick.AutoClickActionType
import com.example.littleclicker.autoclick.AutoClickCoordinator
import com.example.littleclicker.autoclick.AutoClickPoint
import com.example.littleclicker.autoclick.DEFAULT_TOUCH_DURATION_MS
import com.example.littleclicker.autoclick.LONG_PRESS_DURATION_MS
import com.example.littleclicker.autoclick.displayName
import com.example.littleclicker.autoclick.resolvedEndX
import com.example.littleclicker.autoclick.resolvedEndY
import com.example.littleclicker.autoclick.usesScreenCoordinates
import com.example.littleclicker.autoclick.usesTouchDuration

private data class AddActionOption(
    val label: String,
    val actionType: AutoClickActionType,
    val touchDurationMs: Long = DEFAULT_TOUCH_DURATION_MS,
)

/** “长按”是触摸时长更长的普通点击，不是独立的动作类型，紧跟在“点击”之后。 */
private val addActionOptions: List<AddActionOption> = AutoClickActionType.entries.flatMap { type ->
    val option = AddActionOption(label = type.displayName, actionType = type)
    if (type == AutoClickActionType.Click) {
        listOf(option, AddActionOption("长按", type, LONG_PRESS_DURATION_MS))
    } else {
        listOf(option)
    }
}

/**
 * 动作管理页与动作悬浮窗共用的动作弹窗。
 * 返回未显示的 [AlertDialog]，调用方可先设置窗口类型、监听器后再 `show()`。
 */
internal fun createAddActionDialog(
    context: Context,
    onAdded: (AutoClickPoint) -> Unit = {},
): AlertDialog {
    val options = addActionOptions
    return AlertDialog.Builder(context)
        .setTitle("添加动作")
        .setItems(options.map { it.label }.toTypedArray()) { _, which ->
            val option = options[which]
            val point = AutoClickCoordinator.addAction(option.actionType, option.touchDurationMs)
            Toast.makeText(context, "已添加：${option.label} #${point.id}", Toast.LENGTH_SHORT).show()
            onAdded(point)
        }
        .setNegativeButton("取消", null)
        .create()
}

/**
 * @param allowDelete 为 true 时左下角显示“删除动作”按钮，需要连续点击两次才会删除。
 */
internal fun createPointEditDialog(
    context: Context,
    point: AutoClickPoint,
    allowDelete: Boolean,
): AlertDialog {
    val latest = currentPoint(point)
    val type = latest.actionType
    val isSwipe = type == AutoClickActionType.Swipe
    val isTextClick = type == AutoClickActionType.TextClick

    val xInput = numberInput(context, latest.x.toLong())
    val yInput = numberInput(context, latest.y.toLong())
    val endXInput = numberInput(context, latest.resolvedEndX.toLong())
    val endYInput = numberInput(context, latest.resolvedEndY.toLong())
    val delayInput = numberInput(context, latest.delayMs)
    val touchInput = numberInput(context, latest.touchDurationMs)
    val repeatInput = numberInput(context, latest.repeatCount.toLong())
    val targetTextInput = EditText(context).apply {
        setText(latest.targetText)
        hint = "输入要识别的文字"
    }
    val retryCountInput = numberInput(context, latest.textFindRetryCount.toLong())
    val retryDelayInput = numberInput(context, latest.textFindRetryDelayMs)
    fun setRetryInputsEnabled(enabled: Boolean) {
        retryCountInput.isEnabled = enabled
        retryDelayInput.isEnabled = enabled
    }
    val continuousRetryCheckBox = CheckBox(context).apply {
        text = "持续重试（找到并点击后才执行下一步）"
        isChecked = latest.continuousRetry
        setOnCheckedChangeListener { _, checked -> setRetryInputsEnabled(!checked) }
    }
    setRetryInputsEnabled(!latest.continuousRetry)

    val form = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(40, 30, 40, 10)
        addField(context, "动作类型", readOnlyText(context, type.displayName))
        if (isTextClick) addField(context, "目标文字", targetTextInput)
        if (type.usesScreenCoordinates) {
            addField(context, "X 中心坐标", xInput)
            addField(context, "Y 中心坐标", yInput)
        }
        if (isSwipe) {
            addField(context, "滑动结束X", endXInput)
            addField(context, "滑动结束Y", endYInput)
        }
        addField(context, "点击延迟(ms)", delayInput)
        if (type.usesTouchDuration) addField(context, "触摸时长(ms)", touchInput)
        addField(context, "重复次数", repeatInput)
        if (isTextClick) {
            addField(context, "重试次数", retryCountInput)
            addField(context, "重试延迟(ms)", retryDelayInput)
            addView(continuousRetryCheckBox)
        }
    }
    // 字段较多时必须可滚动，否则小屏或大字号下底部字段无法编辑。
    val content = ScrollView(context).apply {
        isFillViewport = true
        addView(form)
    }

    val builder = AlertDialog.Builder(context)
        .setTitle("编辑动作 #${point.id}")
        .setView(content)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存") { _, _ ->
            AutoClickCoordinator.updatePoint(point.id) { current ->
                // 未修改或输入非法时保留原值，最终范围裁剪由 Coordinator 统一处理。
                val x = if (current.actionType.usesScreenCoordinates) xInput.intOr(current.x) else current.x
                val y = if (current.actionType.usesScreenCoordinates) yInput.intOr(current.y) else current.y
                current.copy(
                    x = x,
                    y = y,
                    endX = if (isSwipe) endXInput.intOr(current.endX ?: x) else current.endX,
                    endY = if (isSwipe) endYInput.intOr(current.endY ?: y) else current.endY,
                    delayMs = delayInput.longOr(current.delayMs),
                    touchDurationMs = if (current.actionType.usesTouchDuration) {
                        touchInput.longOr(current.touchDurationMs)
                    } else {
                        current.touchDurationMs
                    },
                    repeatCount = repeatInput.intOr(current.repeatCount),
                    targetText = if (isTextClick) targetTextInput.text.toString() else current.targetText,
                    textFindRetryCount = if (isTextClick) retryCountInput.intOr(current.textFindRetryCount) else current.textFindRetryCount,
                    textFindRetryDelayMs = if (isTextClick) retryDelayInput.longOr(current.textFindRetryDelayMs) else current.textFindRetryDelayMs,
                    continuousRetry = if (isTextClick) continuousRetryCheckBox.isChecked else current.continuousRetry,
                )
            }
            toastSaveResult(context, "动作 #${point.id} 已更新", successSuffix = "并自动保存")
        }
    if (allowDelete) builder.setNeutralButton("删除动作", null)
    val dialog = builder.create()

    if (allowDelete) {
        dialog.setOnShowListener {
            val deleteButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL) ?: return@setOnShowListener
            var confirmPending = false
            deleteButton.setOnClickListener {
                if (!confirmPending) {
                    confirmPending = true
                    deleteButton.text = "再次点击删除"
                    Toast.makeText(context, "再次点击删除动作 #${point.id}", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                AutoClickCoordinator.removePoint(point.id)
                toastSaveResult(context, "已删除动作 #${point.id}")
                dialog.dismiss()
            }
        }
    }
    return dialog
}

private fun currentPoint(fallback: AutoClickPoint): AutoClickPoint =
    AutoClickCoordinator.profile.value.points.firstOrNull { it.id == fallback.id } ?: fallback

private fun toastSaveResult(context: Context, doneText: String, successSuffix: String = "") {
    val error = AutoClickCoordinator.saveProfile().exceptionOrNull()
    val tip = if (error == null) {
        doneText + successSuffix
    } else {
        "$doneText，自动保存失败：${error.message ?: "未知错误"}"
    }
    Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
}

private fun EditText.intOr(fallback: Int): Int = text.toString().toIntOrNull() ?: fallback

private fun EditText.longOr(fallback: Long): Long = text.toString().toLongOrNull() ?: fallback

private fun numberInput(context: Context, value: Long): EditText = EditText(context).apply {
    inputType = InputType.TYPE_CLASS_NUMBER
    setText(value.toString())
}

private fun readOnlyText(context: Context, value: String): EditText = EditText(context).apply {
    setText(value)
    isEnabled = false
    setTextColor(0xFF455A64.toInt())
    background = null
    isFocusable = false
    isClickable = false
}

private fun LinearLayout.addField(context: Context, title: String, input: View) {
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(readOnlyText(context, title))
        addView(input)
    })
}
