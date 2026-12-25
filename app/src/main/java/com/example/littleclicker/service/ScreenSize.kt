package com.example.littleclicker.service

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.compose.ui.unit.IntSize

/**
 * 屏幕真实尺寸，包含状态栏与导航栏区域。
 * `resources.displayMetrics` 在部分系统上会扣除导航栏，不能作为点位和手势坐标的边界。
 */
internal fun Context.realScreenSize(): IntSize {
    val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    val metrics = DisplayMetrics()
    if (display != null) {
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
    }
    if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) metrics.setTo(resources.displayMetrics)
    return IntSize(metrics.widthPixels, metrics.heightPixels)
}
