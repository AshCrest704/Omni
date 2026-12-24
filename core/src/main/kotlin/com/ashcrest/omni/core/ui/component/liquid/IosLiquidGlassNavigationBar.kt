// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package com.ashcrest.omni.core.ui.component.liquid

// Adapted from Kyant0/AndroidLiquidGlass — https://github.com/Kyant0/AndroidLiquidGlass (Apache 2.0).

// Apache-2.0；Omni 侧仅做参数形态适配（NavigationItem -> GlassNavigationItem）。

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.TAU
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import top.yukonga.miuix.kmp.material.sensor.rememberDeviceTilt
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val LocalIosTabScale = staticCompositionLocalOf { { 1f } }

private val iosIndicatorSpecular: EdgeStroke = EdgeStroke(
    width = 1.dp,
    bevel = 2.0.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(
        x = 0.5f,
        y = -0.3f,
        z = -0.05f,
        color = Color.White,
        intensity = 1f,
    ),
    secondary = EdgeLightSource(
        x = 0.5f,
        y = 0.8f,
        z = -0.5f,
        color = Color.White,
        intensity = 0.4f,
    ),
    peak = EdgePeak.Axial,
)

// 与 HighlightStyle.kt 的 LIGHT_REF 保持同步。
private const val LIGHT_REF_X = 0.5f
private const val LIGHT_REF_Y = 0.7f
private const val GRAVITY_DIR_THRESHOLD_SQ = 0.01f // |g_xy| > 0.1，约 6° 倾斜

// 重力方向角量化步进（3°）：小于一个步进的方向变化肉眼不可辨，不值得一次重绘。
private val GRAVITY_ANGLE_STEP_RAD = (TAU / 120).toFloat()

/**
 * 返回屏幕平面内重力方向角（弧度，已量化到 3° 步进）的 [State]。
 *
 * 刻意只返回 State 而不在组合期读值：传感器以约 50Hz 无节流写入 tilt 快照状态，
 * 若在组合期读取，失效会上浮到整个调用方作用域造成每 tick 重组。消费方应把
 * `State.value` 的读取下沉到 drawBackdrop 的 highlight lambda 内（绘制阶段求值），
 * 让传感器更新只触发 draw 失效；computedStateOf 的等值去重再把 draw 失效频率
 * 从传感器速率降到方向真正跨过量化步进时。
 */
@Composable
private fun rememberQuantizedGravityAngle(): State<Float> {
    val tiltState = rememberDeviceTilt()
    return remember(tiltState) {
        computedStateOf {
            val tilt = tiltState.value
            val gx = tilt.gravityX
            val gy = tilt.gravityY
            val gMagSq = gx * gx + gy * gy
            if (gMagSq > GRAVITY_DIR_THRESHOLD_SQ) {
                (atan2(gy, gx) / GRAVITY_ANGLE_STEP_RAD).roundToInt() * GRAVITY_ANGLE_STEP_RAD
            } else {
                // 近水平放置时屏幕平面内的重力分量方向不稳定，固定指向 (0, -1)
                (-TAU / 4).toFloat()
            }
        }
    }
}

/** 由量化后的重力方向角计算双峰高光的主次光源位置，并在其上叠加 [extraDegrees] 的额外旋转。 */
@Composable
private fun rememberGravityRotatedStroke(
    base: EdgeStroke,
    extraDegrees: Float,
): State<EdgeStroke> {
    val gravityAngle = rememberQuantizedGravityAngle()
    return remember(gravityAngle, base, extraDegrees) {
        computedStateOf {
            val rad = gravityAngle.value + (extraDegrees * (TAU / 360)).toFloat()
            val opposite = rad + (TAU / 2).toFloat()
            base.copy(
                primary = base.primary.copy(
                    x = LIGHT_REF_X + cos(rad),
                    y = LIGHT_REF_Y + sin(rad),
                ),
                secondary = base.secondary.copy(
                    x = LIGHT_REF_X + cos(opposite),
                    y = LIGHT_REF_Y + sin(opposite),
                ),
            )
        }
    }
}

/**
 * iOS 风格液态玻璃悬浮底栏。
 *
 * ## 与 HyperOS 版（`GlassNavigationBar`）的差异
 *
 * - **整条胶囊内自带左右留白**（`preferredHorizontalPadding`，带标签 44dp / 无标签 60dp），
 *   由 `BoxWithConstraints` 依据可用宽度自适应收窄。因此调用方**不要**再额外加
 *   `padding(horizontal = 24.dp)`，否则会双重收窄、胶囊变得过窄。
 * - 选中指示器是**独立一层折射玻璃**（`lens` 折射 + 按压内阴影 + 色散），
 *   拖动时跟手并随速度做 squash/stretch，而不是简单的位置插值。
 * - 底部留白由 [rememberLiquidNavBottomPadding] 提供，参与布局高度。
 *
 * ## 参数
 *
 * @param items 目的地列表；用 Miuix 的 [GlassNavigationItem]（`icon` + `label`）
 * @param selectedIndex 当前选中项
 * @param onSelect 点击/拖动落定时回调最终索引
 * @param backdrop 采样源。`null` 或 [isBlurActive] 为 `false` 时退化为纯色填充，
 *   不进行玻璃采样
 * @param isBlurActive 是否启用玻璃/模糊管线
 * @param isDark 深色模式；只影响投影与指示器底色，**不依赖 Monet 是否开启**
 * @param showLabels 是否显示图标下方文字
 * @param contentWidthFraction 胶囊内容宽度的缩放比例（1f = 原始宽度）。
 *   一级页 Tab 数变化时由调用方按 Tab 数 / 基准 Tab 数 传入，让底栏总长同比缩短；
 *   只在原始胶囊宽度基础上缩放，不改变组件内部的最小触摸宽度约束。
 * @param modifier 应用在最外层 Column 上
 */
@Composable
fun IosLiquidGlassNavigationBar(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    isBlurActive: Boolean,
    isDark: Boolean,
    showLabels: Boolean,
    contentWidthFraction: Float = 1f,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val pillShape = remember { CircleShape }
    val accentColor = MiuixTheme.colorScheme.primary
    val tabContentColor = MiuixTheme.colorScheme.onSurface
    val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
    val containerColor = if (isBlurActive) surfaceContainer.copy(alpha = 0.4f) else surfaceContainer

    val tabsBackdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()
    val tabsCount = items.size

    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    var totalWidthPx by remember { mutableFloatStateOf(0f) }

    val offsetAnimation = remember { Animatable(0f) }
    val rubberBandPx = with(density) { 4.dp.toPx() }
    val panelOffset by remember(rubberBandPx) {
        computedStateOf {
            if (totalWidthPx == 0f) {
                0f
            } else {
                val fraction = (offsetAnimation.value / totalWidthPx).coerceIn(-1f, 1f)
                rubberBandPx * fraction.sign * EaseOut.transform(abs(fraction))
            }
        }
    }

    var currentIndex by remember { mutableIntStateOf(selectedIndex) }
    val onItemClickUpdated by rememberUpdatedState(onSelect)

    fun indexAt(positionX: Float): Int {
        if (tabWidthPx == 0f) return currentIndex
        val horizontalPaddingPx = with(density) { 4.dp.toPx() }
        val logicalX = if (isLtr) positionX else totalWidthPx - positionX
        return ((logicalX - horizontalPaddingPx) / tabWidthPx)
            .toInt()
            .coerceIn(0, tabsCount - 1)
    }

    val dampedDrag = remember(animationScope, tabsCount, density, isLtr) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..(tabsCount - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 78f / 56f,
            canDrag = { offset ->
                offset.x in 0f..totalWidthPx
            },
            onDragStarted = { position -> updateValue(indexAt(position.x).toFloat()) },
            onDragStopped = {
                val targetIndex = targetValue.roundToInt().coerceIn(0, tabsCount - 1)
                if (currentIndex != targetIndex) {
                    currentIndex = targetIndex
                    onItemClickUpdated(targetIndex)
                }
                updateValue(targetIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDragCancelled = {
                updateValue(currentIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDrag = { _, dragAmount ->
                if (tabWidthPx > 0f && dragAmount.x != 0f) {
                    updateValue(
                        (targetValue + dragAmount.x / tabWidthPx * if (isLtr) 1f else -1f)
                            .coerceIn(0f, (tabsCount - 1).toFloat()),
                    )
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            },
        )
    }

    LaunchedEffect(selectedIndex) {
        if (currentIndex != selectedIndex) {
            currentIndex = selectedIndex
            dampedDrag.animateToValue(selectedIndex.toFloat())
        }
    }

    fun activateTab(index: Int) {
        if (index !in 0 until tabsCount) return
        if (currentIndex != index) {
            currentIndex = index
            onItemClickUpdated(index)
        }
        dampedDrag.animateToValue(index.toFloat())
    }

    // dampedDrag 必须在 remember 键里：density 变化（如 DPI 缩放调整）会重建 dampedDrag，
    // 若本实例存活，position lambda 捕获的仍是旧 dampedDrag（其 value 已冻结）与旧 panelOffset
    // 委托，按压高亮不再跟手；以 dampedDrag 身份为键重建可同时刷新这两处捕获。
    val interactiveHighlight = remember(animationScope, tabWidthPx, dampedDrag) {
        InteractiveHighlight(
            animationScope = animationScope,
            position = { layerSize, _ ->
                Offset(
                    x = if (isLtr) {
                        (dampedDrag.value + 0.5f) * tabWidthPx + panelOffset
                    } else {
                        layerSize.width - (dampedDrag.value + 0.5f) * tabWidthPx + panelOffset
                    },
                    y = layerSize.height / 2f,
                )
            },
        )
    }

    // 仅持有 State，不在组合期读值；在下方 onDrawFront（绘制阶段）内消费，
    // 使传感器更新只触发 draw 失效而非整个导航栏作用域的重组。
    val baseStroke = rememberGravityRotatedStroke(iosIndicatorSpecular, extraDegrees = -45f)
    val pillStroke = rememberGravityRotatedStroke(iosIndicatorSpecular, extraDegrees = 90f)

    val combinedBackdrop = backdrop?.let { rememberCombinedBackdrop(it, tabsBackdrop) }

    val containerHeight = if (showLabels) 62.dp else 56.dp
    val indicatorHeight = if (showLabels) 54.dp else 48.dp
    val preferredHorizontalPadding = if (showLabels) 44.dp else 60.dp

    val tabsContent: @Composable RowScope.() -> Unit = {
        val tabScale = LocalIosTabScale.current
        items.forEachIndexed { index, item ->
            Column(
                modifier = Modifier
                    .semantics(mergeDescendants = true) {
                        selected = index == currentIndex
                        role = Role.Tab
                        onClick {
                            activateTab(index)
                            true
                        }
                    }
                    .onKeyEvent { event ->
                        val activationKey = event.key == Key.Enter ||
                                event.key == Key.NumPadEnter || event.key == Key.Spacebar
                        if (activationKey) {
                            if (event.type == KeyEventType.KeyUp) activateTab(index)
                            true
                        } else {
                            false
                        }
                    }
                    .focusable()
                    .weight(1f)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val s = tabScale()
                        scaleX = s
                        scaleY = s
                    },
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                horizontalAlignment = CenterHorizontally,
            ) {
                BadgedBox(badge = { item.badge?.invoke() }) {
                    Icon(
                        // 图标尺寸跟随 Miuix 版底栏一起放大（22/24 → 26/28）：
                        // 22.dp 在高 DPI 屏上笔画过细，与「实色图标」的观感差距明显。
                        // 这里必须写死尺寸（`Icon` 会优先用 modifier 的 size），
                        // 因此 Miuix 版 navItems 里的 `defaultSize = 28.dp` 不会自动生效。
                        modifier = Modifier.size(if (showLabels) 26.dp else 28.dp),
                        imageVector = item.icon,
                        // 显示 label 时图标为纯装饰（相邻 label 已描述该项），置 null 避免 TalkBack 重复朗读。
                        contentDescription = if (showLabels) null else (item.contentDescription ?: item.label),
                    )
                }
                if (showLabels) {
                    Text(
                        text = item.label.orEmpty(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    // ## 容器必须全宽
    //
    // `LiquidGlassNavigationBar` 是 `Column(modifier.fillMaxWidth())` ——
    // 强制全宽。这不是多余：下面的 `horizontalCutoutPaddingByValue()` 做挖孔让位时，
    // 计算基准是**容器自己的左缘**。容器一旦不是全宽（比如被 `widthIn` 收窄并居中），
    // 左缘就离开了屏幕左缘，让位量叠加后挖孔区域仍会被玻璃采样区覆盖。
    //
    // `modifier` 里的 `padding(horizontal = …)` 不受影响 —— padding 不改容器
    // 的坐标原点语义，只是内容内缩。宽屏收窄正是靠这个。
    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                // ## 横向缺口：用「读值 + padding」而不是 `windowInsetsPadding`
                //
                // 这个组件是 `Scaffold.bottomBar`。`Scaffold` 会**扣除 bottomBar
                // 已消费的 inset** 再算给内容：
                // - 若这里用 `windowInsetsPadding(...)`，横向缺口被标记为「已消费」，
                //   Scaffold 给内容的 `innerPadding.start` 变成 0，页面不再让位，
                //   内容压到左侧挖孔下；
                // - 若这里**完全不让位**，底栏的布局框从屏幕左缘起算，
                //   玻璃的 `padding = 40dp` 采样区会延伸到挖孔区域，
                //   在挖孔处画出一块半透明模糊，把页面内容糊住
                //   。
                //
                // 解法：**用 `padding()` 消费原始 inset 值，而不是 `windowInsetsPadding()`**。
                // `padding()` 只是布局偏移，不会在 `WindowInsets` 体系里标记消费，
                // 所以 Scaffold 的 `innerPadding` 计算不受影响 ——
                // pager 仍会正常让位一次，底栏自己也站到挖孔右边。
                .horizontalCutoutPaddingByValue()
                .fillMaxWidth()
                .then(rememberLiquidNavBottomPadding()),
        ) {
            // ## 侧边留白（决定胶囊总长度）
            //
            // 原实现只取 `preferredHorizontalPadding`（44dp）作为**固定**留白，
            // 结果在宽屏下 44dp 相对于整屏太窄，胶囊几乎拉满整条
            // 。
            //
            // 用 `FloatingBottomBar` 的方式：
            // `modifier.width(IntrinsicSize.Min)`，让胶囊宽度由**内容固有宽度**决定，
            // 而不是撑满父级。
            //
            // 这里的等价实现：留白随可用宽度**按比例增长**，
            // 保证胶囊宽度不超过 `IosBarMaxContentWidth`。
            // 窄屏时仍退回 `preferredHorizontalPadding`（占屏比本来就合适）。
            val maxContentWidth = IosBarMaxContentWidth.coerceAtMost(maxWidth)
            val proportionalPadding = ((maxWidth - maxContentWidth) / 2).coerceAtLeast(0.dp)
            val basePadding = maxOf(preferredHorizontalPadding, proportionalPadding)
                .coerceAtMost(
                    ((maxWidth - 48.dp * tabsCount - 8.dp) / 2).coerceAtLeast(0.dp),
                )
            // 底栏总长同比缩短：先求出原始胶囊宽度（maxWidth - 两侧留白），
            // 再按比例缩放，反推出新的两侧留白；留白不会小于原始值（只会更窄）。
            val horizontalPadding = if (contentWidthFraction >= 1f) {
                basePadding
            } else {
                val baseCapsuleWidth = (maxWidth - basePadding * 2).coerceAtLeast(0.dp)
                val scaledCapsuleWidth = baseCapsuleWidth * contentWidthFraction
                ((maxWidth - scaledCapsuleWidth) / 2)
                    .coerceAtLeast(basePadding)
                    .coerceAtMost(
                        ((maxWidth - 48.dp * tabsCount - 8.dp) / 2).coerceAtLeast(0.dp),
                    )
            }
            Row(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(horizontalPadding)
                        .height(containerHeight)
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        },
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    CompositionLocalProvider(LocalContentColor provides tabContentColor) {
                        Row(
                            modifier = Modifier
                                .selectableGroup()
                                .onSizeChanged { coords ->
                                    totalWidthPx = coords.width.toFloat()
                                    val contentWidthPx = totalWidthPx - with(density) { 8.dp.toPx() }
                                    tabWidthPx = (contentWidthPx / tabsCount).coerceAtLeast(0f)
                                }
                                .graphicsLayer { translationX = panelOffset }
                                .dropShadow(
                                    shape = pillShape,
                                    shadow = Shadow(
                                        radius = 10.dp,
                                        color = Color.Black,
                                        alpha = if (isDark) 0.2f else 0.1f,
                                    ),
                                )
                                .then(
                                    if (isBlurActive && backdrop != null) {
                                        Modifier.drawBackdrop(
                                            backdrop = backdrop,
                                            shape = { pillShape },
                                            effects = {
                                                padding = maxOf(padding, 40.dp.toPx())
                                                vibrancy()
                                                blur(
                                                    4.dp.toPx(),
                                                    4.dp.toPx(),
                                                )
                                                lens(
                                                    refractionHeight = 24.dp.toPx(),
                                                    refractionAmount = 24.dp.toPx(),
                                                )
                                            },
                                            onDrawFront = {
                                                drawEdgeStroke(
                                                    shape = pillShape,
                                                    stroke = baseStroke.value,
                                                    alpha = 0.75f,
                                                )
                                            },
                                            layerBlock = {
                                                val width = size.width.coerceAtLeast(1f)
                                                val s = lerp(1f, 1f + 16.dp.toPx() / width, dampedDrag.pressProgress)
                                                scaleX = s
                                                scaleY = s
                                            },
                                            onDrawSurface = { drawRect(containerColor) },
                                        )
                                    } else {
                                        Modifier.background(containerColor, pillShape)
                                    },
                                )
                                .then(
                                    if (isBlurActive) {
                                        interactiveHighlight.modifier.then(interactiveHighlight.gestureModifier)
                                    } else Modifier
                                )
                                .then(dampedDrag.modifier)
                                .height(containerHeight)
                                .padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = tabsContent,
                        )
                    }

                    if (isBlurActive && backdrop != null) {
                        CompositionLocalProvider(
                            LocalIosTabScale provides { lerp(1f, 1.2f, dampedDrag.pressProgress) },
                            LocalContentColor provides accentColor,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clearAndSetSemantics {}
                                    .alpha(0f)
                                    .layerBackdrop(tabsBackdrop)
                                    .graphicsLayer { translationX = panelOffset }
                                    .drawBackdrop(
                                        backdrop = backdrop,
                                        shape = { pillShape },
                                        effects = {
                                            vibrancy()
                                            blur(4.dp.toPx(), 4.dp.toPx())
                                            lens(
                                                refractionHeight = 24.dp.toPx(),
                                                refractionAmount = 24.dp.toPx(),
                                            )
                                        },
                                        onDrawSurface = { drawRect(containerColor) },
                                    )
                                    .then(interactiveHighlight.modifier)
                                    .height(indicatorHeight)
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                content = tabsContent,
                            )
                        }
                    }

                    if (tabWidthPx > 0f) {
                        val tabWidthDp = with(density) { tabWidthPx.toDp() }
                        if (isBlurActive && combinedBackdrop != null) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .graphicsLayer {
                                        val singleTabWidth = tabWidthPx
                                        val progressOffset = dampedDrag.value * singleTabWidth
                                        translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                                    }
                                    .drawBackdrop(
                                        backdrop = combinedBackdrop,
                                        shape = { pillShape },
                                        effects = {
                                            val progress = dampedDrag.pressProgress
                                            lens(
                                                refractionHeight = 10.dp.toPx() * progress,
                                                refractionAmount = 14.dp.toPx() * progress,
                                                depthEffect = true,
                                                chromaticAberration = 0.5f,
                                            )
                                        },
                                        onDrawFront = {
                                            drawEdgeStroke(
                                                shape = pillShape,
                                                stroke = pillStroke.value,
                                                alpha = dampedDrag.pressProgress,
                                            )
                                        },
                                        layerBlock = {
                                            scaleX = dampedDrag.scaleX
                                            scaleY = dampedDrag.scaleY
                                            val v = dampedDrag.velocity / 10f
                                            scaleX /= 1f - (v * 0.75f).coerceIn(-0.2f, 0.2f)
                                            scaleY *= 1f - (v * 0.25f).coerceIn(-0.2f, 0.2f)
                                        },
                                        onDrawSurface = {
                                            val progress = dampedDrag.pressProgress
                                            drawRect(
                                                color = if (!isDark) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.1f),
                                                alpha = 1f - progress,
                                            )
                                            drawRect(Color.Black.copy(alpha = 0.03f * progress))
                                        },
                                    )
                                    .innerShadow(shape = pillShape) {
                                        InnerShadow(
                                            radius = 8.dp * dampedDrag.pressProgress,
                                            color = Color.Black.copy(alpha = 0.15f),
                                            alpha = dampedDrag.pressProgress,
                                        )
                                    }
                                    .height(indicatorHeight)
                                    .width(tabWidthDp),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .graphicsLayer {
                                        val progressOffset = dampedDrag.value * tabWidthPx
                                        translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                                    }
                                    .clip(pillShape)
                                    .background(accentColor.copy(alpha = 0.15f), pillShape)
                                    .height(indicatorHeight)
                                    .width(tabWidthDp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                CompositionLocalProvider(LocalContentColor provides accentColor) {
                                    Row(
                                        modifier = Modifier
                                            .clearAndSetSemantics {}
                                            .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                            .requiredWidth(with(density) { (totalWidthPx - 8.dp.toPx()).toDp() })
                                            .height(indicatorHeight)
                                            .graphicsLayer {
                                                val progressOffset = dampedDrag.value * tabWidthPx
                                                translationX = if (isLtr) -progressOffset else progressOffset
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        content = tabsContent,
                                    )
                                }
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .width(horizontalPadding)
                        .height(containerHeight)
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        },
                )
            }
        }
    }
}

/**
 * 横向缺口让位，但**不使用 `windowInsetsPadding`**（不标记 inset 已消费）。
 *
 * ## 为什么需要这个特殊实现
 *
 * 本组件是 `Scaffold.bottomBar`。`Scaffold` 会扣除 bottomBar 已消费的 inset
 * 再计算给内容的 `innerPadding`：
 *
 * - `Modifier.windowInsetsPadding(...)` → 把 inset 标记为已消费
 *   → Scaffold 算给内容的 start 变成 0 → 页面不再让位 → 内容压到挖孔下；
 * - 完全不让位 → 底栏布局从屏幕左缘起算，玻璃 40dp 采样区伸到挖孔区域
 *   → 在挖孔处画出一块半透明模糊，糊住页面内容。
 *
 * 这个函数用 `padding()` **按值**偏移（读原始 inset 数值，但不走
 * `WindowInsets` 的消费语义），两个问题同时解决：
 * 底栏自己站到挖孔右边，而 Scaffold 的 inset 计算不受影响。
 *
 * 只在**宽屏 / 横屏**有意义 —— 竖屏时 displayCutout 与 navigationBars
 * 的横向分量都是 0，等于空操作。
 */
@Composable
private fun Modifier.horizontalCutoutPaddingByValue(): Modifier {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val insets = WindowInsets.displayCutout.union(WindowInsets.navigationBars)
    // `asPaddingValues()` 把 4 个方向的分量一次性转成 Dp（内部处理 RTL）
    val values = insets.asPaddingValues(density)
    val start = with(density) { values.calculateStartPadding(layoutDirection) }
    val end = with(density) { values.calculateEndPadding(layoutDirection) }
    if (start == 0.dp && end == 0.dp) return this
    return this.padding(start = start, end = end)
}

/**
 * 胶囊内容的**最大宽度**。
 *
 * ## 为什么需要这个上限
 *
 * 浮动底栏用 `modifier.width(IntrinsicSize.Min)`，宽度由内容固有宽度
 * 决定，不会随屏幕变宽而无限拉长。本组件是 `fillMaxWidth` 布局，
 * 需要用一个「内容上限」模拟同样效果：
 * 可用宽度超过 [IosBarMaxContentWidth] 时，两侧留白按比例增长，
 * 胶囊保持在这个宽度附近。
 *
 * 320dp 在典型横屏（约 900dp 宽）下让胶囊只占约 36%，
 * 3 个 Tab 时每项仍有 100dp+ 的触摸宽度。
 */
private val IosBarMaxContentWidth = 320.dp
