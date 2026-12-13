package com.ashcrest.omni.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * `GlassTopAppBar(progressiveBlur = true)` 的自适应开关。
 *
 * ## 结论先写：上一轮的多窗口门控是**误判**，已经移除
 *
 * 上一版用 `Activity.isInMultiWindowMode == true` 直接关掉渐进式模糊，理由是
 * 「小窗 / 分屏下 band 的裁剪区与顶栏可见范围对不齐，会把下方内容生硬截断」。
 * 重新对着 rc06 源码复核后，这个推断站不住：
 *
 * 1. band 的高度上限**不是**「systemBars + 常量」这种与窗口无关的公式，
 *    `GlassTopAppBar.kt` 的 `GlassTopAppBarLayout` 是：
 *
 *    ```kotlin
 *    val foreground = measurables[1].measure(...)          // 先量顶栏前景
 *    val height = constraints.constrainHeight(foreground.height)
 *    val coveredHeight = if (useCollapseProgress && scrollBehavior != null) {
 *        // 折叠进度分支：height + heightOffsetLimit - heightOffset，下界是
 *        // CollapsedHeight + bottomContentHeight
 *    } else {
 *        maxOf(height, topInsets.getTop(this) + CollapsedHeight + bottomContentHeight)
 *    }
 *    val bandHeight = (coveredHeight + gradientOverhang).fastRoundToInt()
 *    layout(width, height) { background.placeRelative(0, 0); foreground.placeRelative(0, 0) }
 *    ```
 *
 *    注意第一个分支（本项目的所有页面都命中它：`expandable = true` 且传了
 *    `scrollBehavior`）里 band 高度**跟随顶栏自身高度**变化，
 *    与「窗口有多高」无关；第二个分支才用到 `topInsets`，
 *    而它的取值仍然以 `height` 为下界。也就是说 band 最多比顶栏高出一个
 *    `bandOverhang`（10dp），不存在「band 远高于顶栏、一直画到内容中间」的情况。
 * 2. 真正裁切 band 的是 `miuix-blur` 的 `layoutLayerBlock`（`clip = true` +
 *    `RectangleShape`）与 `SharpBandOverlay` 的 `clipRect(bandLeft, bandTop, bandRight, bandBottom)`，
 *    两者的矩形都等于 band 自身尺寸 —— 不会越界到内容里。
 * 3. 参照实现 Mishka 的 `AdaptiveTopAppBar` 也是无条件 `progressiveBlur = blurEnabled`，
 *    **没有任何窗口形态门控**，分屏 / 小窗下照常开启。
 *
 * 所以「小窗丢模糊」的直接原因就是那道门控本身。本次把它删掉，恢复全窗口开启。
 *
 * ## 保留的唯一降级：极端小窗口（< 200dp 高）
 *
 * 这不是修复，只是**兜底**：当窗口高度不足 200dp 时，顶栏（展开态约 100dp）
 * 加上 10dp band 会占掉半个以上窗口，视觉上确实会糊成一片。
 * 该阈值刻意压到极低，普通分屏（高度通常 ≥ 340dp）与常见自由窗口都不会命中；
 * 命中时只降级 `progressiveBlur`，`backdrop` 仍然照传、玻璃按钮材质不变，
 * 顶栏回落到 `bandBrush` 渐变带。
 *
 * ## 判定为何用 `screenHeightDp`
 *
 * `LocalConfiguration.screenHeightDp` 在 Android 12+ 按**窗口**上报，
 * 分屏 / 小窗会直接体现为很小的值；设置里的「界面缩放」只改 `LocalDensity`，
 * 不影响它，所以判定不会随缩放漂移。
 */
private const val MinWindowHeightForProgressiveBlurDp = 200

/**
 * 是否允许使用 `GlassTopAppBar` 的渐进式模糊。
 *
 * 页面侧统一写法：
 * ```kotlin
 * val allowProgressiveBlur = rememberAllowProgressiveBlur()
 * ...
 * GlassTopAppBar(progressiveBlur = blurEnabled && allowProgressiveBlur, ...)
 * ```
 *
 * 关闭时**只降级 `progressiveBlur`**：`backdrop` 继续传、玻璃按钮材质不变。
 * 不要顺手把 `backdrop` 也置空，那会连带把玻璃按钮的采样一起关掉。
 */
@Composable
fun rememberAllowProgressiveBlur(): Boolean {
    // Configuration 实例在转屏 / 进出分屏 / 拖动窗口尺寸时会被替换，读取值随组合自动更新
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    return allowProgressiveBlur(screenHeightDp = screenHeightDp)
}

/** 纯函数形式，便于单测与在非 Composable 处复用。 */
internal fun allowProgressiveBlur(screenHeightDp: Int): Boolean {
    // screenHeightDp <= 0 属于异常 / 未就绪状态，此时不做判断（宁可开，也不要在正常窗口下误关）
    val tooShort = screenHeightDp in 1 until MinWindowHeightForProgressiveBlurDp
    return !tooShort
}
