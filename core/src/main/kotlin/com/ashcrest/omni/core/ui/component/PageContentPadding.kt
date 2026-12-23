package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp

/**
 * 页面滚动容器的顶部间距：就是顶栏（含其 `bottomContent`）的总高度。
 *
 * 对照 Miuix 官方示例（`GlassPage` / `SettingsPage`）：
 * `LazyColumn(contentPadding = pageContentPadding(innerPadding))` 的 top **只有**
 * `innerPadding`，不再额外加一个固定值；与顶栏的留白由第一项自己负责：
 *
 * - 第一项是 `SmallTitle`（`SettingsGroup(title = …)`）：`SmallTitle` 自带
 *   `PaddingValues(28.dp, 8.dp)`，那 8.dp 就是顶部留白；
 * - 第一项是无标题卡片组：卡片自己带 `padding(top = GroupGutter)`（12.dp），
 *   或者像 `SettingsPage` 的 `groupedCardItems(outerTopPadding = 12.dp)` 那样由首组负责；
 * - 顶栏自身还有 `TopAppBarDefaults.LargeTitleBottomPadding`（4.dp）在 `innerPadding` 里。
 *
 * 之前这里的实现是 `innerPadding + 12.dp`，结果和第一项自带的 8 / 12.dp 叠加成
 * 28~32.dp，页面顶栏 / 标题下面空出一大截（用户反馈「离得太远」）。
 * 现在只返回 `innerPadding.calculateTopPadding()`，与 Miuix 示例一致。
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
    innerPadding.calculateTopPadding()
