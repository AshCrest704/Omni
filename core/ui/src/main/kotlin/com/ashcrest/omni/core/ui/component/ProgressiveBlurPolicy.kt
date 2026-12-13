package com.ashcrest.omni.core.ui.component

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/**
 * 小窗 / 分屏下「渐进式模糊」的**防御性规避**开关。
 *
 * ## 这不是修复，是规避
 *
 * Miuix rc06 的 `GlassTopAppBar(progressiveBlur = true)` 并不直接画「顶栏高度的模糊」，
 * 而是先算出一条 band 再把它当独立背景测量、绘制，关键几步都在
 * `GlassTopAppBar.kt` 的 `GlassTopAppBarLayout` 里：
 *
 * ```kotlin
 * val height = constraints.constrainHeight(foreground.height)     // 顶栏前景高度
 * val coveredHeight = maxOf(height, topInsets.getTop(this) + CollapsedHeight + bottomContentHeight)
 * val bandHeight = (coveredHeight + gradientOverhang.toPx()).fastRoundToInt()
 * val background = measurables[0].measure(Constraints.fixed(width, bandHeight))
 * layout(width, height) { background.placeRelative(0, 0); foreground.placeRelative(0, 0) }
 * ```
 *
 * 要注意两点：
 * 1. band 的**高度上限来自 `WindowInsets.systemBars` 与常量**，而不是「当前窗口实际高度」；
 * 2. band 以固定尺寸贴在 `(0, 0)`，Compose 默认不裁剪越界子节点，
 *    于是 band 的真实绘制范围与顶栏自身高度并不绑定。
 *
 * 窗口变矮（分屏 / 小窗 / 自由窗口）时，这两点会一起失效：band 的裁剪区
 * （`progressiveTextureBlur` 内部 `clip = true` 的图层轮廓 + `SharpBandOverlay` 的
 * `clipRect(bandLeft, bandTop, bandRight, bandBottom)`）不再和「顶栏可见范围」对齐，
 * 表现就是用户截图里那条**把下方内容生硬截断**的边界。
 *
 * 官方修复要等 Miuix 侧把 band 的高度改为以窗口/宿主约束为准，
 * 所以在不 fork 上游的前提下，这里做**降级**：检测到多窗口形态时关闭
 * `progressiveBlur`，退化为「普通玻璃顶栏 + 渐变 band」（`bandBrush` 仍在，
 * 观感几乎无损，只是少了 32dp 的实blur渐变）。
 *
 * ## 判定条件（两道，任一命中即关闭）
 *
 * 1. **`Activity.isInMultiWindowMode == true`** —— 分屏 / 自由窗口的精确信号。
 *    由 [LocalContext] 逐层解包 `ContextWrapper` 找到 Activity 后读取。
 * 2. **`LocalConfiguration.screenHeightDp < 340`** —— 兜底。
 *    `screenHeightDp` 在分屏下就是**本应用窗口**的高度（Android 12+ 的
 *    `Configuration` 按窗口上报），所以小窗会直接体现为极小的值；
 *    该阈值刻意压得很低，只兜住「真正的极小窗口」以及「取不到 Activity」的场景，
 *    不会误伤横屏手机（常见横屏高度 360~480dp）。
 *
 * 注意：设置里的「界面缩放」只改 `LocalDensity`，不影响 `screenHeightDp`，
 * 因此这个判定不会随缩放漂移。
 */
private const val MinWindowHeightForProgressiveBlurDp = 340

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
 * 关闭时**只降级 `progressiveBlur`**：`backdrop` 继续传、玻璃按钮材质不变，
 * 顶栏回落到 `bandBrush` 渐变带 —— 不要顺手把 `backdrop` 也置空，
 * 那会连带把玻璃按钮的采样一起关掉。
 */
@Composable
fun rememberAllowProgressiveBlur(): Boolean {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    // 用 configuration 作为 remember key：进出分屏 / 改变窗口尺寸都会换一个新的
    // Configuration 实例，届时重读一次 isInMultiWindowMode。
    val inMultiWindowMode = remember(configuration, context) {
        context.findActivity()?.isInMultiWindowMode == true
    }
    return allowProgressiveBlur(
        screenHeightDp = configuration.screenHeightDp,
        isInMultiWindowMode = inMultiWindowMode,
    )
}

/**
 * 纯函数形式的判定，便于单测与在非 Composable 处复用。
 */
internal fun allowProgressiveBlur(
    screenHeightDp: Int,
    isInMultiWindowMode: Boolean,
): Boolean {
    // screenHeightDp <= 0 属于异常/未就绪状态，此时不做判断（宁可开，也不要在正常全屏下误关）
    val tooShort = screenHeightDp in 1 until MinWindowHeightForProgressiveBlurDp
    return !isInMultiWindowMode && !tooShort
}

/** 从 [LocalContext] 逐层解包出 Activity；解不到时返回 null（预览、测试等场景）。 */
private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
