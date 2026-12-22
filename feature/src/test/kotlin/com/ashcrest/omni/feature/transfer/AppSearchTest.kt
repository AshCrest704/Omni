package com.ashcrest.omni.feature.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 应用搜索：应用名 / 包名 / 拼音首字母 模糊匹配。
 */
class AppSearchTest {

    private fun app(label: String, pkg: String, initials: String = PinyinIndex.initials(label)) =
        AppListEntry(
            label = label,
            packageName = pkg,
            versionName = "1.0",
            sourceDir = "/data/app/$pkg/base.apk",
            apkSize = 1L,
            firstInstallTime = 0L,
            lastUpdateTime = 0L,
            isSystem = false,
            isFramework = false,
            isOverlay = false,
            pinyinInitials = initials,
        )

    private val apps = listOf(
        app("微信", "com.tencent.mm"),
        app("哔哩哔哩", "tv.danmaku.bili"),
        app("腾讯视频", "com.tencent.qqlive"),
        app("QQ音乐", "com.tencent.qqmusic"),
        app("Omni", "com.ashcrest.omni"),
    )

    @Test
    fun emptyQueryReturnsAll() {
        assertEquals(apps, searchApps(apps, ""))
        assertEquals(apps, searchApps(apps, "   "))
    }

    @Test
    fun matchesLabelSubstring() {
        val result = searchApps(apps, "微信")
        assertEquals(listOf("com.tencent.mm"), result.map { it.packageName })
    }

    @Test
    fun matchesPackageSubstring() {
        val result = searchApps(apps, "danmaku")
        assertEquals(listOf("tv.danmaku.bili"), result.map { it.packageName })
    }

    @Test
    fun matchesPinyinInitials() {
        // wx -> 微信
        assertEquals(listOf("com.tencent.mm"), searchApps(apps, "wx").map { it.packageName })
        // txsp -> 腾讯视频
        assertEquals(listOf("com.tencent.qqlive"), searchApps(apps, "txsp").map { it.packageName })
        // blbl -> 哔哩哔哩（二级汉字也要能转）
        assertEquals(listOf("tv.danmaku.bili"), searchApps(apps, "blbl").map { it.packageName })
    }

    @Test
    fun matchesCaseInsensitive() {
        val result = searchApps(apps, "OMNI")
        assertTrue(result.any { it.packageName == "com.ashcrest.omni" })
    }

    @Test
    fun pinyinInitialsOfChinese() {
        assertEquals("wx", PinyinIndex.initials("微信"))
        assertEquals("blbl", PinyinIndex.initials("哔哩哔哩"))
        assertEquals("qqyl", PinyinIndex.initials("QQ音乐"))
    }

    @Test
    fun noMatchReturnsEmpty() {
        assertEquals(emptyList<AppListEntry>(), searchApps(apps, "不存在的东西xyz"))
    }
}
