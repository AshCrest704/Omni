package com.ashcrest.omni.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.media.ConvertPaths
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import timber.log.Timber

/**
 * 转换设置。
 *
 * ## 本页只有一件事：产物落在哪里
 *
 * 转换过程本身没有需要用户调节的参数（格式在转格式页选、质量随格式走），
 * 所以这里只保留「输出位置」。
 *
 * ## 为什么没有「保留源文件」开关
 *
 * 产品决策：**转换永不删除源文件**。转换是「派生一份新文件」的操作，
 * 源文件属于用户，工具没有资格在用户没明确要求时销毁它。
 * 原来的开关只会让人误以为「关掉能省空间」，而实际风险远大于收益，
 * 因此整条设置项被移除，行为固化为「保留」。
 *
 * `OmniSettings.convertKeepSource` 字段保留但不再暴露 UI ——
 * 删字段会破坏已有 DataStore 的反序列化，收益为零。
 *
 * ## 输出位置
 *
 * 两个选项，用玻璃下拉（[DropdownPopup]）呈现：
 *
 * | 选项 | 行为 |
 * |---|---|
 * | 默认 | `/storage/emulated/0/Omni/格式转换`（走 MediaStore，无需权限） |
 * | 自定义 | 跳 SAF 目录选择器，授权后写用户选的目录 |
 *
 * 行下方小字显示**当前实际路径**，并省略 `/storage/emulated/0/` 前缀 ——
 * 存储根前缀对用户没有信息量，只会把真正重要的目录名挤到屏幕外。
 * 前缀折叠与 SAF uri 解析都在 [ConvertPaths] 里。
 */
@Composable
fun ConvertSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val context = LocalContext.current

    val dropdown = rememberDropdownState()

    // 自定义目录走 SAF（OpenDocumentTree）：这是唯一无需 MANAGE_EXTERNAL_STORAGE
    // 就能长期写任意目录的途径。选择后必须立刻 takePersistableUriPermission，
    // 否则进程重启后 uri 失效，转换会在落盘阶段失败。
    val treePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            // 取持久化权限。个别 ROM 上 provider 可能不授予持久写权限
            // （抛 SecurityException），此时仍然保存 uri ——
            // 本次进程内写该目录可用，失败也有 MediaStore 兜底。
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess
            if (!granted) {
                Timber.w("自定义输出目录未获得持久写权限：%s", uri)
            }
            viewModel.setConvertOutputTreeUri(uri.toString())
        }
    }

    val isCustom = settings.convertOutputTreeUri.isNotBlank()
    val currentPath = ConvertPaths.displayPath(settings.convertOutputTreeUri)

    SettingsPage(
        title = "转换设置",
        onBack = onBack,
        // 注意：list 是 SettingsPage 的第 2 个参数，不是尾随 lambda
        // （尾随 lambda 会绑到最后一个参数 dialogs 上）
        list = {
            item(key = "output") {
                SettingsGroup(title = "输出位置") {
                    DropdownSettingRow(
                        title = "保存到",
                        value = if (isCustom) OUTPUT_CUSTOM else OUTPUT_DEFAULT,
                        state = dropdown,
                        // 小字：当前实际路径（已省略 /storage/emulated/0/）
                        summary = currentPath,
                    )
                }
            }

            item(key = "hint") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GroupGutter)
                        .padding(bottom = GroupGutter),
                    cornerRadius = CardDefaults.CornerRadius,
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "关于转换产物",
                            style = MiuixTheme.textStyles.subtitle,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "转换只会在输出位置生成一份新文件，源文件不会被删除或修改。" +
                                "默认位置通过系统媒体库写入，不需要存储权限；" +
                                "选择自定义目录时会请求该目录的长期写入授权。",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }

            item(key = "bottom") { PageBottomSpacer() }
        },
        popups = { backdrop ->
            DropdownPopup(
                state = dropdown,
                backdrop = backdrop,
                items = listOf(OUTPUT_DEFAULT, OUTPUT_CUSTOM),
                selectedIndex = if (isCustom) 1 else 0,
                onSelect = { index ->
                    when (index) {
                        0 -> viewModel.setConvertOutputTreeUri("")
                        1 -> treePicker.launch(null)
                    }
                },
            )
        },
    )
}

/** 下拉选项文案 */
private const val OUTPUT_DEFAULT = "默认"
private const val OUTPUT_CUSTOM = "自定义"
