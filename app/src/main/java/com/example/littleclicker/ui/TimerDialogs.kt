package com.example.littleclicker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import com.example.littleclicker.autoclick.AutoClickCoordinator
import com.example.littleclicker.autoclick.DEFAULT_NTP_SERVER_HOST
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.NumberPickerDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.WindowDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Calendar

/** 提前毫秒最多 8 位（约 27 小时），避免误输超大数值导致计算触发时间时长时间循环。 */
private const val MAX_ADVANCE_DIGITS = 8

/** 滚轮未选中数字的不透明度；miuix 还会按距离进一步淡化。 */
private const val UNSELECTED_TIME_ALPHA = 0.3f

/** 选择定时时间；打开时默认当前校准时间的时、分，秒为 0。 */
@Composable
internal fun TimePickerDialog(
    show: Boolean,
    initialAdvanceMs: Long,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int, second: Int, advanceMs: Long) -> Unit,
) {
    AppDialog(show = show, title = "选择时间", onDismiss = onDismiss) {
        // 状态放在弹窗内容内：关闭后随内容销毁，下次打开重新取当前时间。
        val now = remember {
            Calendar.getInstance().apply { timeInMillis = AutoClickCoordinator.currentAlignedNowMillis() }
        }
        var hour by rememberSaveable { mutableIntStateOf(now.get(Calendar.HOUR_OF_DAY)) }
        var minute by rememberSaveable { mutableIntStateOf(now.get(Calendar.MINUTE)) }
        var second by rememberSaveable { mutableIntStateOf(0) }
        var advanceInput by rememberSaveable { mutableStateOf(initialAdvanceMs.coerceAtLeast(0L).toString()) }

        DialogBody(
            confirmText = "确认",
            onCancel = onDismiss,
            onConfirm = {
                onDismiss()
                onConfirm(hour, minute, second, advanceInput.toLongOrNull() ?: 0L)
            },
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                TimeWheel("时", hour, 0..23, Modifier.weight(1f)) { hour = it }
                TimeWheel("分", minute, 0..59, Modifier.weight(1f)) { minute = it }
                TimeWheel("秒", second, 0..59, Modifier.weight(1f)) { second = it }
            }
            Spacer(modifier = Modifier.height(16.dp))
            TextField(
                value = advanceInput,
                onValueChange = { raw -> advanceInput = raw.filter { it.isDigit() }.take(MAX_ADVANCE_DIGITS) },
                modifier = Modifier.fillMaxWidth(),
                label = "提前执行(ms)",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            )
        }
    }
}

/** 配置 NTP 服务器；留空保存时恢复默认服务器。 */
@Composable
internal fun NtpServerDialog(
    show: Boolean,
    initialHost: String,
    onDismiss: () -> Unit,
    onSave: (host: String) -> Unit,
) {
    AppDialog(
        show = show,
        title = "配置 NTP 服务器",
        summary = "默认：$DEFAULT_NTP_SERVER_HOST",
        onDismiss = onDismiss,
    ) {
        var host by rememberSaveable { mutableStateOf(initialHost) }
        val save = {
            onDismiss()
            onSave(host.trim().ifBlank { DEFAULT_NTP_SERVER_HOST })
        }
        DialogBody(confirmText = "保存", onCancel = onDismiss, onConfirm = save) {
            TextField(
                value = host,
                onValueChange = { host = it },
                modifier = Modifier.fillMaxWidth(),
                label = "服务器地址",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
        }
    }
}

/**
 * miuix [WindowDialog] 的通用封装：补充其运行所需的 NavigationEventDispatcherOwner，
 * 并通过弹窗自身的返回分发器处理返回手势与返回键（miuix 关闭了系统默认的返回关闭）。
 */
@Composable
private fun AppDialog(
    show: Boolean,
    title: String,
    onDismiss: () -> Unit,
    summary: String? = null,
    content: @Composable () -> Unit,
) {
    val navigationEventOwner = rememberNavigationEventDispatcherOwner(parent = null)
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides navigationEventOwner) {
        WindowDialog(
            show = show,
            title = title,
            summary = summary,
            onDismissRequest = onDismiss,
        ) {
            BackHandler(onBack = onDismiss)
            content()
        }
    }
}

/** 弹窗主体：内容可滚动，底部按钮始终可见（横屏或弹出键盘时高度不足）。 */
@Composable
private fun DialogBody(
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 输入框有焦点时，Compose 会用返回键把焦点移到下面的 focusTarget，需先拦截并直接关闭弹窗。
            .onKeyEvent { event ->
                if (event.key != Key.Back) return@onKeyEvent false
                if (event.type == KeyEventType.KeyUp) onCancel()
                true
            }
            // 接住弹窗打开时的初始焦点，避免输入框自动获焦并弹出键盘。
            .focusTarget(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            content()
        }
        Spacer(modifier = Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TextButton(text = "取消", onClick = onCancel, modifier = Modifier.weight(1f))
            TextButton(
                text = confirmText,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

@Composable
private fun TimeWheel(
    unit: String,
    value: Int,
    range: IntRange,
    modifier: Modifier = Modifier,
    onValueChange: (Int) -> Unit,
) {
    // 选中项用最高对比度并加粗，未选中项明显淡化，拉开层次。
    val selectedColor = if (isSystemInDarkTheme()) Color.White else Color.Black
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = unit, color = MiuixTheme.colorScheme.onBackgroundVariant)
        NumberPicker(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            range = range,
            label = { it.toString().padStart(2, '0') },
            wrapAround = true,
            colors = NumberPickerDefaults.colors(
                selectedTextColor = selectedColor,
                unselectedTextColor = selectedColor.copy(alpha = UNSELECTED_TIME_ALPHA),
            ),
            textStyle = MiuixTheme.textStyles.title1.copy(fontWeight = FontWeight.Bold),
        )
    }
}
