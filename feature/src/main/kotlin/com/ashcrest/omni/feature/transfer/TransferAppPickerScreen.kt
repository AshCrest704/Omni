package com.ashcrest.omni.feature.transfer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.ui.component.ModalOverlayHost
import com.ashcrest.omni.core.ui.component.TopLayer
import com.ashcrest.omni.feature.settings.SettingsPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassSearchOverlay
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassSearchBarAlpha
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 应用列表的排序方式。 */
internal enum class AppSort(val label: String) {
    NAME("应用名"),
    PACKAGE("包名"),
    INSTALL_TIME("安装时间"),
    UPDATE_TIME("更新时间"),
}

/**
 * 「选择应用」二级页。
 *
 * ## 顶栏（从左到右）
 *
 * `Search`（GlassSearchOverlay）/ `Sort1`（排序 + 倒序）/ `More`（三类过滤）。
 * 两个下拉菜单**互斥**（打开一个先关另一个）；都渲染在 `SettingsPage` 的
 * `popups` 槽（已在 `TopLayer` 之上），保证层级在顶栏按钮之上。
 *
 * ## 列表（图 6 样式）
 *
 * 一张连续大卡：首行圆上角、末行圆下角、中间直角，行间无间距无分隔线。
 * 每行：左图标 + 右标题；标题下 `软件大小 | 软件版本`，再换行是包名。
 *
 * ## 性能
 *
 * 扫描走 `produceState` + `Dispatchers.IO`；图标按行懒加载、滚出即释放；
 * 列表是 keyed `LazyColumn`，只组合可见行。
 */
@Composable
fun TransferAppPickerScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showSystemApps by remember { mutableStateOf(false) }
    var showFrameworkApps by remember { mutableStateOf(false) }
    var showOverlayApps by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(AppSort.NAME) }
    var descending by remember { mutableStateOf(false) }

    var searchExpanded by remember { mutableStateOf(false) }
    val searchBarAlpha = rememberGlassSearchBarAlpha(searchExpanded)

    val sortAnchor = rememberGlassPopupAnchor()
    var sortMenuOpen by remember { mutableStateOf(false) }
    val moreAnchor = rememberGlassPopupAnchor()
    var moreMenuOpen by remember { mutableStateOf(false) }

    // 全量元数据：IO 线程扫描一次；null 表示尚未扫完
    val loadedApps by produceState<List<AppListEntry>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { loadAppMetadata(context) }
    }

    val apps = remember(
        loadedApps, showSystemApps, showFrameworkApps, showOverlayApps, sort, descending,
    ) {
        filterAndSortApps(
            all = loadedApps.orEmpty(),
            showSystem = showSystemApps,
            showFramework = showFrameworkApps,
            showOverlay = showOverlayApps,
            sort = sort,
            descending = descending,
        )
    }

    val onPick: (AppListEntry) -> Unit = remember(scope, context, onBack) {
        { app ->
            scope.launch {
                val dest = withContext(Dispatchers.IO) {
                    copyApkToCache(context, app.sourceDir, app.label)
                }
                if (dest != null) {
                    TransferAppPickRelay.submit(
                        TransferAppPickRelay.PickedApp(
                            label = app.label,
                            packageName = app.packageName,
                            apkPath = dest.absolutePath,
                            size = dest.length(),
                        ),
                    )
                    onBack()
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    SettingsPage(
        title = "选择应用",
        onBack = onBack,
        blurEnabled = blurEnabled,
        actions = {
            // GlassTopAppBar 的 actions 是无间距 Row，直接并排会贴在一起；
            // 用 Row(spacedBy(8.dp)) 显式留间距（与传输页、官方 GlassPage 同写法）
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassIconButton(
                onClick = {
                    sortMenuOpen = false
                    moreMenuOpen = false
                    searchExpanded = true
                },
                modifier = Modifier.glassSearchBarTransition(searchExpanded) { searchBarAlpha.value },
            ) {
                Icon(
                    imageVector = remember { MiuixIcons.Symbol.Search.toImageVector(defaultSize = 28.dp) },
                    contentDescription = "搜索",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
            GlassIconButton(
                onClick = {
                    // 互斥：打开排序前先关掉「更多」
                    moreMenuOpen = false
                    sortMenuOpen = true
                },
                modifier = Modifier.glassPopupAnchor(sortAnchor, cornerRadius = 24.dp),
            ) {
                Icon(
                    imageVector = remember { MiuixIcons.Symbol.Sort1.toImageVector(defaultSize = 28.dp) },
                    contentDescription = "排序",
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.glassPopupAnchorContent(sortAnchor),
                )
            }
            GlassIconButton(
                onClick = {
                    // 互斥：打开「更多」前先关掉排序
                    sortMenuOpen = false
                    moreMenuOpen = true
                },
                modifier = Modifier.glassPopupAnchor(moreAnchor, cornerRadius = 24.dp),
            ) {
                Icon(
                    imageVector = remember { MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp) },
                    contentDescription = "更多",
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.glassPopupAnchorContent(moreAnchor),
                )
            }
            }
        },
        popups = { samplingBackdrop ->
            // ## 必须提交到 TopLayer
            //
            // Scaffold 的内容盒在 topBar 下面，GlassIconDropdownMenu 画在内容盒里
            // 就会被顶栏裁掉、且顶栏按钮（Sort1/More）压到菜单上面。
            // 与设置页的 DropdownPopup 同样处理：提交到 TopLayer（由 TopLayerHost 渲染在页面之上）。
            ModalOverlayHost(active = sortMenuOpen || moreMenuOpen)
            TopLayer {
            // 排序：四项字段 → 分隔线 → 倒序
            // （DropdownEntry 每组之间由组件自动画分隔线）
            GlassIconDropdownMenu(
                show = sortMenuOpen,
                onDismissRequest = { sortMenuOpen = false },
                anchor = sortAnchor,
                anchorContent = {
                    Icon(
                        imageVector = remember { MiuixIcons.Symbol.Sort1.toImageVector(defaultSize = 28.dp) },
                        contentDescription = null,
                    )
                },
                entries = listOf(
                    DropdownEntry(
                        items = AppSort.entries.map { option ->
                            DropdownItem(
                                text = option.label,
                                selected = sort == option,
                                onClick = {
                                    sort = option
                                    sortMenuOpen = false
                                },
                            )
                        },
                    ),
                    DropdownEntry(
                        items = listOf(
                            DropdownItem(
                                text = "倒序",
                                selected = descending,
                                onClick = {
                                    descending = !descending
                                    sortMenuOpen = false
                                },
                            ),
                        ),
                    ),
                ),
                backdrop = samplingBackdrop,
                collapseOnSelection = false,
            )

            // 更多：三类过滤开关
            GlassIconDropdownMenu(
                show = moreMenuOpen,
                onDismissRequest = { moreMenuOpen = false },
                anchor = moreAnchor,
                anchorContent = {
                    Icon(
                        imageVector = remember { MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp) },
                        contentDescription = null,
                    )
                },
                entries = listOf(
                    DropdownEntry(
                        items = listOf(
                            DropdownItem(
                                text = "显示系统应用",
                                selected = showSystemApps,
                                onClick = {
                                    showSystemApps = !showSystemApps
                                    moreMenuOpen = false
                                },
                            ),
                            DropdownItem(
                                text = "显示系统框架应用",
                                selected = showFrameworkApps,
                                onClick = {
                                    showFrameworkApps = !showFrameworkApps
                                    moreMenuOpen = false
                                },
                            ),
                            DropdownItem(
                                text = "显示 Overlay 应用",
                                selected = showOverlayApps,
                                onClick = {
                                    showOverlayApps = !showOverlayApps
                                    moreMenuOpen = false
                                },
                            ),
                        ),
                    ),
                ),
                backdrop = samplingBackdrop,
                collapseOnSelection = false,
            )
            }
        },
    ) {
        // 直接在 SettingsPage 的 LazyListScope 上注册 items：
        // 若再包一层 LazyColumn，会在外层 LazyColumn 的 item 里测量到无限高度而崩溃。
        val loaded = loadedApps
        if (loaded == null || apps.isEmpty()) {
            item(key = "apps-placeholder") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 12.dp, bottom = 12.dp),
                ) {
                    Text(
                        text = if (loaded == null) "正在读取应用列表…" else "没有符合条件的应用",
                        style = MiuixTheme.textStyles.body1,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(
                count = apps.size,
                key = { index -> apps[index].packageName },
            ) { index ->
                val app = apps[index]
                AppRowCard(
                    app = app,
                    isFirst = index == 0,
                    isLast = index == apps.lastIndex,
                    onClick = { onPick(app) },
                )
            }
        }
    }

    AppSearchOverlay(
        expanded = searchExpanded,
        onDismiss = { searchExpanded = false },
        allApps = loadedApps.orEmpty(),
        onPick = { app ->
            searchExpanded = false
            onPick(app)
        },
    )
    }
}

/** 单行应用（连续卡的一行）。 */
@Composable
private fun AppRowCard(
    app: AppListEntry,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, key1 = app.packageName) {
        value = withContext(Dispatchers.IO) { loadAppIcon(context, app.packageName) }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(
                RoundedCornerShape(
                    topStart = if (isFirst) 16.dp else 0.dp,
                    topEnd = if (isFirst) 16.dp else 0.dp,
                    bottomStart = if (isLast) 16.dp else 0.dp,
                    bottomEnd = if (isLast) 16.dp else 0.dp,
                ),
            ),
        cornerRadius = 0.dp,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(44.dp)) {
                icon?.let { bmp ->
                    Image(
                        bitmap = bmp,
                        contentDescription = app.label,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${Formats.bytes(app.apkSize)} | ${app.versionName.ifBlank { "未知版本" }}",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = app.packageName,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 搜索浮层：应用名 / 包名 / 拼音首字母模糊匹配。 */
@Composable
private fun AppSearchOverlay(
    expanded: Boolean,
    onDismiss: () -> Unit,
    allApps: List<AppListEntry>,
    onPick: (AppListEntry) -> Unit,
) {
    val searchListState = rememberLazyListState()
    val searchBarPadding = GlassSearchOverlayDefaults.VerticalPadding
    val searchResultTopPadding = 12.dp
    val topInsets = WindowInsets.statusBars
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    GlassSearchOverlay(
        expanded = expanded,
        onDismissRequest = onDismiss,
        scrollMaterialThreshold = searchBarPadding + searchResultTopPadding,
        label = "搜索应用名或包名",
        topInsets = topInsets,
        searchIcon = MiuixIcons.Symbol.Search.toImageVector(),
        closeIcon = MiuixIcons.Symbol.Close1.toImageVector(),
        scrollOffset = {
            when {
                searchListState.layoutInfo.totalItemsCount == 0 -> 0f
                searchListState.firstVisibleItemIndex > 0 -> Float.MAX_VALUE
                else -> searchListState.firstVisibleItemScrollOffset.toFloat()
            }
        },
    ) { query ->
        val matched = remember(query, allApps) { searchApps(allApps, query) }
        val searchContentTop =
            topInset + GlassSearchOverlayDefaults.BarHeight +
                searchBarPadding * 2 + searchResultTopPadding
        LazyColumn(
            state = searchListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 0.dp,
                top = searchContentTop,
                end = 0.dp,
                bottom = 16.dp,
            ),
        ) {
            items(
                count = matched.size,
                key = { index -> matched[index].packageName },
            ) { index ->
                val app = matched[index]
                AppRowCard(
                    app = app,
                    isFirst = index == 0,
                    isLast = index == matched.lastIndex,
                    onClick = { onPick(app) },
                )
            }
        }
    }
}

/**
 * 应用搜索：应用名 / 包名 / **拼音首字母** 模糊匹配。
 *
 * 例：`wx` 命中「微信」，`txsp` 命中「腾讯视频」，`omni` 命中包名含 omni 的应用。
 */
internal fun searchApps(all: List<AppListEntry>, query: String): List<AppListEntry> {
    if (query.isBlank()) return all
    return all.filter { app ->
        PinyinIndex.matches(
            label = app.label,
            packageName = app.packageName,
            initials = app.pinyinInitials,
            query = query,
        )
    }
}

/** 列表项所需的元数据（**不含图标**，图标按需解码）。 */
internal data class AppListEntry(
    val label: String,
    val packageName: String,
    val versionName: String,
    val sourceDir: String,
    val apkSize: Long,
    /** 安装时间（毫秒）。 */
    val firstInstallTime: Long,
    /** 最后更新时间（毫秒）。 */
    val lastUpdateTime: Long,
    /** 系统应用（`FLAG_SYSTEM`）。 */
    val isSystem: Boolean,
    /** 系统框架应用：`FLAG_SYSTEM` 且没有启动入口。 */
    val isFramework: Boolean,
    /** Overlay 应用（`FLAG_OVERLAY`）。 */
    val isOverlay: Boolean,
    /** 预先算好的拼音首字母串（扫描时算一次，搜索时直接比较）。 */
    val pinyinInitials: String = "",
)

/**
 * 扫描已安装应用的**元数据**（不碰图标）。
 *
 * 走 `getInstalledApplications` 而不是 `queryIntentActivities(MAIN/LAUNCHER)`：
 * 后者天然看不到系统框架与 Overlay 包，而三个过滤开关正需要它们。
 * 但只有带启动入口的应用才是「可发送的应用」，所以额外查一次 launcher 集合来区分。
 *
 * **注意**：`getInstalledApplications` 受包可见性限制，manifest 必须有
 * `QUERY_ALL_PACKAGES`（已声明），否则只会返回自身 —— 上一版应用页只剩
 * 「应用 (1)」就是这个原因。
 */
internal fun loadAppMetadata(context: Context): List<AppListEntry> = runCatching {
    val pm = context.packageManager
    val launcherPackages = runCatching {
        pm.queryIntentActivities(
            android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER),
            0,
        ).mapNotNull { it.activityInfo?.packageName }.toSet()
    }.getOrDefault(emptySet())

    val installed = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
    }.getOrDefault(emptyList())

    installed.mapNotNull { ai ->
        val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isOverlay = (ai.flags and OVERLAY_FLAG) != 0
        val hasLauncher = ai.packageName in launcherPackages
        val isFramework = isSystem && !hasLauncher

        val pkgInfo = runCatching { pm.getPackageInfo(ai.packageName, 0) }.getOrNull()
        val label = runCatching { pm.getApplicationLabel(ai).toString() }
            .getOrDefault(ai.packageName)
        AppListEntry(
            label = label,
            packageName = ai.packageName,
            versionName = pkgInfo?.versionName.orEmpty(),
            sourceDir = ai.sourceDir,
            apkSize = runCatching { java.io.File(ai.sourceDir).length() }.getOrDefault(0L),
            firstInstallTime = pkgInfo?.firstInstallTime ?: 0L,
            lastUpdateTime = pkgInfo?.lastUpdateTime ?: 0L,
            isSystem = isSystem,
            isFramework = isFramework,
            isOverlay = isOverlay,
            pinyinInitials = PinyinIndex.initials(label),
        )
    }.distinctBy { it.packageName }
}.getOrDefault(emptyList())

/** 按开关过滤 + 按选择排序。纯函数，便于单测。 */
internal fun filterAndSortApps(
    all: List<AppListEntry>,
    showSystem: Boolean,
    showFramework: Boolean,
    showOverlay: Boolean,
    sort: AppSort,
    descending: Boolean,
): List<AppListEntry> {
    val filtered = all.filter { app ->
        when {
            app.isOverlay -> showOverlay
            app.isFramework -> showFramework
            app.isSystem -> showSystem
            else -> true
        }
    }
    val comparator: Comparator<AppListEntry> = when (sort) {
        AppSort.NAME -> compareBy { it.label.lowercase() }
        AppSort.PACKAGE -> compareBy { it.packageName.lowercase() }
        AppSort.INSTALL_TIME -> compareBy { it.firstInstallTime }
        AppSort.UPDATE_TIME -> compareBy { it.lastUpdateTime }
    }
    return if (descending) filtered.sortedWith(comparator.reversed()) else filtered.sortedWith(comparator)
}

/** 按需解码单个应用图标（IO 线程调用）。 */
private fun loadAppIcon(context: Context, packageName: String): ImageBitmap? = runCatching {
    val pm = context.packageManager
    val drawable = pm.getApplicationIcon(packageName)
    val px = 96
    val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
    drawable.setBounds(0, 0, px, px)
    drawable.draw(android.graphics.Canvas(bmp))
    bmp.asImageBitmap()
}.getOrNull()

private fun copyApkToCache(context: Context, sourceDir: String, label: String): java.io.File? = runCatching {
    val src = java.io.File(sourceDir)
    if (!src.exists()) return null
    val dir = java.io.File(context.cacheDir, "transfer/outbox").apply { mkdirs() }
    val safe = label.replace('/', '_').replace('\\', '_')
    val out = java.io.File(dir, "$safe.apk")
    src.inputStream().use { input ->
        out.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
    }
    out
}.getOrNull()

/** `ApplicationInfo.FLAG_OVERLAY`（API 29+ 才有常量，用字面量保证低版本可编译）。 */
private const val OVERLAY_FLAG = 1 shl 7
