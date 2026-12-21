package com.ashcrest.omni.feature.transfer

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import com.ashcrest.omni.feature.settings.SettingsPage
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「选择应用」二级页。
 *
 * 每项：
 * - 左侧：应用图标；右侧：标题
 * - 下方：`<apk 大小> | <版本>`
 * - 最底部：软件包名
 *
 * 点击后把该应用的 base APK 复制到缓存，并通过 [TransferAppPickRelay]
 * 交回传输主页的 ViewModel，加入待发送列表（来源类型 APP，带包名用于显示图标）。
 */
@Composable
fun TransferAppPickerScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean = true,
    viewModel: TransferViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps = remember { loadAppsWithIcon(context) }

    SettingsPage(
        title = "选择应用",
        onBack = onBack,
        blurEnabled = blurEnabled,
    ) {
        item(key = "apps") {
            SettingsGroup(title = "可发送的应用（${apps.size}）") {
                if (apps.isEmpty()) {
                    BasicComponent(
                        title = "没有可发送的应用",
                        summary = "请确认系统允许读取已安装应用列表",
                    )
                }
                apps.forEach { app ->
                    BasicComponent(
                        title = app.label,
                        summary = buildString {
                            append(Formats.bytes(app.apkSize))
                            append(" | ")
                            append(app.versionName.ifBlank { "未知版本" })
                            append("\n")
                            append(app.packageName)
                        },
                        startAction = {
                            app.icon?.let { bmp ->
                                Image(
                                    bitmap = bmp,
                                    contentDescription = app.label,
                                    modifier = Modifier.size(40.dp),
                                )
                            }
                        },
                        onClick = {
                            scope.launch {
                                val dest = copyApkToCache(context, app.sourceDir, app.label)
                                if (dest != null) {
                                    TransferAppPickRelay.submit(
                                        TransferAppPickRelay.PickedApp(
                                            label = app.label,
                                            packageName = app.packageName,
                                            apkPath = dest.absolutePath,
                                            size = dest.length(),
                                        ),
                                    )
                                    onBack()
                                }
                            }
                        },
                    )
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/** 列表项所需的全部应用信息。 */
internal data class AppListEntry(
    val label: String,
    val packageName: String,
    val versionName: String,
    val sourceDir: String,
    val apkSize: Long,
    val icon: androidx.compose.ui.graphics.ImageBitmap?,
)

/** 读取可启动应用（含图标、APK 大小与版本）。 */
internal fun loadAppsWithIcon(context: Context): List<AppListEntry> = runCatching {
    val pm = context.packageManager
    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(intent, 0)
        .mapNotNull { ri ->
            val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
            val apk = java.io.File(ai.sourceDir)
            AppListEntry(
                label = ri.loadLabel(pm).toString(),
                packageName = ai.packageName,
                versionName = runCatching { pm.getPackageInfo(ai.packageName, 0).versionName.orEmpty() }
                    .getOrDefault(""),
                sourceDir = ai.sourceDir,
                apkSize = apk.length(),
                icon = runCatching {
                    val drawable = ai.loadIcon(pm)
                    val px = 96
                    val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, px, px)
                    drawable.draw(android.graphics.Canvas(bmp))
                    bmp.asImageBitmap()
                }.getOrNull(),
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}.getOrDefault(emptyList())

private fun copyApkToCache(context: Context, sourceDir: String, label: String): java.io.File? = runCatching {
    val src = java.io.File(sourceDir)
    if (!src.exists()) return null
    val dir = java.io.File(context.cacheDir, "transfer/outbox").apply { mkdirs() }
    val safe = label.replace('/', '_').replace('\\', '_')
    val out = java.io.File(dir, "$safe.apk")
    src.inputStream().use { input ->
        out.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
    }
    out
}.getOrNull()
