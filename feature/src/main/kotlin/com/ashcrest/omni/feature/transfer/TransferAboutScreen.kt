package com.ashcrest.omni.feature.transfer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.feature.settings.SettingsPage
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 传输页「关于」二级页。
 *
 * 从传输页底部迁移过来的提示与说明：避免主页被大段说明文字撑长，
 * 需要看的时候再进来。
 */
@Composable
fun TransferAboutScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean = true,
) {
    SettingsPage(
        title = "关于",
        onBack = onBack,
        blurEnabled = blurEnabled,
    ) {
        item(key = "notice") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    // 无 SmallTitle 的首个卡片组：outerTopPadding = 12.dp
                    // （与 Miuix example SettingsPage 的 groupedCardItems 一致）。
                    .padding(top = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(text = "当前已支持", style = MiuixTheme.textStyles.subtitle)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "局域网内 Android ↔ Windows 双向传输；" +
                            "TLS 1.3 加密 + 证书指纹核对（默认开启）；SHA-256 完整性校验；" +
                            "同名文件默认不覆盖。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(text = "更多能力", style = MiuixTheme.textStyles.subtitle)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "多文件与文件夹、断点续传、暂停/继续、并发群发、目录增量同步、" +
                            "局域网发现与二维码配对。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(text = "尚未支持", style = MiuixTheme.textStyles.subtitle)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "互联网 NAT 穿透与中继、Windows 桌面 UI。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(text = "提示", style = MiuixTheme.textStyles.subtitle)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "双方需在同一 Wi-Fi；Android 17+ 首次使用需允许「本地网络」权限。" +
                            "设备指纹默认自动核对，可在「传输设置 → 核对设备指纹」中关闭。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}
