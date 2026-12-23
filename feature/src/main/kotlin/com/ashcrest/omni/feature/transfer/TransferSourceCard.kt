package com.ashcrest.omni.feature.transfer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.icon.FileFormatIcons
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource

/** 选择卡片里单个待发送项的展示（缩略图）。 */
@Composable
internal fun PickedThumb(
    file: com.ashcrest.omni.feature.transfer.TransferViewModel.PickedFile,
    modifier: Modifier = Modifier,
    size: Int = 56,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(10.dp)
    val ext = file.name.substringAfterLast('.', "").lowercase()
    val isImage = file.kind == TransferViewModel.PickKind.MEDIA &&
        ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    val isVideo = file.kind == TransferViewModel.PickKind.MEDIA && !isImage

    // 应用图标：按包名从 PackageManager 取（缓存一次）
    val appIcon = remember(file.appPackage) {
        file.appPackage?.let { pkg ->
            runCatching {
                val d = context.packageManager.getApplicationIcon(pkg)
                val bmp = Bitmap.createBitmap(size * 2, size * 2, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, size * 2, size * 2)
                d.draw(AndroidCanvas(bmp))
                bmp.asImageBitmap()
            }.getOrNull()
        }
    }

    Box(
        modifier = modifier
            .size(size.dp)
            .clip(shape)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        when {
            file.kind == TransferViewModel.PickKind.APP && appIcon != null -> {
                Image(bitmap = appIcon, contentDescription = file.name, modifier = Modifier.size(size.dp))
            }
            isImage -> {
                AsyncImage(
                    model = java.io.File(file.path),
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size.dp),
                )
            }
            isVideo -> {
                AsyncImage(
                    model = java.io.File(file.path),
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size.dp),
                )
            }
            file.kind == TransferViewModel.PickKind.TEXT || file.kind == TransferViewModel.PickKind.CLIPBOARD -> {
                Icon(
                    painter = painterResource(FileFormatIcons.forExtension("txt")),
                    contentDescription = file.name,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(size.dp),
                )
            }
            file.kind == TransferViewModel.PickKind.FOLDER -> {
                Icon(
                    painter = painterResource(FileFormatIcons.forExtension(ext.ifBlank { "folder" })),
                    contentDescription = file.name,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(size.dp),
                )
            }
            else -> {
                Icon(
                    painter = painterResource(
                        if (FileFormatIcons.has(ext)) FileFormatIcons.forExtension(ext)
                        else FileFormatIcons.unknown,
                    ),
                    contentDescription = file.name,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(size.dp),
                )
            }
        }
    }
}

/**
 * 选择卡片（已选状态）。
 *
 * 结构（按需求）：
 * 1. 标题「选择」
 * 2. 文件数
 * 3. 总大小
 * 4. 单独一行横向滚动展示已选文件的缩略图/图标
 * 5. 一行两个 Button：左「编辑」，右「添加」
 */
@Composable
internal fun PickedSourceCard(
    files: List<TransferViewModel.PickedFile>,
    editMode: Boolean,
    onToggleEdit: () -> Unit,
    onRemove: (TransferViewModel.PickedFile) -> Unit,
    onAdd: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            // 同上：发送页的首项卡片外顶部间距 outerTopPadding = 12.dp。
            .padding(top = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "选择",
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${files.size} 个文件",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = "共 ${Formats.bytes(files.sumOf { it.size })}",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(10.dp))

            // 单独一行横向滚动显示已选文件
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                files.forEach { f ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = editMode) { onRemove(f) },
                    ) {
                        Box {
                            PickedThumb(file = f)
                            if (editMode) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.Black.copy(alpha = 0.45f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("移除", style = MiuixTheme.textStyles.footnote1, color = Color.White)
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = f.name,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 2.dp).size(width = 58.dp, height = 18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onToggleEdit,
                    colors = ButtonDefaults.buttonColors(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = if (editMode) "完成" else "编辑",
                        style = MiuixTheme.textStyles.button,
                    )
                }
                Button(
                    onClick = onAdd,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "添加", style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}
