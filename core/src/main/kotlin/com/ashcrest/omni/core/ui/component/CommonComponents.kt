package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text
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
 * - `40.dp` 图标盒子 + `8.dp` 圆角，与 Miuix 的 provider/application 行规格一致
 * - 用 `RoundedCornerShape` 而不是 squircle：缩略图是图片，不是交互面，
 *   圆角矩形与模糊遮罩的几何更匹配（squircle 用在交互面上）
 * - 占位色用 `surfaceContainerHigh`，避免加载时出现纯黑块
 */
@Composable
fun MediaThumbnail(
    url: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    cornerRadius: Dp = 8.dp,
    contentDescription: String? = null,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size),
            )
        }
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
 * 视觉参照系统「无内容」占位：
 * - 一个 64dp 的圆角方块（`onSurface` 20% 叠加，明暗主题自动反相），
 *   中间是 `surface` 色的主题图标；
 * - 方块下方一行主文案（`title4`，`onSurfaceVariantSummary`）；
 * - 可选的第二行说明（`footnote1`），更小更淡。
 *
 * 尺寸取 64dp 是基于参考图的比例（图标块约为屏宽的 12%，约等于 3 倍文字高度）；
 * 圆角 18dp 与参考图一致。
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
        Box(
            modifier = Modifier
                .size(EmptyIconBoxSize)
                .clip(RoundedCornerShape(EmptyIconCorner))
                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center,
        ) {
            MiuixIcon(
                imageVector = icon,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.surface,
                modifier = Modifier.size(EmptyIconGlyphSize),
            )
        }
        Spacer(Modifier.height(16.dp))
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

/** 空状态图标方块边长。 */
private val EmptyIconBoxSize: Dp = 64.dp

/** 空状态图标方块圆角。 */
private val EmptyIconCorner: Dp = 18.dp

/** 空状态图标本身的大小（方块内居中）。 */
private val EmptyIconGlyphSize: Dp = 32.dp
