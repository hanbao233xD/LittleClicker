package com.example.littleclicker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import com.example.littleclicker.agreement.UserAgreementGate
import com.example.littleclicker.autoclick.AutoClickCoordinator
import com.example.littleclicker.ui.ActionManageScreen
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

class ActionManageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 状态栏透明，图标颜色跟随系统深浅色：浅色模式黑色，深色模式白色。
        enableEdgeToEdge()
        AutoClickCoordinator.initialize(this)
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MiuixTheme(colors = colors) {
                UserAgreementGate(onCancel = { finishAffinity() }) {
                    ActionManageScreen(
                        onBack = { finish() }
                    )
                }
            }
        }
    }
}
