package com.example.littleclicker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.littleclicker.agreement.UserAgreementGate
import com.example.littleclicker.autoclick.AutoClickCoordinator
import com.example.littleclicker.ui.ConfigManageScreen
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

class ConfigManageActivity : ComponentActivity() {
    private var importUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 状态栏透明，图标颜色跟随系统深浅色：浅色模式黑色，深色模式白色。
        enableEdgeToEdge()
        AutoClickCoordinator.initialize(this)
        importUri = extractImportUri(intent)
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MiuixTheme(colors = colors) {
                UserAgreementGate(onCancel = { finishAffinity() }) {
                    ConfigManageScreen(
                        onBack = { finish() },
                        importUri = importUri
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        importUri = extractImportUri(intent)
    }

    private fun extractImportUri(intent: Intent?): Uri? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_EDIT) {
            return intent.data
        }
        return null
    }
}
