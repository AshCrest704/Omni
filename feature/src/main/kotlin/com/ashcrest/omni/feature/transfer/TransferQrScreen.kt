package com.ashcrest.omni.feature.transfer

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import com.ashcrest.omni.feature.settings.SettingsPage
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「二维码配对」二级页：从传输页迁移过来的二维码相关功能。
 *
 * - 展示本机配对二维码与配对码（可复制）
 * - 扫描对方二维码 / 粘贴对方配对码：结果经 [TransferPairingRelay]
 *   交给传输主页的 ViewModel，配对后若已选好文件会直接发送。
 */
@Composable
fun TransferQrScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean = true,
    viewModel: TransferViewModel = sharedTransferViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 本机配对码渲染成二维码图（随配对码变化重新生成）
    // ZXing 编码是纯 CPU 计算：放后台线程，避免进入页面时掉帧。
    val qrBitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = null,
        key1 = state.pairingCode,
    ) {
        val code = state.pairingCode
        value = if (code.isBlank()) null else kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) { encodeQrCode(code) }
    }

    val scanLauncher = rememberLauncherForActivityResult(contract = ScanContract()) { result ->
        val text = result?.contents
        if (!text.isNullOrBlank()) {
            TransferPairingRelay.submit(text)
            Toast.makeText(context, "已配对，正在准备发送", Toast.LENGTH_SHORT).show()
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("对准对方的 Omni 配对码")
                    .setBeepEnabled(false)
                    .setOrientationLocked(false),
            )
        } else {
            Toast.makeText(context, "需要相机权限才能扫码", Toast.LENGTH_SHORT).show()
        }
    }
    val startScan: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("对准对方的 Omni 配对码")
                    .setBeepEnabled(false)
                    .setOrientationLocked(false),
            )
        } else {
            cameraLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is TransferEvent.Message ->
                    Toast.makeText(context, event.text, Toast.LENGTH_SHORT).show()
            }
        }
    }

    SettingsPage(
        title = "二维码配对",
        onBack = onBack,
        blurEnabled = blurEnabled,
    ) {
        item(key = "qr") {
            SettingsGroup(title = "本机配对码") {
                BasicComponent(
                    title = "本机配对码",
                    summary = if (state.localAddress.isBlank()) {
                        "未获取到局域网地址"
                    } else {
                        "对方扫描/粘贴即可；也可手动输入 ${state.localAddress}:${TransferViewModel.DEFAULT_PORT}"
                    },
                    endActions = {
                        TextButton(
                            text = "复制",
                            onClick = {
                                val code = state.pairingCode
                                if (code.isNotBlank()) {
                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                        as android.content.ClipboardManager
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Omni 配对码", code))
                                    Toast.makeText(context, "配对码已复制", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    },
                )
                val bitmap = qrBitmap
                if (bitmap != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "本机配对二维码",
                            modifier = Modifier.size(200.dp),
                        )
                    }
                }
            }
        }

        item(key = "pairingActions") {
            SettingsGroup(title = "配对") {
                BasicComponent(
                    title = "扫描对方二维码",
                    summary = "相机对准对方的配对二维码即可填入地址与指纹",
                    onClick = { startScan() },
                )
                PairingCodeRow(
                    onApply = { code ->
                        TransferPairingRelay.submit(code)
                        Toast.makeText(context, "已配对，正在准备发送", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/** 粘贴配对码一行：输入框 + 应用按钮。 */
@Composable
private fun PairingCodeRow(onApply: (String) -> Unit) {
    val textState = rememberTextFieldState()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = "粘贴对方配对码", style = MiuixTheme.textStyles.main)
            Spacer(Modifier.height(6.dp))
            TextField(
                state = textState,
                modifier = Modifier.fillMaxWidth(),
                label = "omni://pair?...",
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 3),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "应用配对码",
                onClick = { onApply(textState.text.toString()) },
                enabled = textState.text.isNotBlank(),
            )
        }
    }
}
