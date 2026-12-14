package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
