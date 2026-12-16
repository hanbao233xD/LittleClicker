package com.example.littleclicker.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.littleclicker.autoclick.AutoClickActionType
import com.example.littleclicker.autoclick.AutoClickCoordinator
import com.example.littleclicker.autoclick.AutoClickPoint
import com.example.littleclicker.autoclick.AutoClickRunMode
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import com.example.littleclicker.autoclick.displayName
import com.example.littleclicker.autoclick.usesScreenCoordinates
import com.example.littleclicker.autoclick.resolvedEndX
import com.example.littleclicker.autoclick.resolvedEndY
import com.example.littleclicker.autoclick.usesTouchDuration
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField as MiuixTextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.extra.WindowDropdown
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ActionManageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val profile by AutoClickCoordinator.profile.collectAsState()
    val isDarkTheme = isSystemInDarkTheme()
    val pageGradient = if (isDarkTheme) {
        listOf(Color(0xFF101219), Color(0xFF171B26))
    } else {
        listOf(Color(0xFFF7F9FF), Color(0xFFF1F5FF))
    }
    val topBarColor = pageGradient.first()
    val cardContainerColor = MiuixTheme.colorScheme.surfaceContainer
    val deleteTint = if (isDarkTheme) Color(0xFFFFA7A7) else Color(0xFFC62828)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                AutoClickCoordinator.initialize(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = "参数设置",
                largeTitle = "参数设置",
                color = topBarColor,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        var loopIntervalDelayInput by remember(profile.loopIntervalDelayMs, profile.runMode) {
            mutableStateOf(profile.loopIntervalDelayMs.toString())
        }
        var cycleCountInput by remember(profile.cycleCount, profile.runMode) {
            mutableStateOf(profile.cycleCount.toString())
        }
        var clickRandomOffsetInput by remember(profile.clickRandomOffsetPx) {
            mutableStateOf(profile.clickRandomOffsetPx.toString())
        }
        var randomDelayInput by remember(profile.randomDelayMs) {
            mutableStateOf(profile.randomDelayMs.toString())
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.verticalGradient(
                        colors = pageGradient
                    )
                )
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "可在这里设置运行参数，以及添加、编辑和删除动作。动作悬浮窗中的改动也会同步到此处。",
                    color = MiuixTheme.colorScheme.onBackgroundVariant
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    colors = CardDefaults.defaultColors(
                        color = cardContainerColor,
                        contentColor = MiuixTheme.colorScheme.onSurfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("运行参数")
                        val runModeItems = listOf("运行一次", "循环运行直至手动停止")
                        val selectedRunModeIndex = when (profile.runMode) {
                            AutoClickRunMode.RunOnce -> 0
                            AutoClickRunMode.LoopUntilStopped -> 1
                        }
                        val navigationEventOwner = rememberNavigationEventDispatcherOwner(parent = null)
                        CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides navigationEventOwner) {
                            WindowDropdown(
                                items = runModeItems,
                                selectedIndex = selectedRunModeIndex,
                                title = "运行方式",
                                summary = "运行时点按音量下键可强制停止",
                                onSelectedIndexChange = { index ->
                                    val mode = if (index == 0) {
                                        AutoClickRunMode.RunOnce
                                    } else {
                                        AutoClickRunMode.LoopUntilStopped
                                    }
                                    AutoClickCoordinator.updateRunMode(mode)
                                }
                            )
                        }
                        if (profile.runMode == AutoClickRunMode.RunOnce) {
                            MiuixTextField(
                                value = cycleCountInput,
                                onValueChange = { rawValue ->
                                    val filtered = rawValue.filter { it.isDigit() }
                                    cycleCountInput = filtered
                                    val parsed = filtered.toIntOrNull() ?: return@MiuixTextField
                                    if (parsed == profile.cycleCount) return@MiuixTextField
                                    AutoClickCoordinator.updateCycleCount(parsed)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = "运行次数",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            Text(
                                text = "开始运行后，整套脚本会重复执行到设定次数，默认 1 次",
                                color = MiuixTheme.colorScheme.onBackgroundVariant
                            )
                        }
                        if (profile.runMode == AutoClickRunMode.LoopUntilStopped) {
                            MiuixTextField(
                                value = loopIntervalDelayInput,
                                onValueChange = { rawValue ->
                                    val filtered = rawValue.filter { it.isDigit() }
                                    loopIntervalDelayInput = filtered
                                    val parsed = filtered.toLongOrNull() ?: return@MiuixTextField
                                    if (parsed == profile.loopIntervalDelayMs) return@MiuixTextField
                                    AutoClickCoordinator.updateLoopIntervalDelay(parsed)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = "每次循环延迟(ms)",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            Text(
                                text = "决定每次循环间隔多久",
                                color = MiuixTheme.colorScheme.onBackgroundVariant
                            )
                        }
                        MiuixTextField(
                            value = clickRandomOffsetInput,
                            onValueChange = { rawValue ->
                                val filtered = rawValue.filter { it.isDigit() }
                                clickRandomOffsetInput = filtered
                                val parsed = filtered.toIntOrNull() ?: return@MiuixTextField
                                if (parsed == profile.clickRandomOffsetPx) return@MiuixTextField
                                AutoClickCoordinator.updateClickRandomOffsetPx(parsed)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = "点击随机偏移(px)",
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        Text(
                            text = "每次点击会在目标点周围随机偏移，0 表示关闭（反检测）",
                            color = MiuixTheme.colorScheme.onBackgroundVariant
                        )
                        MiuixTextField(
                            value = randomDelayInput,
                            onValueChange = { rawValue ->
                                val filtered = rawValue.filter { it.isDigit() }
                                randomDelayInput = filtered
                                val parsed = filtered.toLongOrNull() ?: return@MiuixTextField
                                if (parsed == profile.randomDelayMs) return@MiuixTextField
                                AutoClickCoordinator.updateRandomDelayMs(parsed)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = "随机加减延迟(ms)",
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        Text(
                            text = "执行每个动作时随机加减延迟，0 表示关闭",
                            color = MiuixTheme.colorScheme.onBackgroundVariant
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "动作列表", fontWeight = FontWeight.Bold)
                    Button(onClick = { createAddActionDialog(context).show() }) {
                        Text("添加动作")
                    }
                }
            }
            if (profile.points.isEmpty()) {
                item {
                    Text(
                        text = "暂无动作，可点击“添加动作”或在动作悬浮窗中添加。",
                        color = MiuixTheme.colorScheme.onBackgroundVariant
                    )
                }
            } else {
                itemsIndexed(profile.points, key = { _, point -> point.id }) { index, point ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 20.dp,
                        colors = CardDefaults.defaultColors(
                            color = cardContainerColor,
                            contentColor = MiuixTheme.colorScheme.onSurfaceContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "动作 #${point.id}",
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val canMoveUp = index > 0
                                    val canMoveDown = index < profile.points.lastIndex
                                    val disabledTint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.35f)
                                    IconButton(
                                        onClick = {
                                            if (!canMoveUp) return@IconButton
                                            movePointOrderAndSave(
                                                context = context,
                                                point = point,
                                                offset = -1,
                                                successMessage = "动作 #${point.id} 已上移并自动保存"
                                            )
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ArrowUpward,
                                            contentDescription = "上移动作",
                                            tint = if (canMoveUp) MiuixTheme.colorScheme.onSurfaceContainer else disabledTint
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (!canMoveDown) return@IconButton
                                            movePointOrderAndSave(
                                                context = context,
                                                point = point,
                                                offset = 1,
                                                successMessage = "动作 #${point.id} 已下移并自动保存"
                                            )
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ArrowDownward,
                                            contentDescription = "下移动作",
                                            tint = if (canMoveDown) MiuixTheme.colorScheme.onSurfaceContainer else disabledTint
                                        )
                                    }
                                    IconButton(onClick = { createPointEditDialog(context, point, allowDelete = false).show() }) {
                                        Icon(
                                            imageVector = Icons.Filled.Edit,
                                            contentDescription = "编辑动作"
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            AutoClickCoordinator.removePoint(point.id)
                                            Toast.makeText(context, "已删除动作 #${point.id}", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "删除动作",
                                            tint = deleteTint
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "动作类型：${point.actionType.displayName}",
                                color = MiuixTheme.colorScheme.onBackgroundVariant
                            )
                            if (point.actionType.usesScreenCoordinates) {
                                Text(
                                    text = "中心坐标：(${point.x}, ${point.y})",
                                    color = MiuixTheme.colorScheme.onBackgroundVariant
                                )
                            }
                            Text(
                                text = if (point.actionType.usesTouchDuration) {
                                    "延迟/触摸/重复：${point.delayMs}ms / ${point.touchDurationMs}ms / ${point.repeatCount}"
                                } else {
                                    "延迟/重复：${point.delayMs}ms / ${point.repeatCount}"
                                },
                                color = MiuixTheme.colorScheme.onBackgroundVariant
                            )
                            if (point.actionType == AutoClickActionType.Swipe) {
                                Text(
                                    text = "滑动终点：(${point.resolvedEndX}, ${point.resolvedEndY})",
                                    color = MiuixTheme.colorScheme.onBackgroundVariant
                                )
                            }
                            if (point.actionType == AutoClickActionType.TextClick) {
                                Text(
                                    text = "目标文字：${point.targetText.ifBlank { "未设置" }}",
                                    color = MiuixTheme.colorScheme.onBackgroundVariant
                                )
                                Text(
                                    text = if (point.continuousRetry) {
                                        "重试：持续重试"
                                    } else {
                                        "重试：${point.textFindRetryCount}次 / ${point.textFindRetryDelayMs}ms"
                                    },
                                    color = MiuixTheme.colorScheme.onBackgroundVariant
                                )
                            }
                        }
                    }
                }
            }
            item {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

private fun movePointOrderAndSave(
    context: Context,
    point: AutoClickPoint,
    offset: Int,
    successMessage: String,
) {
    val moveResult = AutoClickCoordinator.movePointOrder(point.id, offset)
    val message = moveResult.fold(
        onSuccess = { moved ->
            if (moved) {
                successMessage
            } else if (offset < 0) {
                "动作 #${point.id} 已经在最上方"
            } else {
                "动作 #${point.id} 已经在最下方"
            }
        },
        onFailure = { error ->
            "动作 #${point.id} 顺序调整成功，但自动保存失败：${error.message ?: "未知错误"}"
        }
    )
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
