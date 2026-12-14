package com.ashcrest.omni.feature.settings

import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.datastore.ThemeMode
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import com.ashcrest.omni.core.ui.theme.MonetAccent
import com.ashcrest.omni.core.ui.theme.MonetColorSpecOption
import com.ashcrest.omni.core.ui.theme.parsePaletteStyle
import com.ashcrest.omni.core.ui.theme.rememberIllustrationColors
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle
import kotlin.math.roundToInt

/** 界面缩放下限（与 SettingsRepository.setUiScale 的 coerceIn 保持一致） */
private const val MinUiScale = 0.8f

/** 界面缩放上限 */
private const val MaxUiScale = 1.3f

/** 悬浮底栏样式落盘值；与 core/ui 的 BottomBarStyle.DEFAULT.storage 对齐 */
private const val BOTTOM_BAR_DEFAULT = "Glass"
private const val BOTTOM_BAR_IOS = "iOS"

private val BottomBarItems = listOf("默认", "iOS")
private val BottomBarValues = listOf(BOTTOM_BAR_DEFAULT, BOTTOM_BAR_IOS)

/** Monet 强调色：9 项（跟随壁纸 + 8 个种子色），顺序即落盘索引 */
private val AccentOptions: List<MonetAccent> = MonetAccent.entries
private val AccentItems: List<String> = AccentOptions.map { it.label }

/** 调色板风格：Miuix `ThemePaletteStyle` 的全部枚举，落盘值为枚举名 */
private val PaletteStyles: List<ThemePaletteStyle> = ThemePaletteStyle.entries
private val PaletteItems: List<String> = PaletteStyles.map { paletteStyleLabel(it) }

/** 色彩规范：2021 / 2025 */
private val ColorSpecOptions: List<MonetColorSpecOption> = MonetColorSpecOption.entries
private val ColorSpecItems: List<String> = ColorSpecOptions.map { it.label }

/**
 * 调色板风格的中文名。
 *
 * 覆盖 Miuix `ThemePaletteStyle` 的**全部**枚举（core/ui 的 `PaletteStyleOption`
 * 只翻译了其中 5 个，这里补齐剩余 5 个，保证下拉里不会出现英文枚举名）。
 */
private fun paletteStyleLabel(style: ThemePaletteStyle): String = when (style) {
    ThemePaletteStyle.TonalSpot -> "柔和"
    ThemePaletteStyle.Neutral -> "中性"
    ThemePaletteStyle.Vibrant -> "鲜艳"
    ThemePaletteStyle.Expressive -> "表现力"
    ThemePaletteStyle.Rainbow -> "彩虹"
    ThemePaletteStyle.FruitSalad -> "果味"
    ThemePaletteStyle.Monochrome -> "单色"
    ThemePaletteStyle.Fidelity -> "还原"
    ThemePaletteStyle.Content -> "内容取色"
    ThemePaletteStyle.Cmf -> "材质配色"
}

/**
 * 主题设置（二级页）。
 *
 * ## 结构（顺序严格，不可调整）
 *
 * 1. 深浅模式配图（浅色 / 深色两张卡片，点击直接切换）
 * 2. 分类：模式
 *    - 跟随系统
 *    - 纯黑背景（**条件显示**：当前实际处于深色时才出现）
 *    - Monet 动态色彩
 *    - 强调色 / 调色板风格 / 色彩规范（**展开动画**，仅 Monet 开启时出现）
 * 3. 分类：界面
 *    - 模糊
 *    - 界面缩放（行尾显示当前百分比）
 * 4. 分类：导航
 *    - 悬浮底栏
 *    - 预测性返回手势
 *    - 横移返回手势
 *
 * ## 配图的两种形态
 *
 * 配图按 Mishka 的做法用 Compose `Canvas` 绘制：渐变底 + 两张圆角卡片模拟界面。
 * 未开启 Monet 时用固定蓝紫渐变；开启 Monet 时改用当前主题实际解析出的配色，
 * 于是用户能在点开开关之前就看到「开 / 不开」的差别。
 *
 * ## 配图选中框与「跟随系统」
 *
 * 配图只有「浅色 / 深色」两张，而模式有三档。选「跟随系统」时不能两张都不加框
 * （用户会以为没选中任何一项），所以按**系统当前实际深浅**给对应的那张加框 ——
 * 这也正是用户此刻看到的界面。
 */
@Composable
fun ThemeSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings

    // 系统实际深浅：配图选中框、纯黑背景开关的显隐都依赖它
    val systemDark = isSystemInDarkTheme()
    val isDarkNow = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    // 界面缩放：滑块拖拽期间用本地草稿，松手才落盘，
    // 避免每帧写一次 DataStore 触发全应用重组。
    var scaleDraft by remember {
        mutableFloatStateOf((settings.uiScale * 100f).roundToInt().toFloat())
    }
    var showScaleDialog by remember { mutableStateOf(false) }
    val scaleTextState = rememberTextFieldState()

    LaunchedEffect(settings.uiScale) {
        scaleDraft = (settings.uiScale * 100f).roundToInt().toFloat()
    }

    fun commitScale(percent: Float) {
        val clamped = percent.roundToInt()
            .coerceIn((MinUiScale * 100f).roundToInt(), (MaxUiScale * 100f).roundToInt())
        scaleDraft = clamped.toFloat()
        viewModel.setUiScale(clamped / 100f)
    }

    fun openScaleDialog() {
        scaleTextState.setTextAndPlaceCursorAtEnd(scaleDraft.roundToInt().toString())
        showScaleDialog = true
    }

    // ---- 四个下拉行各自独立的锚点状态 ----
    val bottomBarDropdown = rememberDropdownState()
    val accentDropdown = rememberDropdownState()
    val paletteDropdown = rememberDropdownState()
    val colorSpecDropdown = rememberDropdownState()

    val bottomBarIndex = BottomBarValues.indexOf(settings.bottomBarStyle).takeIf { it >= 0 } ?: 0

    // 落盘值可能是历史遗留/未知字符串，统一走 core/ui 的解析函数兜底
    val currentPaletteStyle = parsePaletteStyle(settings.monetPaletteStyle)
    val currentColorSpec = MonetColorSpecOption.fromStorage(settings.monetColorSpec)
    val accentIndex = settings.monetAccent.coerceIn(0, AccentOptions.lastIndex)
    val paletteIndex = PaletteStyles.indexOf(currentPaletteStyle).coerceAtLeast(0)
    val colorSpecIndex = ColorSpecOptions.indexOf(currentColorSpec).coerceAtLeast(0)

    // 大屏（>= 600dp）时配图换横向构图，否则手机上两张大卡片会又高又窄
    val isWideScreen = LocalConfiguration.current.screenWidthDp >= 600

    SettingsPage(
        title = "主题设置",
        onBack = onBack,
        blurEnabled = settings.blurEnabled,
        popups = { backdrop ->
            // 下拉浮层必须留在录制层之外、且始终 composed（靠 show 参数跑离场动画）
            DropdownPopup(
                state = bottomBarDropdown,
                backdrop = backdrop,
                items = BottomBarItems,
                selectedIndex = bottomBarIndex,
                onSelect = { index -> viewModel.setBottomBarStyle(BottomBarValues[index]) },
            )
            DropdownPopup(
                state = accentDropdown,
                backdrop = backdrop,
                items = AccentItems,
                selectedIndex = accentIndex,
                onSelect = viewModel::setMonetAccent,
            )
            DropdownPopup(
                state = paletteDropdown,
                backdrop = backdrop,
                items = PaletteItems,
                selectedIndex = paletteIndex,
                onSelect = { index -> viewModel.setPaletteStyle(PaletteStyles[index].name) },
            )
            DropdownPopup(
                state = colorSpecDropdown,
                backdrop = backdrop,
                items = ColorSpecItems,
                selectedIndex = colorSpecIndex,
                onSelect = { index -> viewModel.setColorSpec(ColorSpecOptions[index].storage) },
            )
        },
        dialogs = { backdrop ->
            UiScaleDialog(
                show = showScaleDialog,
                backdrop = backdrop,
                textState = scaleTextState,
                currentPercent = { scaleDraft },
                onDismiss = { showScaleDialog = false },
                onConfirm = { percent ->
                    commitScale(percent)
                    showScaleDialog = false
                },
            )
        },
    ) {
        // ---- 1. 深浅模式配图 ----
        item(key = "modePreview") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = GroupGutter,
                        top = 8.dp,
                        end = GroupGutter,
                        bottom = GroupGutter,
                    )
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ThemeModePreview(
                    title = "浅色",
                    dark = false,
                    wide = isWideScreen,
                    useMonet = settings.useMonet,
                    accentIndex = settings.monetAccent,
                    paletteStyle = settings.monetPaletteStyle,
                    colorSpec = settings.monetColorSpec,
                    // 跟随系统时按系统实际深浅给对应那张加框
                    isSelected = !isDarkNow,
                    onClick = { viewModel.setThemeMode(ThemeMode.LIGHT) },
                    modifier = Modifier.weight(1f),
                )
                ThemeModePreview(
                    title = "深色",
                    dark = true,
                    wide = isWideScreen,
                    useMonet = settings.useMonet,
                    accentIndex = settings.monetAccent,
                    paletteStyle = settings.monetPaletteStyle,
                    colorSpec = settings.monetColorSpec,
                    isSelected = isDarkNow,
                    onClick = { viewModel.setThemeMode(ThemeMode.DARK) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ---- 2. 分类：跟随系统 / 纯黑背景 / Monet 及其展开项 ----
        //
        // **不设 `SettingsGroup(title = …)` 分组标题**：上方「深浅模式」那一组
        // 已经把三张卡片的语义讲清楚了，再加一个「模式」小标题属于重复信息
        // （用户要求删除）。
        item(key = "mode") {
            SettingsGroup(title = null) {
                    SwitchPreference(
                        title = "跟随系统",
                        checked = settings.themeMode == ThemeMode.SYSTEM,
                        onCheckedChange = { follow ->
                            val next = when {
                                follow -> ThemeMode.SYSTEM
                                // 关掉跟随时保持用户当前看到的明暗，避免画面突然翻转
                                isDarkNow -> ThemeMode.DARK
                                else -> ThemeMode.LIGHT
                            }
                            viewModel.setThemeMode(next)
                        },
                    )

                    SwitchPreference(
                        title = "Monet 动态色彩",
                        checked = settings.useMonet,
                        onCheckedChange = viewModel::setUseMonet,
                    )

                    // Monet 扩展项：展开/收起走 Miuix 官方写法。
                    // 四个控件与开关同处一个 Card，视觉上属于同一组。
                    CapturedAnimatedVisibility(
                        visible = settings.useMonet,
                        // Miuix 的展开动画：`expandVertically` 用
                        // `MiuixEasing` 的 emphasize 曲线 + 300ms，比 Compose 默认的
                        // 线性展开更有「弹性铺开」的观感。
                        // `alignment = Alignment.Top` 让内容从卡片顶部铺开，
                        // 与下方新增项的视觉流向一致。
                        // 用 Miuix 的 `folmeSpring` 弹性曲线，而不是 Compose 默认的
                        // tween 线性展开 —— 展开时有轻微回弹，收起时干脆利落，
                        // 与 Miuix 其它浮层（Dropdown / Dialog）的动效语言一致。
                        //
                        // `folmeSpring()` 是 Miuix 的物理弹簧：damping 越大越"硬"，
                        // stiffness 越大越快。展开用 0.85/380（有弹性但不夸张），
                        // 收起用 1.0/420（无回弹、收得干净）。
                        enter = expandVertically(
                            expandFrom = Alignment.Top,
                            animationSpec = folmeSpring(damping = 0.85f, response = 0.32f),
                        ) + fadeIn(
                            animationSpec = folmeSpring(damping = 1f, response = 0.26f),
                        ),
                        exit = shrinkVertically(
                            shrinkTowards = Alignment.Top,
                            animationSpec = folmeSpring(damping = 1f, response = 0.26f),
                        ) + fadeOut(
                            animationSpec = folmeSpring(damping = 1f, response = 0.26f),
                        ),
                    ) {
                        Column {
                            DropdownSettingRow(
                                title = "强调色",
                                value = AccentItems[accentIndex],
                                state = accentDropdown,
                            )
                            DropdownSettingRow(
                                title = "调色板风格",
                                value = PaletteItems[paletteIndex],
                                state = paletteDropdown,
                            )
                        DropdownSettingRow(
                            title = "色彩规范",
                            value = ColorSpecItems[colorSpecIndex],
                            state = colorSpecDropdown,
                        )

                        // 纯黑背景：属于「动态配色」的深度定制，放在 Monet 展开项里。
                        // 只在深色下有意义（浅色下没有任何可「变黑」的区域），
                        // 所以按当前**实际**深浅决定是否出现。
                        if (isDarkNow) {
                            SwitchPreference(
                                title = "纯黑背景",
                                summary = "深色模式下使用纯黑背景",
                                checked = settings.pureBlack,
                                onCheckedChange = viewModel::setPureBlack,
                            )
                        }
                    }
                }
            }
        }

        // ---- 3. 分类：界面 ----
        item(key = "interface") {
            SettingsGroup(title = "界面") {
                SwitchPreference(
                    title = "模糊",
                    summary = "启用顶栏和底栏的模糊效果",
                    checked = settings.blurEnabled,
                    onCheckedChange = viewModel::setBlurEnabled,
                )

                SliderPreference(
                    title = "界面缩放",
                    summary = "调整全局显示比例",
                    value = scaleDraft.coerceIn(MinUiScale * 100f, MaxUiScale * 100f),
                    onValueChange = { value -> scaleDraft = value },
                    valueRange = (MinUiScale * 100f)..(MaxUiScale * 100f),
                    // 行尾先显示当前百分比，箭头（由 onClick != null 自动追加）排在它右边
                    endActions = {
                        Text(
                            text = "${scaleDraft.roundToInt()}%",
                            modifier = Modifier.align(Alignment.CenterVertically),
                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    },
                    // 自定义关键点：让 100% 能被精确吸附回来，而不是停在 99.4%
                    showKeyPoints = true,
                    keyPoints = listOf(80f, 90f, 100f, 110f, 120f, 130f),
                    // magnetThreshold 是「占整个 range 的比例」：0.01 ≈ 半个百分点，
                    // 只在关键点附近轻微吸附，不影响连续微调。
                    magnetThreshold = 0.01f,
                    hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                    onValueChangeFinished = { commitScale(scaleDraft) },
                    // 点击整行弹出精确输入框：滑块的触摸精度做不出 ±1% 的调整
                    onClick = ::openScaleDialog,
                    holdDownState = showScaleDialog,
                )
            }
        }

        // ---- 4. 分类：导航 ----
        item(key = "navigation") {
            SettingsGroup(title = "导航") {
                DropdownSettingRow(
                    title = "悬浮底栏",
                    value = BottomBarItems[bottomBarIndex],
                    state = bottomBarDropdown,
                    summary = if (bottomBarIndex == 0) {
                        "Xiaomi HyperOS 风格底栏"
                    } else {
                        "iOS 风格底栏"
                    },
                )

                SwitchPreference(
                    title = "预测性返回手势",
                    summary = "启用对预测性返回手势的支持",
                    checked = settings.predictiveBack,
                    onCheckedChange = viewModel::setPredictiveBack,
                )
                SwitchPreference(
                    title = "横移返回手势",
                    summary = "从屏幕任意位置横移返回上一级",
                    checked = settings.edgeBackGesture,
                    onCheckedChange = viewModel::setEdgeBackGesture,
                )
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/**
 * 界面缩放精确输入框。
 *
 * 与滑块共用同一个值：滑块负责「快速试」，对话框负责「精确到 1%」。
 * 空输入或非数字回退到当前值，确认后总是关闭 —— 不做静默 no-op。
 */
@Composable
private fun UiScaleDialog(
    show: Boolean,
    backdrop: Backdrop?,
    textState: TextFieldState,
    currentPercent: () -> Float,
    onDismiss: () -> Unit,
    onConfirm: (Float) -> Unit,
) {
    GlassDialog(
        show = show,
        onDismissRequest = onDismiss,
        backdrop = backdrop,
        title = "界面缩放",
        summary = "输入 80 – 130 之间的百分比",
    ) {
        GlassTextField(
            state = textState,
            modifier = Modifier.fillMaxWidth(),
            inputTransformation = PercentDigitsOnly,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            trailingIcon = {
                Text(
                    text = "%",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            },
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassDialogButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            ) {
                Text("取消", style = MiuixTheme.textStyles.button)
            }
            GlassDialogButton(
                onClick = {
                    val percent = textState.text.toString().toFloatOrNull() ?: currentPercent()
                    onConfirm(percent)
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Primary,
            ) {
                Text("确定", style = MiuixTheme.textStyles.button)
            }
        }
    }
}

/**
 * 只允许 1–3 位数字。
 *
 * 任何非数字的编辑整体回退（而不是过滤掉非法字符），
 * 这样粘贴「1 0 0」这类输入时不会变成「100」这种意外结果。
 */
private val PercentDigitsOnly = InputTransformation {
    val text = asCharSequence().toString()
    if (text.length > 3 || !text.all { it.isDigit() }) revertAllChanges()
}

/**
 * 一张深浅模式配图卡片。
 *
 * 选中态用 `squircleBorder` 描一圈主题色 —— 用 `border` 会让圆角与
 * 内部配图的 squircle 几何对不上，接缝处出现毛刺。
 *
 * 卡片里**只有**配图和「浅色 / 深色」标签，不放任何说明性文字：
 * 配图本身就是说明，多余文案会把两张卡片撑高、把页面节奏打散。
 */
@Composable
private fun ThemeModePreview(
    title: String,
    dark: Boolean,
    wide: Boolean,
    useMonet: Boolean,
    accentIndex: Int,
    paletteStyle: String,
    colorSpec: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cornerRadius = 26.dp

    Card(
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.RadioButton
            selected = isSelected
        },
        cornerRadius = cornerRadius,
        insideMargin = PaddingValues(vertical = 6.dp),
        colors = CardDefaults.defaultColors(color = Color.Transparent),
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .squircleBorder(
                    width = 3.dp,
                    color = if (isSelected) MiuixTheme.colorScheme.primary else Color.Transparent,
                    cornerRadius = cornerRadius,
                )
                .padding(6.dp),
        ) {
            ThemeModeIllustration(
                dark = dark,
                wide = wide,
                // 只有开启 Monet 时才去解析动态配色：未开启时 ThemeController
                // 仍会走 platformDarkColors，那是白跑一次取色，且结果不用。
                monetColors = if (useMonet) {
                    rememberMonetColors(dark, accentIndex, paletteStyle, colorSpec)
                } else {
                    null
                },
            )
        }
        Text(
            text = title,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            color = if (isSelected) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onSurfaceSecondary
            },
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 按当前主题参数解析出一套 Monet 配色，供配图预览使用。
 *
 * 实现已上移到 `core/ui` 的 `rememberIllustrationColors`，与 `OmniTheme`
 * 共用同一套解析逻辑，避免预览与实际主题不一致。
 */
@Composable
private fun rememberMonetColors(
    dark: Boolean,
    accentIndex: Int,
    paletteStyle: String,
    colorSpec: String,
): Colors = rememberIllustrationColors(
    useMonet = true,
    isDark = dark,
    accentIndex = accentIndex,
    paletteStyle = paletteStyle,
    colorSpec = colorSpec,
)

/**
 * 深浅模式配图。
 *
 * **归属说明**：本实现移植自 **Miuix 官方示例** 的 `ThemeSettingsPage.kt`
 * （`Copyright 2025, compose-miuix-ui contributors`，Apache-2.0）——
 * 几何常量（680 设计单位、0.7f 面板比例、行位置）与其一致。
 *
 * 早前这里标注为「移植自 Mishka 的 `ThemeModeIllustration`」，但核对发现
 * Mishka 的 `ThemeSettingsScreen.kt` 并无 Apache 文件头，而其上游正是 Miuix 示例。
 * 为避免归属错误，改按事实标注（详见项目根目录 NOTICE）。
 *
 * 画布按 680 × 680 的设计单位绘制，所有坐标都乘 `unit` 换算到实际尺寸，
 * 所以任意卡片宽度下比例都正确。
 *
 * - `monetColors == null`：固定蓝紫渐变 + 半透明面板（未开启 Monet 的观感）
 * - `monetColors != null`：真实背景色 + `secondaryContainerVariant` / `surfaceContainer`
 *   两张卡片（开启 Monet 后，两张卡片的底色会明显不同，能看出「取色生效了」）
 *
 * @param wide 大屏（>= 600dp）时配图改为 2:1 横向构图，内容只占 70% 宽居中，
 *   避免两张大卡片并排时每张都被拉成又高又窄的条状。
 */
@Composable
private fun ThemeModeIllustration(
    dark: Boolean,
    wide: Boolean,
    monetColors: Colors?,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(if (wide) 2f else 1f)
            .squircleClip(20.dp),
    ) {
        if (monetColors != null) {
            drawRect(color = monetColors.background)
        } else {
            drawRect(brush = Brush.verticalGradient(listOf(Color(0xFF406EFF), Color(0xFF55B9FA))))
        }

        // 大屏时把画面内容收窄居中，两侧留出背景，构图才不散
        val illustrationWidth = size.width * if (wide) 0.7f else 1f
        val start = (size.width - illustrationWidth) / 2f
        val unitX = illustrationWidth / 680f
        val unitY = size.height / 680f
        val cornerUnit = minOf(unitX, unitY)
        // 未开启 Monet 时用「白色/黑色 20% 叠加」模拟玻璃卡片；
        // 开启后改用真实配色，明暗对比由主题自己保证。
        val panelColor = if (dark) Color.Black.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.2f)
        val lineColor = if (dark) {
            Color.White.copy(alpha = 0.35f)
        } else {
            Color(0xFF285ABC).copy(alpha = 0.6f)
        }

        for (index in 0..1) {
            val top = 148f + 208f * index
            val containerColor = when {
                monetColors == null -> panelColor
                index == 0 -> monetColors.secondaryContainerVariant
                else -> monetColors.surfaceContainer
            }
            val contentColor = when {
                monetColors == null -> lineColor
                index == 0 -> monetColors.onSecondaryContainerVariant
                else -> monetColors.onSurfaceContainer
            }
            drawRoundRect(
                color = containerColor,
                topLeft = Offset(start + 48f * unitX, top * unitY),
                size = Size(584f * unitX, 176f * unitY),
                cornerRadius = CornerRadius(44f * cornerUnit),
            )
            // 两条模拟文字：长的是标题，短的是副标题
            for ((offset, width) in listOf(52f to 460f, 100f to 312f)) {
                drawRoundRect(
                    color = contentColor,
                    topLeft = Offset(start + 112f * unitX, (top + offset) * unitY),
                    size = Size(width * unitX, 24f * unitY),
                    cornerRadius = CornerRadius(12f * cornerUnit),
                )
            }
        }
    }
}
