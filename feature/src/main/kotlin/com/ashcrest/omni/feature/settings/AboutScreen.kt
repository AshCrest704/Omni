// 关于页。
//
// 结构与视觉参照 Miuix 官方示例的 AboutPage.kt（Apache-2.0）：
// https://github.com/compose-miuix-ui/miuix
//   example/shared/src/commonMain/kotlin/AboutPage.kt
// 差异：Omni 不需要示例里的「背景效果调试面板」，改为把开放源代码许可内联展开；
// 分组用 GlassCard 而不是示例的 ArrowPreference 列表。

package com.ashcrest.omni.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.effect.BgEffectBackground
import com.ashcrest.omni.core.ui.component.horizontalCutoutPadding
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 关于页。
 *
 * ## 三层结构（自上而下，与 Miuix 官方 AboutPage 一致）
 *
 * 1. **动态背景**：`BgEffectBackground(isOs3Effect = true)` 的 OS3 着色器，
 *    铺满整屏并随滚动整体淡出（`alpha = { 1f - scrollProgress }`）。
 * 2. **logo 层**：图标 + 名称 + 版本号。随滚动**上移**（`translationY` 视差跟随）
 *    并按 Mishka 的分档曲线渐隐 + 轻微缩放：版本号先淡（0.05 起）、名称次之（0.20 起）、
 *    图标最后（0.35 起）。名称上挂了 `textureBlur`，采样下面的动态背景，做出「玻璃字」的观感。
 * 3. **列表层**：`LazyColumn` 盖在 logo 上，第一项是与 logo 等高的透明占位，
 *    所以滚动时列表内容会从 logo 上方滑过，顶栏在进度到 0.45 时显示标题。
 *
 * ## 为什么 logo 用 `onSizeChanged` 量高度而不是写死
 *
 * 系统字号、界面缩放都会改变「Omni / 版本号」两行文字的高度。
 * 写死 dp 会在放大字号时让第一张卡片压住版本号；量一次真实高度，
 * 占位项与 logo 永远严丝合缝。
 *
 * ## 关于页不接入 `SettingsPage`
 *
 * [SettingsPage] 的 `LazyColumn` 从顶栏下方开始、背景是纯 surface，
 * 无法承载「logo 在列表之下渐隐」和「动态背景」。
 * 这里自己搭 `Scaffold`，但顶栏、返回按钮、滚动行为、玻璃采样链路
 * 与 [SettingsPage] 完全一致（`GlassTopAppBar` + `GlassIconButton` + `layerBackdrop`）。
 */
@Composable
fun AboutScreen(
    versionName: String,
    versionCode: Long,
    onBack: () -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior)
    val allowProgressiveBlur = rememberAllowProgressiveBlur()
    val shaderSupported = remember { isRuntimeShaderSupported() }

    // 两份采样源，与 Miuix 官方 AboutPage 的分层完全对应：
    //
    // - `contentBackdrop`：录制**整页内容**（动态背景 + 滚动中的卡片），给顶栏 / 玻璃按钮采样。
    //   少了它，顶栏只能采样到背景色斑，卡片从顶栏下方滑过时不会有「内容被模糊」的观感。
    // - `logoBackdrop`：只录制着色器那一层，给 logo 的 `textureBlur` 用。
    //   如果 logo 也采 `contentBackdrop`，而 logo 自己正被录进那一层 → **自采样**，
    //   边缘会出现拖影（Miuix 文档「LayerBackdrop 不能采样自己的录制层」）。
    //
    // 两者都必须带不透明底色：玻璃采到透明层会退化成黑色涂抹块。
    val contentBackdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val logoBackdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    // 不支持 AGSL 时把顶部采样源传 null，顶栏 / 按钮自动回退为实心填充
    val samplingBackdrop = contentBackdrop.takeIf { shaderSupported }

    // 滚动进度：0 = 顶部，1 = logo 区完全被顶出。
    //
    // 刻意**不在组合阶段解引用**这个 State（不写 `by scrollProgress`）：
    // 它每帧都在变，组合期读取会让整个关于页逐帧重组。
    // 这里只持有 State 对象，真正的读取发生在
    //   - `graphicsLayer { }` 的绘制阶段（logo 渐隐）
    //   - `BgEffectBackground(alpha = { })` 的绘制阶段（背景淡出）
    //   - 顶栏里另一层 `computedStateOf { >= 0.45f }`（只在跨阈值时翻转一次）
    val scrollProgressState = remember(listState) {
        computedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> {
                    val spacer = listState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == LogoSpacerKey }
                    if (spacer != null && spacer.size > 0) {
                        (listState.firstVisibleItemScrollOffset.toFloat() / spacer.size)
                            .coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
    }

    var licensesExpanded by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 透明容器：底色由内容层的动态背景自己画，避免转场时遮住下层页面
        containerColor = Color.Transparent,
        topBar = {
            // 只在跨过 0.45 这一个阈值时翻转，因此这里读 State 不会逐帧重组
            val showTitle by remember {
                computedStateOf { scrollProgressState.value >= 0.45f }
            }
            val titleAlpha by animateFloatAsState(
                targetValue = if (showTitle) 1f else 0f,
                animationSpec = tween(durationMillis = 200),
            )
            GlassTopAppBar(
                title = "关于",
                // 二级页没有大标题展开的语义，固定紧凑态
                expandable = false,
                // 渐进式模糊：需要非空 backdrop + 运行时 shader 支持；
                // 小窗 / 分屏下按 rememberAllowProgressiveBlur 降级（见其注释）
                progressiveBlur = shaderSupported && allowProgressiveBlur,
                backdrop = samplingBackdrop,
                scrollBehavior = scrollBehavior,
                // 悬浮玻璃按钮：内容不足一屏时也能靠「上滑粘滞」触发
                isContentScrolled = isContentScrolled,
                titleAlpha = { titleAlpha },
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(
                                defaultSize = 28.dp,
                            ),
                            contentDescription = "返回",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        AboutContent(
            innerPadding = innerPadding,
            versionName = versionName,
            versionCode = versionCode,
            scrollBehavior = scrollBehavior,
            listState = listState,
            scrollProgressProvider = { scrollProgressState.value },
            contentBackdrop = contentBackdrop,
            logoBackdrop = logoBackdrop,
            shaderSupported = shaderSupported,
            licensesExpanded = licensesExpanded,
            onToggleLicenses = { licensesExpanded = !licensesExpanded },
        )
    }
}

@Composable
private fun AboutContent(
    innerPadding: PaddingValues,
    versionName: String,
    versionCode: Long,
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
    scrollProgressProvider: () -> Float,
    contentBackdrop: LayerBackdrop,
    logoBackdrop: LayerBackdrop,
    shaderSupported: Boolean,
    licensesExpanded: Boolean,
    onToggleLicenses: () -> Unit,
) {
    val isInDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    val density = LocalDensity.current
    var logoHeightPx by remember { mutableIntStateOf(0) }
    val topInset = innerPadding.calculateTopPadding()
    // 启动器图标：`getApplicationIcon` 走 PackageManager，返回的是系统处理过的自适应图标
    // （含背景层与系统遮罩），比直接画 `ic_launcher_foreground` 更接近桌面观感。
    // 图标资源在 :app 模块，feature 模块编译期拿不到它的 R，只能运行时取。
    // 按目标显示尺寸（px）渲染位图，避免二次缩放糊边。
    val context = LocalContext.current
    val iconSizePx = with(density) { AppIconSize.roundToPx() }
    val appIcon = remember(context, iconSizePx) { loadAppIcon(context, iconSizePx) }

    // 玻璃字的三段混色：深浅两套，取自 Miuix 示例的 logoBlend 取值。
    // 作用是在模糊后的背景上把文字「烧」出彩色边缘，不是普通着色。
    val logoBlend = remember(isInDark) {
        if (isInDark) {
            listOf(
                BlendColorEntry(Color(0xe6a1a1a1), BlurBlendMode.ColorDodge),
                BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af500), BlurBlendMode.Lab),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0xcc4a4a4a), BlurBlendMode.ColorBurn),
                BlendColorEntry(Color(0xff4f4f4f), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af200), BlurBlendMode.Lab),
            )
        }
    }

    BgEffectBackground(
        // 颜色循环动画只在支持 shader 时播放
        dynamicBackground = shaderSupported,
        isOs3Effect = true,
        isFullSize = true,
        modifier = Modifier
            .fillMaxSize()
            // 兜底底色：`BgEffectBackground` 在不支持 AGSL 时会退化成裸 Box（只画 content），
            // 而本页 `Scaffold.containerColor` 是透明，少了这层就会露出下层页面。
            // 支持 shader 时着色器自己会先铺一层不透明 surface，这层无副作用。
            .background(MiuixTheme.colorScheme.surface)
            // 整页内容进顶栏的采样层（必须在 background 之后，底色才一起进录制）
            .layerBackdrop(contentBackdrop),
        // 背景层同时作为 logo 玻璃字的采样源
        bgModifier = Modifier.layerBackdrop(logoBackdrop),
        // 滚动到 logo 区之外时整块背景淡出，露出下面的纯 surface
        alpha = { 1f - scrollProgressProvider() },
    ) {
        // logo 层：随滚动整体上移（与列表同速），并按 Mishka 的分档曲线渐隐 + 轻微缩放
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // **测量与位移必须分开**：
                // `onSizeChanged` 要量的是「静止时的整块 logo 高度」，
                // 所以它必须挂在**没有 graphicsLayer 位移**的这一层上。
                // 若把 onSizeChanged 和 translationY 挂在同一个 modifier 上，
                // 位移会改变后续测量的基准，spacer 高度与位移量互相污染 ——
                // 表现为 spacer 偏小、卡片压到 logo 上（GlassCard 半透明会透出 logo）。
                .onSizeChanged { logoHeightPx = it.height }
                .padding(top = topInset + LogoTopGap),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 内层才做位移：位移只影响绘制位置，不影响上面那层的测量结果
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // 位移在绘制阶段算：进度每帧都变，读点落在这里不会触发重组。
                    // 位移量取「占位项高度 × 进度」——占位项正是列表用来让出 logo 的那段距离，
                    // 所以 logo 与列表内容**同速**上移（不是钉住只淡出），走完即完全离场。
                    .graphicsLayer {
                        // 位移量 = 占位高度（logo 整块 + 列表间距）× 进度，
                        // 与 spacer 的口径完全一致，所以 logo 与列表严格同速上移
                        translationY = -(logoHeightPx.toFloat() +
                            with(density) { LogoListGap.toPx() }) *
                            scrollProgressProvider() * LogoScrollFactor
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(AppIconSize)
                        .graphicsLayer {
                            val progress = ((scrollProgressProvider() - 0.35f) / 0.15f).coerceIn(0f, 1f)
                            alpha = 1f - progress
                            scaleX = 1f - progress * 0.05f
                            scaleY = 1f - progress * 0.05f
                        }
                        .squircleSurface(Color.White, cornerRadius = AppIconCornerRadius),
                ) {
                    // 真正的启动器图标：`getApplicationIcon` 会返回系统处理好的自适应图标
                    // （含背景层与系统遮罩），比单独画 `ic_launcher_foreground` 更接近桌面观感。
                    // 图标资源在 :app 模块，feature 模块编译期看不到它的 R，只能运行时取。
                    if (appIcon != null) {
                        Image(
                            bitmap = appIcon,
                            contentDescription = "Omni 图标",
                            modifier = Modifier.size(AppIconSize),
                        )
                    }
                }

                Text(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 5.dp)
                        .graphicsLayer {
                            val progress = ((scrollProgressProvider() - 0.20f) / 0.15f).coerceIn(0f, 1f)
                            alpha = 1f - progress
                            scaleX = 1f - progress * 0.05f
                            scaleY = 1f - progress * 0.05f
                        }
                        .then(
                            if (shaderSupported) {
                                Modifier.textureBlur(
                                    backdrop = logoBackdrop,
                                    shape = RoundedCornerShape(16.dp),
                                    blurRadius = 100f,
                                    colors = BlurDefaults.blurColors(blendColors = logoBlend),
                                    contentBlendMode = BlendMode.DstIn,
                                )
                            } else {
                                Modifier
                            },
                        ),
                    text = "Omni",
                    color = MiuixTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 35.sp,
                )

                Text(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val progress = ((scrollProgressProvider() - 0.05f) / 0.15f).coerceIn(0f, 1f)
                            alpha = 1f - progress
                            scaleX = 1f - progress * 0.05f
                            scaleY = 1f - progress * 0.05f
                        },
                    text = "全能媒体下载与转换",
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
                }
            }

        // 列表层：盖在 logo 之上，第一项是与 logo 等高的透明占位
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // 横屏缺口 / 侧边导航栏让位（独立页面自己避让一次）
                .horizontalCutoutPadding()
                .scrollEndHaptic()
                // 回写过滚位移，顶栏才知道「用户上滑了」
                .overScrollVertical(scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(top = topInset),
        ) {
            item(key = LogoSpacerKey) {
                // 占位高度 = logo 整块高度（含顶部留白，由 onSizeChanged 量得）+ 列表与 logo 的间距。
                //
                // **不要再减 topInset**：`logoHeightPx` 已经是「含 padding(top = topInset + LogoTopGap)」
                // 的完整高度，而 LazyColumn 自己的 contentPadding.top 也是 topInset，
                // 两者相减会把占位压短一个 inset 的量 —— 卡片就会压到 logo 上。
                val spacerHeight = with(density) { logoHeightPx.toDp() } + LogoListGap
                Spacer(Modifier.height(spacerHeight.coerceAtLeast(0.dp)))
            }

            item(key = "licenses") {
                GlassCard(
                    modifier = Modifier
                        .padding(horizontal = GroupGutter)
                        .padding(top = GroupGutter),
                ) {
                    LicenseHeader(
                        expanded = licensesExpanded,
                        onClick = onToggleLicenses,
                    )
                    AnimatedVisibility(
                        visible = licensesExpanded,
                        enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                        exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                    ) {
                        Column(modifier = Modifier.padding(bottom = 8.dp)) {
                            SectionLabel("第三方组件")
                            RuntimeLibraries.forEach { LicenseLine(it) }
                            SectionLabel("参考项目（非依赖）")
                            ReferenceProjects.forEach { LicenseLine(it) }
                            Text(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                text = "各组件协议以上方标注为准，完整协议文本见对应项目的 LICENSE；" +
                                    "FFmpegKit 自带的开源许可清单随 APK 一起分发（res/raw/license_*.txt），" +
                                    "其中 FFmpeg 本体为 LGPL，本构建未启用 GPL 组件。",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }

            item(key = "project_links") {
                GlassCard(
                    modifier = Modifier
                        .padding(horizontal = GroupGutter)
                        .padding(top = GroupGutter),
                ) {
                    val uriHandler = LocalUriHandler.current
                    LinkRow(
                        title = "项目主页",
                        summary = "github.com/AshCrest704/Omni",
                        onClick = { uriHandler.openUri(OmniProjectUrl) },
                    )
                    LinkRow(
                        title = "问题反馈",
                        summary = "报告 bug 或提出建议",
                        onClick = { uriHandler.openUri("$OmniProjectUrl/issues") },
                    )
                }
            }

            item(key = "disclaimer") {
                GlassCard(
                    modifier = Modifier
                        .padding(horizontal = GroupGutter)
                        .padding(top = GroupGutter),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "免责声明",
                            style = MiuixTheme.textStyles.subtitle,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "本应用仅提供技术工具，不存储、不分发任何内容。" +
                                "请仅下载您拥有权利或已获授权的内容，并遵守各平台的服务条款。" +
                                "因使用本应用产生的任何法律责任由使用者自行承担。",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }

            item(key = "bottom") { PageBottomSpacer() }
        }
    }
}

// ---------------------------------------------------------------- 组件

/**
 * 一行可点击的外链入口：标题 + 说明 + 右箭头。
 *
 * 用 `BasicComponent` 而不是自己拼 Row —— 它已带 Miuix 的行高、按压涟漪与无障碍语义。
 */
@Composable
private fun LinkRow(
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary,
        onClick = onClick,
        onClickLabel = title,
        endActions = {
            Icon(
                imageVector = MiuixIcons.Symbol.ChevronForward.toImageVector(defaultSize = 20.dp),
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        },
    )
}

/** 「开放源代码许可」的展开入口：标题 + 说明 + 会翻转的箭头。 */
@Composable
private fun LicenseHeader(expanded: Boolean, onClick: () -> Unit) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(durationMillis = 200),
    )
    BasicComponent(
        title = "开放源代码许可",
        summary = if (expanded) "共 ${RuntimeLibraries.size} 个第三方组件" else "第三方组件与协议",
        onClick = onClick,
        onClickLabel = "展开或收起许可清单",
        endActions = {
            Icon(
                imageVector = MiuixIcons.Symbol.ChevronForward.toImageVector(defaultSize = 20.dp),
                contentDescription = null,
                modifier = Modifier.rotate(arrowRotation),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        },
    )
}

/** 一行「标签 — 值」。 */
@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.End,
        )
    }
}

/** 许可清单里的小节标题。 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
        text = text,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

/** 一条许可：左名称、右协议、下方用途说明。 */
@Composable
private fun LicenseLine(item: LicenseItem) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = item.name,
                style = MiuixTheme.textStyles.body1,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = item.license,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Text(
            text = item.usage,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

// ---------------------------------------------------------------- 数据

/** 许可清单的一条。 */
private data class LicenseItem(
    val name: String,
    val license: String,
    val usage: String,
)

/** 项目主页。改仓库地址时只需改这一处（关于页的两条链接都从它派生）。 */
private const val OmniProjectUrl = "https://github.com/AshCrest704/Omni"

private val LogoSpacerKey = "logoSpacer"

/** logo 与第一张卡片之间的呼吸空间。 */
private val LogoListGap = 40.dp

/**
 * logo 区顶部留白（在系统栏 inset 之上额外加的距离）。
 *
 * 与 Mishka 的 + 52.dp 对齐，让图标不贴着顶栏下沿。
 */
private val LogoTopGap = 52.dp

/**
 * logo 上移速度相对列表滚动的倍率。
 *
 * `1f` = 与列表内容同速（真正的「跟着滚上去」）。
 * 取 `1f` 而不是 `<1f` 的视差系数，是因为图标在进度 0.5 就完全淡出了：
 * 若再减速，用户看到的位移会更短，又会回到「几乎钉在原地」的观感。
 */
private const val LogoScrollFactor = 1f

/** 关于页顶部图标容器的边长（与 Miuix 示例的 88.dp 一致）。 */
private val AppIconSize = 88.dp

/**
 * 图标容器圆角。`24.dp` 是 Miuix 示例 `squircleSurface(Color.White, 24.dp)` 的取值，
 * 与 88.dp 的容器比例接近启动器图标在桌面上的观感。
 */
private val AppIconCornerRadius = 24.dp

/**
 * 第三方组件清单。
 *
 * **协议来源**：`gradle/libs.versions.toml` 的实际坐标 + 各自 POM 的 `<licenses>` 声明
 * （Miuix / FFmpegKit / HiddenApiBypass / Timber / OkHttp / Coil / Room / DataStore /
 * Hilt / WorkManager / DocumentFile / kotlinx / Jsoup 均已逐条核对）。
 * 版本号刻意不写死在这里 —— 它们随 `libs.versions.toml` 变动，写死必然过期。
 */
private val RuntimeLibraries = listOf(
    LicenseItem("Miuix", "Apache-2.0", "HyperOS 设计语言的 Compose 组件库，全部界面基于它构建"),
    LicenseItem("FFmpegKit（full 变体）", "LGPL-3.0", "音视频转码与硬件编解码"),
    LicenseItem(
        "FFmpeg",
        "LGPL-2.1+（上游可选 GPL-2.0+）",
        "FFmpegKit 内置；本构建未启用 --enable-gpl，按 LGPL-3.0 分发，不含 x264 / x265",
    ),
    LicenseItem("AndroidX / Jetpack Compose", "Apache-2.0", "基础框架、界面与生命周期"),
    LicenseItem("WorkManager", "Apache-2.0", "后台下载任务调度"),
    LicenseItem("Room", "Apache-2.0", "本地数据库"),
    LicenseItem("DataStore", "Apache-2.0", "设置项持久化"),
    LicenseItem("Hilt / Dagger", "Apache-2.0", "依赖注入"),
    LicenseItem("Kotlin / kotlinx.coroutines", "Apache-2.0", "开发语言与协程运行时"),
    LicenseItem("kotlinx.serialization", "Apache-2.0", "JSON 序列化"),
    LicenseItem("OkHttp", "Apache-2.0", "HTTP 客户端"),
    LicenseItem("Jsoup", "MIT", "HTML 解析（分享页兜底）"),
    LicenseItem("Coil", "Apache-2.0", "图片加载与缓存"),
    LicenseItem("DocumentFile", "Apache-2.0", "SAF 目录访问"),
    LicenseItem("HiddenApiBypass（LSPosed）", "Apache-2.0", "仅在切换预测性返回手势时解除隐藏 API 限制"),
    LicenseItem("Timber", "Apache-2.0", "日志封装"),
)

/**
 * 开发时参考过的项目（**不是依赖**，不会被编译进 APK）。
 *
 * Mishka 那一条刻意写清楚：仓库整体是 GPL-3.0，但本项目移植的液态玻璃文件
 * 保留了其文件头的 `SPDX-License-Identifier: Apache-2.0`（源自 Kyant0/AndroidLiquidGlass）。
 * 这条区分对使用者判断合规性很重要，不能含糊成「Apache-2.0」。
 */
private val ReferenceProjects = listOf(
    LicenseItem("Miuix 官方示例", "Apache-2.0", "OS3 动态背景着色器与关于页结构"),
    LicenseItem("Mishka", "仓库 GPL-3.0；移植文件头为 Apache-2.0", "iOS 液态玻璃底栏、主题配图、TopLayer"),
    LicenseItem("Kyant0/AndroidLiquidGlass", "Apache-2.0", "液态玻璃绘制的原始实现"),
    LicenseItem("OmniDownloader", "MIT", "抖音 WebView 注入捕获方案"),
    LicenseItem("Eta", "GPL-3.0", "页面骨架参考"),
    LicenseItem("Melox", "GPL-3.0", "页面骨架参考"),
)

// ---------------------------------------------------------------- 小工具

/**
 * 取本应用的启动器图标并转成 [ImageBitmap]。
 *
 * ## 为什么走 `PackageManager.getApplicationIcon` 而不是 `painterResource`
 *
 * 1. **模块边界**：图标资源（`@mipmap/ic_launcher` / `@drawable/ic_launcher_foreground`）
 *    住在 `:app` 模块，`feature:feature-settings` 在编译期看不到它的 `R`。
 * 2. **自适应图标**：`ic_launcher.xml` 是 `adaptive-icon`，只取 `foreground` 层单独渲染
 *    会丢掉背景色、也拿不到系统的圆形/圆角遮罩，观感与桌面图标不一致。
 *    `getApplicationIcon` 返回的是系统已合成的 `AdaptiveIconDrawable`，画出来就是桌面那个图标。
 *
 * 位图按调用方给的 [sizePx] 正方形渲染，Compose 侧 1:1 显示，不做二次缩放。
 * 失败（资源缺失 / OOM）返回 null，调用方跳过图标绘制，不影响页面其余部分。
 */
private fun loadAppIcon(context: Context, sizePx: Int): ImageBitmap? = runCatching {
    val drawable = context.packageManager.getApplicationIcon(context.packageName)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(Canvas(bitmap))
    bitmap.asImageBitmap()
}.getOrNull()

