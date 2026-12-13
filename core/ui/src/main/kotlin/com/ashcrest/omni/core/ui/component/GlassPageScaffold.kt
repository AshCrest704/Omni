package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 悬浮底栏占位高度。
 *
 * 作为列表的 `contentPadding.bottom` 使用（滚动内边距），
 * **不要**当成 modifier 的 padding —— 那会把列表整体缩小，
 * 内容永远滚不到底栏下方，玻璃底栏就没有内容可以透出来。
 */
val FloatingBarSpace: Dp = 88.dp

/**
 * 二级页/独立滚动页的底部留白。
 *
 * `24.dp` 呼吸空间 + 系统导航栏 inset。
 * 这是 Miuix 官方示例与 Mishka / Eta 一致采用的收尾间距。
 */
@Composable
fun PageBottomSpacer(modifier: Modifier = Modifier) {
    Spacer(modifier = modifier.height(24.dp).navigationBarsPadding())
}
