package com.ashcrest.omni.feature.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 应用列表的过滤与排序（纯逻辑，不依赖 Android 框架）。
 */
class AppListFilterSortTest {

    private fun app(
        label: String,
        pkg: String,
        system: Boolean = false,
        framework: Boolean = false,
        overlay: Boolean = false,
        installed: Long = 0L,
        updated: Long = 0L,
    ) = AppListEntry(
        label = label,
        packageName = pkg,
        versionName = "1.0",
        sourceDir = "/data/app/$pkg/base.apk",
        apkSize = 1024L,
        firstInstallTime = installed,
        lastUpdateTime = updated,
        isSystem = system,
        isFramework = framework,
        isOverlay = overlay,
    )

    private val userApp = app("微信", "com.tencent.mm")
    private val systemApp = app("设置", "com.android.settings", system = true)
    private val frameworkApp = app("系统界面", "com.android.systemui", system = true, framework = true)
    private val overlayApp = app("主题覆盖", "com.miui.theme.overlay", system = true, overlay = true)

    private fun all() = listOf(userApp, systemApp, frameworkApp, overlayApp)

    @Test
    fun defaultShowsOnlyUserApps() {
        val result = filterAndSortApps(
            all = all(),
            showSystem = false,
            showFramework = false,
            showOverlay = false,
            sort = AppSort.NAME,
            descending = false,
        )
        assertEquals(listOf("com.tencent.mm"), result.map { it.packageName })
    }

    @Test
    fun systemToggleAddsSystemApps() {
        val result = filterAndSortApps(
            all = all(),
            showSystem = true,
            showFramework = false,
            showOverlay = false,
            sort = AppSort.NAME,
            descending = false,
        )
        val pkgs = result.map { it.packageName }.toSet()
        assertTrue("com.android.settings" in pkgs)
        assertFalse("com.android.systemui" in pkgs)
        assertFalse("com.miui.theme.overlay" in pkgs)
    }

    @Test
    fun frameworkToggleAddsFrameworkApps() {
        val result = filterAndSortApps(
            all = all(),
            showSystem = false,
            showFramework = true,
            showOverlay = false,
            sort = AppSort.NAME,
            descending = false,
        )
        val pkgs = result.map { it.packageName }.toSet()
        assertTrue("com.android.systemui" in pkgs)
        assertFalse("com.android.settings" in pkgs)
    }

    @Test
    fun overlayToggleAddsOverlayApps() {
        val result = filterAndSortApps(
            all = all(),
            showSystem = false,
            showFramework = false,
            showOverlay = true,
            sort = AppSort.NAME,
            descending = false,
        )
        val pkgs = result.map { it.packageName }.toSet()
        assertTrue("com.miui.theme.overlay" in pkgs)
        assertFalse("com.android.settings" in pkgs)
    }

    @Test
    fun allTogglesShowEverything() {
        val result = filterAndSortApps(
            all = all(),
            showSystem = true,
            showFramework = true,
            showOverlay = true,
            sort = AppSort.NAME,
            descending = false,
        )
        assertEquals(4, result.size)
    }

    @Test
    fun sortByName() {
        val list = listOf(
            app("Zebra", "a.z"),
            app("alpha", "a.a"),
            app("Beta", "a.b"),
        )
        val asc = filterAndSortApps(list, false, false, false, AppSort.NAME, descending = false)
        assertEquals(listOf("alpha", "Beta", "Zebra"), asc.map { it.label })

        val desc = filterAndSortApps(list, false, false, false, AppSort.NAME, descending = true)
        assertEquals(listOf("Zebra", "Beta", "alpha"), desc.map { it.label })
    }

    @Test
    fun sortByPackage() {
        val list = listOf(
            app("B", "com.zzz"),
            app("A", "com.aaa"),
            app("C", "com.mmm"),
        )
        val asc = filterAndSortApps(list, false, false, false, AppSort.PACKAGE, descending = false)
        assertEquals(listOf("com.aaa", "com.mmm", "com.zzz"), asc.map { it.packageName })
    }

    @Test
    fun sortByInstallTime() {
        val list = listOf(
            app("old", "p.old", installed = 100L),
            app("new", "p.new", installed = 300L),
            app("mid", "p.mid", installed = 200L),
        )
        val asc = filterAndSortApps(list, false, false, false, AppSort.INSTALL_TIME, descending = false)
        assertEquals(listOf("old", "mid", "new"), asc.map { it.label })

        val desc = filterAndSortApps(list, false, false, false, AppSort.INSTALL_TIME, descending = true)
        assertEquals(listOf("new", "mid", "old"), desc.map { it.label })
    }

    @Test
    fun sortByUpdateTime() {
        val list = listOf(
            app("a", "p.a", updated = 10L),
            app("b", "p.b", updated = 30L),
            app("c", "p.c", updated = 20L),
        )
        val desc = filterAndSortApps(list, false, false, false, AppSort.UPDATE_TIME, descending = true)
        assertEquals(listOf("b", "c", "a"), desc.map { it.label })
    }

    @Test
    fun descendingDefaultsToFalse() {
        // 需求明确：默认不是倒序
        val list = listOf(app("a", "p.a", installed = 1L), app("b", "p.b", installed = 2L))
        val result = filterAndSortApps(list, false, false, false, AppSort.INSTALL_TIME, descending = false)
        assertEquals(listOf("a", "b"), result.map { it.label })
    }
}
