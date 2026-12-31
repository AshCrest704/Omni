package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Start
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 分组卡片的外边距常量。
 *
 * 设计规范硬性要求：**水平 `12.dp`、组间底部 `12.dp`，只赋值一次**。
 * 不要在外面再叠 `Arrangement.spacedBy` 或额外 `Spacer`，
 * 否则组间距会变成 24~36dp，页面立刻显得松散。
 */
val GroupGutter: Dp = 12.dp

/**
 * 一个带标题的语义分组。
 *
 * `SmallTitle` **在 `Card` 外部且紧邻其前**，中间不加 Spacer ——
 * `SmallTitle` 自带 `PaddingValues(28.dp, 8.dp)` 内边距，
 * 再加 Spacer 会让标题离卡片太远。
 *
 * @param title 分组标题；为 null 时不渲染标题（用于无标题的独立卡片）
 */
@Composable
fun SettingsGroup(
    title: String?,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = GroupGutter,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            top.yukonga.miuix.kmp.basic.SmallTitle(text = title)
        }
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GroupGutter)
                .padding(bottom = bottomPadding),
            cornerRadius = CardDefaults.CornerRadius,
        ) {
            Column(content = content)
        }
    }
}

/**
 * 通用媒体缩略图。
 *
 * 下载页封面、首页封面、转换源文件与转换记录共用同一实现，统一处理：
 * - 远程 URL 与本地 `content://` / `file://` 模型；
 * - 加载失败自动回落到 [fallbackIcon]（保留素材库彩色图标原色）；
 * - 视频播放角标；
 * - 可选的点击预览。
 */
@Composable
fun MediaThumbnail(
    model: Any?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    cornerRadius: Dp = 8.dp,
    contentDescription: String? = null,
    placeholderColor: Color = MiuixTheme.colorScheme.surfaceContainerHigh,
    fallbackIcon: Int? = null,
    videoBadge: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val hasModel = when (model) {
        null -> false
        is String -> model.isNotBlank()
        else -> true
    }
    var failed by remember(model) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(placeholderColor)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (hasModel && !failed) {
            AsyncImage(
                model = model,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
            if (videoBadge) {
                VideoBadge()
            }
        } else if (fallbackIcon != null) {
            MiuixIcon(
                painter = painterResource(fallbackIcon),
                contentDescription = contentDescription,
                tint = Color.Unspecified,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun VideoBadge() {
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        MiuixIcon(
            imageVector = remember {
                MiuixIcons.Symbol.Start.toImageVector(
                    weight = SymbolWeights.Light,
                    defaultSize = 12.dp,
                )
            },
            contentDescription = "播放",
            tint = Color.White,
            modifier = Modifier.size(12.dp),
        )
    }
}

/**
 * 紧凑标签（类型徽标、平台徽标、画质徽标）。
 *
 * 规范：水平 `10.dp` / 垂直 `6.dp` 内边距，可选 `16.dp` 图标，
 * 图标与文字间距 `4.dp`，文字用 `footnote1` 角色。
 */
@Composable
fun CompactTag(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MiuixTheme.colorScheme.secondaryContainer,
    contentColor: Color = MiuixTheme.colorScheme.onSecondaryContainer,
    icon: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        icon?.invoke()
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 列表空状态（下载页 / 转换记录页共用）。
 *
 * **直接用 Miuix 图标本身**（不再自绘底块）：`FileDownloads` / `Item` 这类
 * VariableSymbol 本身就是一个带圆角方块 + 内部镂空箭头的完整字形；
 * 用 `onSurface` 20% 的灰色着色即可得到参考图那种「灰方块 + 镂空箭头」的效果
 * （箭头处露出页面背景色）。明暗主题会随 `onSurface` 自动反相。
 *
 * - 图标 `defaultSize = 72.dp`：字形里圆角方块占 932/1330 em → 可见方块约 50dp，
 *   对应参考图量到的 166px @ 3.33px/dp ≈ 49.8dp；
 * - 图标下方 9dp 主文案（`title4`，`onSurfaceVariantSummary`）：图标盒子底部自带的
 *   内边距约 10.8dp + 9dp + 文字行首 ≈ 22dp，对齐参考图的 75px ≈ 22.5dp；
 * - 可选的第二行说明（`footnote1`），更小更淡。
 */
@Composable
fun EmptyPlaceholder(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        MiuixIcon(
            imageVector = icon,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.20f),
            modifier = Modifier.size(EmptyIconSize),
        )
        Spacer(Modifier.height(9.dp))
        Text(
            text = title,
            style = MiuixTheme.textStyles.title4,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 空状态 Miuix 图标（VariableSymbol）的绘制尺寸。 */
private val EmptyIconSize: Dp = 72.dp

