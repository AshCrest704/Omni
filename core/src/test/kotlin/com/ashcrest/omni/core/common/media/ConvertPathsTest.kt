package com.ashcrest.omni.core.common.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 转换输出路径测试。
 *
 * 这里守的是两件事：
 * 1. 默认展示路径必须是 `Download/Omni/格式转换`（省略 /storage/emulated/0 前缀，但保留 Download）
 * 2. SAF tree uri 能稳定解析成可读路径 —— 解析不出来也不能崩
 */
class ConvertPathsTest {

    @Test
    fun `relative dir is Omni not Download prefixed`() {
        assertEquals("Omni/格式转换", ConvertPaths.RELATIVE_DIR)
        assertFalse(
            "主路径不应带 Download/ 前缀，否则会落到 Download/Omni/格式转换",
            ConvertPaths.RELATIVE_DIR.startsWith("Download/"),
        )
    }

    @Test
    fun `fallback dir keeps Download prefix`() {
        assertEquals("Download/Omni/格式转换", ConvertPaths.FALLBACK_RELATIVE_DIR)
    }

    @Test
    fun `default display path omits storage root`() {
        assertEquals("Download/Omni/格式转换", ConvertPaths.DEFAULT_DISPLAY_PATH)
        assertFalse(ConvertPaths.DEFAULT_DISPLAY_PATH.contains("/storage/emulated/0"))
    }

    @Test
    fun `blank tree uri falls back to default path`() {
        assertEquals("Download/Omni/格式转换", ConvertPaths.displayPath(""))
        assertEquals("Download/Omni/格式转换", ConvertPaths.displayPath("   "))
    }

    @Test
    fun `parses primary external storage tree uri`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AOmni%2F%E6%A0%BC%E5%BC%8F%E8%BD%AC%E6%8D%A2"
        assertEquals("/Omni/格式转换", ConvertPaths.treeUriToDisplayPath(uri))
    }

    @Test
    fun `parses nested directory tree uri`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AMovies%2F%E5%B7%B2%E8%BD%AC%E6%8D%A2"
        assertEquals("/Movies/已转换", ConvertPaths.treeUriToDisplayPath(uri))
    }

    @Test
    fun `strips document suffix from tree uri`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AOmni/document/primary%3AOmni"
        assertEquals("/Omni", ConvertPaths.treeUriToDisplayPath(uri))
    }

    @Test
    fun `parses primary root tree uri`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3A"
        assertEquals("/", ConvertPaths.treeUriToDisplayPath(uri))
    }

    @Test
    fun `unknown provider uri does not crash`() {
        val uri = "content://com.example.weird.provider/whatever"
        // 只要不抛异常即可，具体文案不重要
        assertTrue(ConvertPaths.treeUriToDisplayPath(uri).isNotEmpty())
    }

    @Test
    fun `strip storage root keeps short paths intact`() {
        assertEquals(
            "/Omni/格式转换",
            ConvertPaths.stripStorageRoot("/storage/emulated/0/Omni/格式转换"),
        )
        assertEquals("/Omni", ConvertPaths.stripStorageRoot("/Omni"))
        assertEquals("/", ConvertPaths.stripStorageRoot("/storage/emulated/0"))
    }

    @Test
    fun `ellipsize keeps both ends`() {
        val text = "/Omni/一个非常非常非常长的目录名字用于测试截断"
        val out = ConvertPaths.ellipsizeMiddle(text, 12)
        assertEquals(12, out.length)
        assertTrue(out.contains("…"))
        assertTrue("应保留开头", out.startsWith("/Omni"))
        assertTrue("应保留结尾", out.endsWith(text.takeLast(1)))
    }

    @Test
    fun `ellipsize is a noop when short enough`() {
        assertEquals("/Omni/格式转换", ConvertPaths.ellipsizeMiddle("/Omni/格式转换", 40))
        assertEquals("/Omni/格式转换", ConvertPaths.ellipsizeMiddle("/Omni/格式转换", 0))
    }

    @Test
    fun `display path truncates custom uri when max length given`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AOmni%2F%E6%A0%BC%E5%BC%8F%E8%BD%AC%E6%8D%A2"
        // 展示路径已去掉前导 `/`，所以 `Omni/格式转换` 只有 9 个字符，
        // 用更小的 maxLength 才能触发截断
        val out = ConvertPaths.displayPath(uri, maxLength = 6)
        assertEquals(6, out.length)
        assertTrue("应含省略号", out.contains("…"))
    }
}
