package com.ashcrest.omni.feature.transfer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import com.ashcrest.omni.feature.settings.SettingsPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 应用列表的排序方式。
 */
internal enum class AppSort(val label: String) {
    NAME("应用名"),
    PACKAGE("包名"),
    INSTALL_TIME("安装时间"),
    UPDATE_TIME("更新时间"),
}

/**
 * 「选择应用」二级页。
 *
 * 每项：左侧应用图标 + 右侧标题；下方 `<apk 大小> | <版本>`；最底部软件包名。
 *
 * ## 性能（这页之前「加载半天」）
 *
 * 旧实现有三个问题，都会让进页面卡住：
 * 1. `remember { loadAppsWithIcon(context) }` 在**组合期主线程**同步跑完整扫描：
 *    对每个应用 `loadIcon`（解 drawable）+ `getPackageInfo`（IPC）+ `File.length()`，
 *    几百个应用就是几百次 IPC 与位图分配；
 * 2. 图标在扫描时全部解码成 96px 位图并常驻，内存与 GC 压力大；
 * 3. 列表用 `SettingsGroup` + `forEach` 一次性组合**所有**行，没有虚拟化。
 *
 * 现在：
 * - 扫描放到 `produceState` + `Dispatchers.IO`，页面先出「正在读取…」再出列表；
 * - 只取元数据（label / 包名 / 版本 / 大小 / 时间），**图标懒加载**，
 *   每行用 `produceState` 按需解码自己的图标，滚出屏幕即释放；
 * - 列表改成 `LazyColumn` 的 keyed items，只组合可见行。
 */
@Composable
fun TransferAppPickerScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 过滤开关（More 菜单）
    var showSystemApps by remember { mutableStateOf(false) }
    var showFrameworkApps by remember { mutableStateOf(false) }
    var showOverlayApps by remember { mutableStateOf(false) }
    // 排序（Sort1 菜单）
    var sort by remember { mutableStateOf(AppSort.NAME) }
    var descending by remember { mutableStateOf(false) }

    val sortAnchor = rememberGlassPopupAnchor()
    var sortMenuOpen by remember { mutableStateOf(false) }
    val moreAnchor = rememberGlassPopupAnchor()
    var moreMenuOpen by remember { mutableStateOf(false) }

    // 全量元数据：IO 线程扫描一次。
    // 用 null 表示「还没扫完」——空列表无法区分「加载中」与「真的没有应用」，
    // 否则首帧会先闪一下「正在读取」再跳成列表，观感上就是「加载半天还闪」。
    val loadedApps by produceState<List<AppListEntry>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { loadAppMetadata(context) }
    }

    val apps = remember(loadedApps, showSystemApps, showFrameworkApps, showOverlayApps, sort, descending) {
        filterAndSortApps(
            all = loadedApps.orEmpty(),
            showSystem = showSystemApps,
            showFramework = showFrameworkApps,
            showOverlay = showOverlayApps,
            sort = sort,
            descending = descending,
        )
    }

    SettingsPage(
        title = "选择应用",
        onBack = onBack,
        blurEnabled = blurEnabled,
        actions = {
            GlassIconButton(
                onClick = { sortMenuOpen = true },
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
                onClick = { moreMenuOpen = true },
                modifier = Modifier.glassPopupAnchor(moreAnchor, cornerRadius = 24.dp),
            ) {
                Icon(
                    imageVector = remember { MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp) },
                    contentDescription = "更多",
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.glassPopupAnchorContent(moreAnchor),
                )
            }
        },
        popups = { samplingBackdrop ->
            // 排序菜单：前四条为排序字段，分隔线后是「倒序」开关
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

            // 更多菜单：三个过滤开关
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
        },
    ) {
        val loaded = loadedApps
        if (loaded == null) {
            item(key = "loading") {
                SettingsGroup(title = "应用") {
                    BasicComponent(
                        title = "正在读取应用列表…",
                        summary = "首次进入需要扫描已安装应用，请稍候",
                    )
                }
            }
        } else {
            item(key = "summary") {
                SettingsGroup(title = "应用（${apps.size}）") {
                    BasicComponent(
                        title = "排序：${sort.label}${if (descending) "（倒序）" else ""}",
                        summary = buildString {
                            append("可启动应用 ${loaded.count { !it.isSystem }} 个")
                            if (showSystemApps) append(" · 含系统应用")
                            if (showFrameworkApps) append(" · 含框架")
                            if (showOverlayApps) append(" · 含 Overlay")
                        },
                    )
                }
            }

            items(
                count = apps.size,
                key = { index -> apps[index].packageName },
            ) { index ->
                val app = apps[index]
                AppRow(
                    app = app,
                    onPick = {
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
                    },
                )
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/**
 * 一行应用。
 *
 * 图标在这里**按需解码**（`produceState` + IO），滚出组合即释放，
 * 不再像旧实现那样扫描阶段就把所有图标解码常驻。
 */
@Composable
private fun AppRow(app: AppListEntry, onPick: () -> Unit) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, key1 = app.packageName) {
        value = withContext(Dispatchers.IO) { loadAppIcon(context, app.packageName) }
    }

    BasicComponent(
        title = app.label,
        summary = buildString {
            append(Formats.bytes(app.apkSize))
            append(" | ")
            append(app.versionName.ifBlank { "未知版本" })
            append("\n")
            append(app.packageName)
        },
        startAction = {
            Box(modifier = Modifier.size(40.dp)) {
                icon?.let { bmp ->
                    Image(
                        bitmap = bmp,
                        contentDescription = app.label,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
        },
        onClick = onPick,
    )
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
    /** 系统框架应用：`FLAG_SYSTEM` 且没有启动入口（只有 `ApplicationInfo`，无 launcher activity）。 */
    val isFramework: Boolean,
    /** Overlay 应用（`FLAG_OVERLAY` / 资源覆盖包）。 */
    val isOverlay: Boolean,
)

/**
 * 扫描已安装应用的**元数据**（不碰图标）。
 *
 * 走 `getInstalledApplications` 而不是 `queryIntentActivities(MAIN/LAUNCHER)`：
 * 后者天然看不到系统框架与 Overlay 包，而这三个过滤开关正需要它们。
 * 但只有带启动入口的应用才是「可发送的应用」——用户真正想发的是能打开的 App，
 * 所以额外查一次 launcher 集合并据此区分「普通应用 / 系统应用 / 框架」。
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
        val isOverlay = runCatching {
            (ai.flags and OVERLAY_FLAG) != 0
        }.getOrDefault(false)
        val hasLauncher = ai.packageName in launcherPackages
        // 框架：系统包且没有启动入口（如 com.android.systemui 之外的资源/服务包）
        val isFramework = isSystem && !hasLauncher

        val pkgInfo = runCatching { pm.getPackageInfo(ai.packageName, 0) }.getOrNull()
        AppListEntry(
            label = runCatching { pm.getApplicationLabel(ai).toString() }
                .getOrDefault(ai.packageName),
            packageName = ai.packageName,
            versionName = pkgInfo?.versionName.orEmpty(),
            sourceDir = ai.sourceDir,
            apkSize = runCatching { java.io.File(ai.sourceDir).length() }.getOrDefault(0L),
            firstInstallTime = pkgInfo?.firstInstallTime ?: 0L,
            lastUpdateTime = pkgInfo?.lastUpdateTime ?: 0L,
            isSystem = isSystem,
            isFramework = isFramework,
            isOverlay = isOverlay,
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
            // Overlay 包单独一类，只有开了「显示 Overlay 应用」才出现
            app.isOverlay -> showOverlay
            // 框架包（系统且无启动入口）
            app.isFramework -> showFramework
            // 普通系统应用
            app.isSystem -> showSystem
            // 用户应用：始终显示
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

/** `ApplicationInfo.FLAG_OVERLAY`（API 29+ 才有常量，这里直接用字面量保证低版本也能编译）。 */
private const val OVERLAY_FLAG = 1 shl 7
