// 关于页。
//
// 结构对齐 Miuix 官方示例 AboutPage：
// 1. `BgEffectBackground` 铺满整屏，随滚动整体淡出；
// 2. logo 区与列表区由 `Layout` 叠放，由 `Layout` 量出 logo 高度写回 spacer；
// 3. 列表是唯一滚动容器，首项 spacer 让出 logo 区；
// 4. 右侧 `VerticalScrollBar` 与本页 `LazyColumn` 共用滚动状态。
// logo 只按滚动进度淡出 + 轻微缩放，与 demo 一致，不做位移。

@file:OptIn(ExperimentalScrollBarApi::class)

package com.ashcrest.omni.feature.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.TopBarIconButton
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
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 关于页。
 *
 * ## 为什么单独搭 `Scaffold` 而不走 [SettingsPage]
 *
 * [SettingsPage] 的列表从顶栏下方开始、背景是纯 surface，
 * 承载不了「logo 在列表之下渐隐」与「动态背景」。
 * 顶栏、返回按钮、滚动行为与玻璃采样链仍与 [SettingsPage] 保持一致
 * （`GlassTopAppBar` + `TopBarIconButton` + `layerBackdrop`）。
 */
@Composable
fun AboutScreen(
    versionName: String,
    versionCode: Long,
    onBack: () -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior, listState)
    val allowProgressiveBlur = rememberAllowProgressiveBlur()
    val shaderSupported = remember { isRuntimeShaderSupported() }

    // 两份采样源：
    // - `contentBackdrop`：录制整页内容（背景 + 滚动中的卡片），给顶栏 / 玻璃按钮采样；
    // - `logoBackdrop`：只录制着色器那一层，给 logo 的 `textureBlur` 用，避免自采样。
    val contentBackdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val logoBackdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val samplingBackdrop = contentBackdrop.takeIf { shaderSupported }

    // 滚动进度：0 = 顶部，1 = logo 区完全被顶出。
    // 刻意不在组合阶段解引用（不写 `by scrollProgress`）：真正的读取发生在绘制阶段。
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

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 透明容器：底色由内容层的动态背景自己画，避免转场时遮住下层页面
        containerColor = Color.Transparent,
        topBar = {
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
                progressiveBlur = shaderSupported && allowProgressiveBlur,
                backdrop = samplingBackdrop,
                scrollBehavior = scrollBehavior,
                isContentScrolled = isContentScrolled,
                titleAlpha = { titleAlpha },
                navigationIcon = {
                    TopBarIconButton(
                        icon = remember {
                            MiuixIcons.Symbol.ChevronBackward.toImageVector(defaultSize = 28.dp)
                        },
                        contentDescription = "返回",
                        onClick = onBack,
                    )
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
        )
    }
}

/**
 * 关于页内容层。
 *
 * 布局与 Miuix 官方 AboutPage 一致：
 * - `Layout` 有两个子项，第一项是 logo（带 logo 内边距），
 *   第二项是 `Box(fillMaxSize)`（列表 + 滚动条）；
 * - 测量时先量 logo，把高度写进 [logoHeightPx]，两个子项都从 (0, 0) 叠放；
 * - 列表首项用 `layout` 撑出「logo 高度 - 顶部 inset + 间距」，正好让出 logo 区。
 *
 * 用 `Layout` 量高度而不是 `onSizeChanged`：少一层嵌套 Column，
 * 也不存在「测量层与位移层互相污染」的问题。
 */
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
) {
    val isInDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    var logoHeightPx by remember { mutableIntStateOf(0) }
    val topInset = innerPadding.calculateTopPadding()
    val logoContentPadding = remember(innerPadding) {
        object : PaddingValues by innerPadding {
            override fun calculateTopPadding() = innerPadding.calculateTopPadding() + LogoTopGap
            override fun calculateBottomPadding() = 0.dp
        }
    }

    // 启动器图标走 PackageManager：图标资源在 :app 模块，feature 模块编译期拿不到它的 R。
    // 按目标显示尺寸（px）渲染位图，避免二次缩放糊边。
    val context = LocalContext.current
    val iconSizePx = with(LocalDensity.current) { AppIconSize.roundToPx() }
    val appIcon by produceState<ImageBitmap?>(initialValue = null, context, iconSizePx) {
        value = withContext(Dispatchers.IO) { loadAppIcon(context, iconSizePx) }
    }

    // 玻璃字的三段混色：深浅两套，取自 Miuix 示例的 logoBlend 取值。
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
            // 兜底底色：不支持 AGSL 时 `BgEffectBackground` 退化成裸 Box，
            // 而本页 `Scaffold.containerColor` 是透明，少了这层会露出下层页面。
            .background(MiuixTheme.colorScheme.surface)
            .layerBackdrop(contentBackdrop),
        bgModifier = Modifier.layerBackdrop(logoBackdrop),
        alpha = { 1f - scrollProgressProvider() },
    ) {
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(logoContentPadding),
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
                            // 容器底色跟随深浅模式：自适应图标是方形位图，
                            // 圆角由系统遮罩裁出，容器底色不同色会在圆角处露出异色边缘。
                            .squircleSurface(
                                if (isInDark) AppIconBackdropDark else Color.White,
                                cornerRadius = AppIconCornerRadius,
                            ),
                    ) {
                        val icon = appIcon
                        if (icon != null) {
                            Image(
                                bitmap = icon,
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
                        text = "全能媒体下载与文件转换",
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )

                    Text(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .graphicsLayer {
                                val progress = ((scrollProgressProvider() - 0.05f) / 0.15f).coerceIn(0f, 1f)
                                alpha = 1f - progress
                                scaleX = 1f - progress * 0.05f
                                scaleY = 1f - progress * 0.05f
                            },
                        text = "$versionName（$versionCode）",
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                Box(modifier = Modifier.fillMaxSize()) {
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
                        // 与 demo 一致：过滚表现交给顶栏滚动行为，不再叠加默认 overscroll
                        overscrollEffect = null,
                        contentPadding = PaddingValues(top = topInset),
                    ) {
                        item(key = LogoSpacerKey) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .layout { measurable, constraints ->
                                        // 口径与 demo 相同：logo 高度已含顶部 inset，
                                        // 列表自身还有 contentPadding.top，所以要减掉一份。
                                        val totalHeight = (
                                            logoHeightPx -
                                                topInset.roundToPx() +
                                                LogoListGap.roundToPx()
                                            ).coerceAtLeast(0)
                                        val placeable = measurable.measure(
                                            constraints.copy(minHeight = totalHeight, maxHeight = totalHeight),
                                        )
                                        layout(placeable.width, placeable.height) {
                                            placeable.place(0, 0)
                                        }
                                    },
                            )
                        }

                        // 项目链接在前，许可在后。
                        item(key = "project_links") {
                            val uriHandler = LocalUriHandler.current
                            SmallTitle(text = "项目")
                            GlassCard(
                                modifier = Modifier
                                    .padding(horizontal = GroupGutter)
                                    .padding(bottom = GroupGutter),
                            ) {
                                LinkRow(
                                    title = "项目主页",
                                    summary = OMNI_PROJECT_URL.removePrefix("https://"),
                                    onClick = { uriHandler.openUri(OMNI_PROJECT_URL) },
                                )
                                LinkRow(
                                    title = "问题反馈",
                                    summary = "报告 bug 或提出建议",
                                    onClick = { uriHandler.openUri("$OMNI_PROJECT_URL/issues") },
                                )
                            }
                        }

                        // 开放源代码许可：一行一个可跳转条目，不做折叠展开。
                        item(key = "licenses") {
                            val uriHandler = LocalUriHandler.current
                            SmallTitle(text = "开放源代码许可")
                            GlassCard(
                                modifier = Modifier
                                    .padding(horizontal = GroupGutter)
                                    .padding(bottom = GroupGutter),
                            ) {
                                RuntimeLibraries.forEach { item ->
                                    ArrowPreference(
                                        title = item.name,
                                        summary = "${item.license} · ${item.usage}",
                                        onClick = { uriHandler.openUri(item.url) },
                                    )
                                }
                            }

                            // 参考项目单独一张卡：它们不是依赖，混在一起会让人误以为打进包里了。
                            SmallTitle(text = "参考项目")
                            GlassCard(
                                modifier = Modifier
                                    .padding(horizontal = GroupGutter)
                                    .padding(bottom = GroupGutter),
                            ) {
                                ReferenceProjects.forEach { item ->
                                    ArrowPreference(
                                        title = item.name,
                                        summary = "${item.license} · ${item.usage}",
                                        onClick = { uriHandler.openUri(item.url) },
                                    )
                                }
                            }

                            Text(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = GroupGutter)
                                    .padding(bottom = GroupGutter),
                                text = "各组件协议以对应项目仓库的 LICENSE 为准。" +
                                    "FFmpegKitNext 自带的开源许可全文随 APK 分发（res/raw/license_*.txt）；" +
                                    "本构建为 LGPL 变体，未启用 GPL 组件（不含 x264 / x265）。",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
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

                    VerticalScrollBar(
                        adapter = rememberScrollBarAdapter(listState),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight(),
                        trackPadding = PaddingValues(top = topInset),
                        topAppBarScrollBehavior = scrollBehavior,
                    )
                }
            },
        ) { measurables, constraints ->
            val relaxed = constraints.copy(minWidth = 0, minHeight = 0)
            val logoPlaceable = measurables[0].measure(relaxed)
            if (logoHeightPx != logoPlaceable.height) {
                logoHeightPx = logoPlaceable.height
            }
            val listPlaceable = measurables[1].measure(relaxed)
            val width = constraints.constrainWidth(maxOf(logoPlaceable.width, listPlaceable.width))
            val height = constraints.constrainHeight(maxOf(logoPlaceable.height, listPlaceable.height))
            layout(width, height) {
                logoPlaceable.placeRelative(0, 0)
                listPlaceable.placeRelative(0, 0)
            }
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

// ---------------------------------------------------------------- 数据

/** 许可清单的一条：名称 + 协议 + 用途 + 项目地址（点击跳转）。 */
private data class LicenseItem(
    val name: String,
    val license: String,
    val usage: String,
    val url: String,
)

/** 项目主页。改仓库地址时只需改这一处（关于页的两条链接都从它派生）。 */
private const val OMNI_PROJECT_URL = "https://github.com/AshCrest704/Omni"

private val LogoSpacerKey = "logoSpacer"

/** logo 与第一张卡片之间的呼吸空间。 */
private val LogoListGap = 40.dp

/** logo 区顶部留白（在系统栏 inset 之上额外加的距离），让图标不贴着顶栏下沿。 */
private val LogoTopGap = 52.dp

/** 关于页顶部图标容器的边长。 */
private val AppIconSize = 88.dp

/** 图标容器圆角，与 Miuix 示例 `squircleSurface(Color.White, 24.dp)` 的取值一致。 */
private val AppIconCornerRadius = 24.dp

/**
 * 深色模式下图标容器的打底色。
 *
 * 与 `values-night/colors.xml` 的 `omni_launcher_background`（`#FF242424`）一致：
 * 自适应图标是方形位图、圆角由系统遮罩裁出，容器底色必须与图标自身背景同色，
 * 否则圆角处会露出一圈异色边缘（深色模式下表现为白色毛边）。
 */
private val AppIconBackdropDark = Color(0xFF242424)

/**
 * 第三方组件清单。
 *
 * 协议来源：`gradle/libs.versions.toml` 的实际坐标 + 各自 POM 的 license 声明。
 * 版本号刻意不写死在这里 —— 它们随 `libs.versions.toml` 变动，写死必然过期。
 */
private val RuntimeLibraries = listOf(
    LicenseItem("Miuix", "Apache-2.0", "HyperOS 设计语言的 Compose 组件库", "https://github.com/compose-miuix-ui/miuix"),
    LicenseItem("FFmpegKitNext", "LGPL-3.0", "音视频转码", "https://github.com/arthenica/ffmpeg-kit-next"),
    LicenseItem("FFmpeg", "LGPL-2.1+", "FFmpegKit 内置，未启用 GPL 组件", "https://ffmpeg.org"),
    LicenseItem("AndroidX / Jetpack Compose", "Apache-2.0", "基础框架与界面", "https://github.com/androidx/androidx"),
    LicenseItem("Room", "Apache-2.0", "本地数据库", "https://developer.android.com/jetpack/androidx/releases/room"),
    LicenseItem("DataStore", "Apache-2.0", "设置项持久化", "https://developer.android.com/jetpack/androidx/releases/datastore"),
    LicenseItem("Hilt / Dagger", "Apache-2.0", "依赖注入", "https://dagger.dev"),
    LicenseItem("Kotlin / kotlinx.coroutines", "Apache-2.0", "开发语言与协程运行时", "https://kotlinlang.org"),
    LicenseItem("kotlinx.serialization", "Apache-2.0", "JSON 序列化", "https://github.com/Kotlin/kotlinx.serialization"),
    LicenseItem("OkHttp", "Apache-2.0", "HTTP 客户端", "https://square.github.io/okhttp"),
    LicenseItem("Coil", "Apache-2.0", "图片加载与缓存", "https://coil-kt.github.io/coil"),
    LicenseItem("HiddenApiBypass", "Apache-2.0", "预测性返回手势的隐藏 API 豁免", "https://github.com/LSPosed/AndroidHiddenApiBypass"),
    LicenseItem("Timber", "Apache-2.0", "日志封装", "https://github.com/JakeWharton/timber"),
)

/**
 * 开发时参考过的项目（**不是依赖**，不会被编译进 APK）。
 */
private val ReferenceProjects = listOf(
    LicenseItem("Miuix 官方示例", "Apache-2.0", "OS3 背景效果与页面结构", "https://github.com/compose-miuix-ui/miuix"),
    LicenseItem("Mishka", "GPL-3.0", "设计参考（未复制其 GPL 代码）", "https://github.com/YuKongA/Mishka"),
    LicenseItem("OmniDownloader", "MIT", "抖音 WebView 捕获方案", "https://github.com/baishu136/OmniDownloader"),
)

// ---------------------------------------------------------------- 小工具

/**
 * 取本应用的启动器图标并转成 [ImageBitmap]。
 *
 * 走 `PackageManager.getApplicationIcon` 而不是 `painterResource`：
 * 图标资源住在 `:app` 模块，feature 模块编译期看不到它的 `R`；
 * 且它返回的是系统已合成的自适应图标，与桌面观感一致。
 * 失败（资源缺失 / OOM）返回 null，调用方跳过图标绘制。
 */
private fun loadAppIcon(context: Context, sizePx: Int): ImageBitmap? = runCatching {
    val drawable = context.packageManager.getApplicationIcon(context.packageName)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(Canvas(bitmap))
    bitmap.asImageBitmap()
}.getOrNull()
