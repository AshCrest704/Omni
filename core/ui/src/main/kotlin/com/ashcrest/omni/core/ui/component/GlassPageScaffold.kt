package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 统一的 Glass 页面骨架（Miuix / HyperOS 玻璃材质）。
 *
 * ## 背景采样链（关键）
 *
 * 1. 内部创建 `backdrop = rememberLayerBackdrop(backgroundColor = surface)`
 * 2. 内容层用 `layerBackdrop(backdrop)` 记录，且**必须同时画背景色**
 * 3. `GlassTopAppBar` 在外层采样这份 backdrop
 *
 * 只记录透明层时，玻璃顶栏采样到「什么都没有」，模糊会变成黑色涂抹块。
 * 这是 Eta / Melox 都踩过并显式处理的坑（它们用 `onDrawUnderlay` 或
 * `backgroundColor` 参数保证采样源不透明）。
 *
 * ## 顶栏玻璃按钮常驻
 *
 * `isContentScrolled` 只驱动标题折叠与按钮材质进度，
 * **不用它门控 backdrop** —— 否则内容不足一屏时（`canScrollBackward` 恒 false）
 * 顶栏按钮会没有玻璃底，表现为「只有长列表才有玻璃」。
 * 因此这里恒传 `isContentScrolled = true`。
 *
 * @param isContentScrolled 保留参数仅为兼容；当前恒按「常驻玻璃」处理，传什么都不影响材质
 * @param contentAlpha 整页内容透明度（0..1）；搜索展开时用它把舞台让给搜索层
 * @param navigationIcon 左侧按钮；`backdrop` 应传给内部的 GlassIconButton
 * @param actions 右侧按钮；同上
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun GlassPageScaffold(
    title: String,
    scrollBehavior: ScrollBehavior,
    modifier: Modifier = Modifier,
    blurEnabled: Boolean = true,
    // 已废弃：玻璃按钮改为常驻后不再需要这个开关。
    // 保留参数只为不破坏既有调用点签名，传任何值都不影响材质。
    isContentScrolled: Boolean = false,
    contentAlpha: () -> Float = { 1f },
    topBarContentModifier: Modifier = Modifier,
    navigationIcon: @Composable (backdrop: Backdrop?) -> Unit = {},
    actions: @Composable RowScope.(backdrop: Backdrop?) -> Unit = { },
    content: @Composable (innerPadding: PaddingValues, backdrop: Backdrop?) -> Unit,
) {
    // 采样源自带不透明底色：单趟不透明填充，避免录制到透明层后玻璃采到黑块。
    // 内容层同时画了 .background(surface)，两道保险。
    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)

    // 玻璃材质常驻：只要有采样源就始终提供，
    // 保证无论列表长短，顶栏按钮都呈现玻璃采样而非纯色填充。
    val sharedBackdrop: Backdrop? = if (blurEnabled) backdrop else null

    Scaffold(
        modifier = modifier,
        // 透明容器：背景由下方 Box 绘制，避免转场时遮住下层页面
        containerColor = Color.Transparent,
        topBar = {
            GlassTopAppBar(
                title = title,
                backdrop = sharedBackdrop,
                // 玻璃按钮常驻：isContentScrolled 只驱动按钮材质进度，不门控 backdrop。
                // 传常量 true，内容不足一屏（无法真正滚动）时按钮也带玻璃底。
                isContentScrolled = true,
                scrollBehavior = scrollBehavior,
                // 渐进式模糊：需要非空 backdrop + 运行时 shader 支持
                progressiveBlur = blurEnabled,
                contentModifier = topBarContentModifier,
                navigationIcon = { navigationIcon(sharedBackdrop) },
                actions = { this.actions(sharedBackdrop) },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MiuixTheme.colorScheme.surface),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = contentAlpha() },
            ) {
                content(innerPadding, sharedBackdrop)
            }
        }
    }
}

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
