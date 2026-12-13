package com.ashcrest.omni.core.ui.component.liquid

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.State
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.sensor.rememberDeviceTilt
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailState
import top.yukonga.miuix.kmp.material.GlassStyles
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * iOS 液态玻璃风格的宽屏侧边导航栏。
 *
 * ## 为什么不自己画一个
 *
 * 侧边栏的复杂度不在于「画一个圆角矩形」，而在于：
 * - **展开 / 折叠的 morph 动画**（宽度、圆角、行布局三者的连续插值）
 * - 折叠态的**居中胶囊**定位与行飞行动画
 * - 逐行图标的**非线性位移**（每一行从列位置飞到胶囊槽位）
 * - 面板的**缺口 / 系统栏 inset** 处理
 * - 无障碍语义、点击热区、滚动
 *
 * 这些 `GlassNavigationRail` 已经完整实现。复用它、只替换**视觉参数**
 * （材质 / 描边 / 阴影 / 指示器），既得到 iOS 观感，又不重复实现一遍动画逻辑。
 *
 * ## 与默认（HyperOS）版侧边栏的差异
 *
 * | 方面 | HyperOS 版 | iOS 版（本组件） |
 * |---|---|---|
 * | 面板材质 | `puredThinGlass`（默认） | `dialogGlass`（更厚、更接近 iOS 的磨砂） |
 * | 选中指示器 | 主题色 tint（6%~12%） | **主色实心**（与 iOS 底栏的一致） |
 * | 阴影 | `GlassShadows.Float` | 更轻，贴近 iOS 的悬浮胶囊 |
 *
 * 之所以选 `dialogGlass` 而不是新的材质：iOS 底栏的观感是「厚磨砂 + 强折射」，
 * Miuix 现有材质里 `dialogGlass` 最接近；`puredThinGlass` 太薄、透得像一层薄膜。
 *
 * @param items 导航项（与底栏 / 默认侧边栏共用同一份 `GlassNavigationItem`）
 * @param selectedIndex 当前选中项
 * @param onSelect 点击回调
 * @param backdrop 玻璃采样源；`null` 时退化为纯色填充
 * @param state 展开/折叠状态（与默认侧边栏共用同一个 `rememberGlassNavigationRailState`，
 *   这样在设置里来回切风格时展开态能保持）
 */
@Composable
fun IosLiquidGlassNavigationRail(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop?,
    state: GlassNavigationRailState,
    modifier: Modifier = Modifier,
) {
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val accent = MiuixTheme.colorScheme.primary

    // iOS 观感靠 `style`（玻璃管线：折射 / 边缘 / 高光），**不传 material**。
    //
    // ## 为什么不传 material（踩过的坑）
    //
    // `material: GlassMaterial?` 的语义是「面板自己的本体材质」，它只有
    // `blurRadius` + 三层混色（见 `GlassMaterials.dialogGlass`），**不含折射**。
    // 一旦传了它，`glassPanel` 就用它替代整套 `GlassStyle` 管线 ——
    // 结果是一块「压暗的磨砂矩形」，完全失去液态玻璃的折射与边缘高光
    // （用户反馈的「iOS 风格侧边栏没有液态玻璃效果」）。
    //
    // 传 `null` 时（`GlassNavigationRail` 的文档明说 "null omits explicit material"），
    // 面板回退到 `style` 指定的完整管线，与竖屏 iOS 底栏的 `lens()` 折射同一套实现。
    //
    // `Bold` 变体比默认的 `Regular` 更强：`blend.amount` 0.5 vs 0.2、
    // `blur.small` 40 vs 36、`inner.tintStrength` 2.0 vs 1.0 ——
    // 观感更接近 iOS 液态玻璃的「厚而有透光」。
    val glassStyle = remember(isDark) {
        GlassStyles.forTheme(
            isDark = isDark,
            light = GlassStyles.CommonMediumBoldLight,
            dark = GlassStyles.CommonMediumBoldDark,
        )
    }

    // 边缘高光（specular）：与竖屏 iOS 底栏同一套 `iosIndicatorSpecular` 参数，
    // 并跟随设备倾斜做重力旋转 —— 这是「液态」感最明显的来源。
    //
    // 竖屏底栏里光源方向会随重力在屏幕平面内旋转（倾斜手机时高光沿边缘滑动）；
    // 侧边栏复用同一个 `rememberGravityRotatedStroke`，保证横竖屏观感一致。
    val railStroke by rememberRailStroke(iosRailSpecular, extraDegrees = 0f)

    GlassNavigationRail(
        items = items,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        backdrop = backdrop,
        state = state,
        modifier = modifier.fillMaxSize(),
        // 关键：null 让 Rail 用完整 GlassStyle 管线（含折射），而不是被 material 覆盖
        material = null,
        style = glassStyle,
        // 重力跟随的边缘高光
        stroke = railStroke,
        // 选中项用主色，与竖屏 iOS 底栏的强调色一致
        selectedColor = accent,
        unselectedColor = MiuixTheme.colorScheme.onSurface,
        indicatorColor = accent.copy(alpha = if (isDark) 0.20f else 0.12f),
        indicatorPressedColor = accent.copy(alpha = if (isDark) 0.30f else 0.20f),
        labelStyle = MiuixTheme.textStyles.body1,
    )
}

/**
 * 侧边栏面板的边缘高光参数。
 *
 * 数值对齐竖屏 iOS 底栏的 `iosIndicatorSpecular`：
 * 极细的白色描边（1dp）+ 低透明度（0.12）+ 单个主光源。
 * 主光源方向会在 [rememberGravityRotatedStroke] 里按重力实时重写。
 */
private val iosRailSpecular = EdgeStroke(
    width = 1.dp,
    bevel = 2.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(
        x = 0.5f,
        y = -0.3f,
        z = -0.05f,
        color = Color.White,
        intensity = 1f,
    ),
    // 副光源：与竖屏底栏一致，给对侧边缘一点弱反光，避免「只有一边亮」的割裂感
    secondary = EdgeLightSource(
        x = 0.5f,
        y = 0.8f,
        z = -0.5f,
        color = Color.White,
        intensity = 0.4f,
    ),
    peak = EdgePeak.Axial,
)

/**
 * 边缘高光跟随设备倾斜旋转。
 *
 * 与竖屏 iOS 底栏的 `rememberGravityRotatedStroke` 同一套做法，
 * 但不能直接复用（那个是 `private`、且入了 `iosIndicatorSpecular` 的参数），
 * 这里独立实现一份，只服务侧边栏。
 *
 * ## 两个关键约束（踩过）
 *
 * 1. **不能在组合期读 `state.value`**：传感器以约 50Hz 写入，组合期读会让
 *    整个侧边栏每 tick 重组。所以返回 `State`，由 `glassPanel` 在 draw 阶段求值。
 * 2. **必须量化角度**：不量化时几乎每帧角度都变，draw 失效频率等于传感器速率。
 *    量化到约 3°（0.0524 rad）后，只有方向真正跨过步进才失效。
 */
@Composable
private fun rememberRailStroke(
    base: EdgeStroke,
    extraDegrees: Float,
): State<EdgeStroke> {
    val tiltState = rememberDeviceTilt()
    val angle = remember(tiltState) {
        computedStateOf {
            val tilt = tiltState.value
            val gx = tilt.gravityX
            val gy = tilt.gravityY
            if (gx * gx + gy * gy > GRAVITY_THRESHOLD_SQ) {
                (atan2(gy, gx) / GRAVITY_STEP_RAD).roundToInt() * GRAVITY_STEP_RAD
            } else {
                // 近水平放置时平面内重力方向不稳定，固定朝上
                (-PI / 2).toFloat()
            }
        }
    }
    return remember(angle, base, extraDegrees) {
        computedStateOf {
            val rad = angle.value + (extraDegrees * (PI / 180)).toFloat()
            val opposite = rad + PI.toFloat()
            base.copy(
                primary = base.primary.copy(
                    x = LIGHT_REF + cos(rad),
                    y = LIGHT_REF + sin(rad),
                ),
                secondary = base.secondary.copy(
                    x = LIGHT_REF + cos(opposite),
                    y = LIGHT_REF + sin(opposite),
                ),
            )
        }
    }
}

/** 光源参考点（与竖屏底栏的 `LIGHT_REF_X/Y` 一致，取面板中心）。 */
private const val LIGHT_REF = 0.5f

/** 重力方向量化步进：约 3°。 */
private const val GRAVITY_STEP_RAD = 0.0524f

/** 平面内重力分量平方阈值：低于此值认为设备接近水平，方向不可靠。 */
private const val GRAVITY_THRESHOLD_SQ = 0.04f