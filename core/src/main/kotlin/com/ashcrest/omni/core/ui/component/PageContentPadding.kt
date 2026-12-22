package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 页面滚动容器的顶部间距：顶栏（含其 `bottomContent`）与首张卡片之间的统一距离。
 *
 * ## 为什么要统一
 *
 * 这个间距此前每个页面各自手写：媒体页（`DownloadScreen`）、转换页（`ConvertScreen`）
 * 修过（`innerPadding.calculateTopPadding() + 12.dp`），其他页面要么漏加、要么靠临时手调，
 * 导致「顶部卡片与标题贴太近」反复出现。现在统一由这里定义，
 * **所有页面都必须使用 [pageTopPadding]，不要再自己写 `calculateTopPadding()`**。
 *
 * 取值依据：Miuix 规范里分组卡片与标题/顶栏的外部间距是 `12.dp`，
 * 媒体页与转换页实际验证过的值也是 `12.dp`。
 * 注意 `SettingsGroup` 自己已带 `bottomPadding = GroupGutter(12.dp)`，
 * 所以这里的 12.dp 只补顶部，不会重复。
 */
val PageTopCardGap: Dp = 12.dp

/**
 * 顶栏下方内容的第一行应该留出的总顶部间距。
 *
 * 用法：
 * ```
 * contentPadding = PaddingValues(
 *     top = pageTopPadding(innerPadding),
 *     bottom = innerPadding.calculateBottomPadding(),
 *     start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
 *     end = innerPadding.calculateEndPadding(layoutDirection),
 * )
 * ```
 *
 * @param innerPadding `Scaffold` 提供的内边距（已含系统栏 inset 与顶栏高度）
 */
fun pageTopPadding(innerPadding: PaddingValues): Dp =
    innerPadding.calculateTopPadding() + PageTopCardGap
