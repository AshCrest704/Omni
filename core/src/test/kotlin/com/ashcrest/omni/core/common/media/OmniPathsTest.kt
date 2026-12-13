package com.ashcrest.omni.core.common.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 产物路径约定测试。
 *
 * 守护的核心是两条：
 * 1. `RELATIVE_PATH` 必须相对存储卷根（不是相对集合默认目录）
 * 2. 展示路径必须省略 `/storage/emulated/0/` 前缀
 */
class OmniPathsTest {

    @Test
    fun `download relative dir is Omni Download`() {
        assertEquals("Omni/OmniDownload", OmniPaths.DOWNLOAD_RELATIVE_DIR)
    }

    @Test
    fun `convert relative dir is Omni 格式转换`() {
        assertEquals("Omni/格式转换", OmniPaths.CONVERT_RELATIVE_DIR)
    }

    @Test
    fun `relative dirs do not start with Download prefix`() {
        // 若以 Download/ 开头，会落到 /storage/emulated/0/Download/Omni/... 而不是 /Omni/...
        assertFalse(OmniPaths.DOWNLOAD_RELATIVE_DIR.startsWith("Download/"))
        assertFalse(OmniPaths.CONVERT_RELATIVE_DIR.startsWith("Download/"))
    }

    @Test
    fun `display paths omit storage root`() {
        assertEquals("Download/Omni/OmniDownload", OmniPaths.DOWNLOAD_DISPLAY_PATH)
        assertEquals("Download/Omni/格式转换", OmniPaths.CONVERT_DISPLAY_PATH)
        assertFalse(OmniPaths.DOWNLOAD_DISPLAY_PATH.contains("/storage/emulated/0"))
        assertFalse(OmniPaths.CONVERT_DISPLAY_PATH.contains("/storage/emulated/0"))
    }

    @Test
    fun `fallback prepends Download`() {
        assertEquals(
            "Download/Omni/OmniDownload",
            OmniPaths.fallbackOf("Omni/OmniDownload"),
        )
        assertEquals(
            "Download/Omni/格式转换",
            OmniPaths.fallbackOf("Omni/格式转换"),
        )
    }

    @Test
    fun `fallback of already Download prefixed is unchanged`() {
        // 幂等：已经是回退路径时不能变成 Download/Download/...
        assertEquals(
            "Download/Omni/OmniDownload",
            OmniPaths.fallbackOf("Download/Omni/OmniDownload"),
        )
        assertEquals("Download", OmniPaths.fallbackOf("Download"))
    }

    @Test
    fun `displayPath returns default when tree uri blank`() {
        assertEquals(
            "Download/Omni/OmniDownload",
            OmniPaths.displayPath("", OmniPaths.DOWNLOAD_DISPLAY_PATH),
        )
        assertEquals(
            "Download/Omni/OmniDownload",
            OmniPaths.displayPath("   ", OmniPaths.DOWNLOAD_DISPLAY_PATH),
        )
    }

    @Test
    fun `displayPath parses saf tree uri`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AOmni%2FOmniDownload"
        assertEquals(
            "Omni/OmniDownload",
            OmniPaths.displayPath(uri, OmniPaths.DOWNLOAD_DISPLAY_PATH),
        )
    }

    @Test
    fun `displayPath parses sd card volume`() {
        // 可移动存储的卷 id 是 UUID，没有可读挂载名，保留卷 id
        val uri = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMovies%2F已转换"
        assertEquals(
            "/1A2B-3C4D/Movies/已转换",
            OmniPaths.treeUriToDisplayPath(uri),
        )
    }

    @Test
    fun `displayPath handles document suffix`() {
        // DownloadsProvider 的 tree uri 会带 /document/... 尾巴
        val uri = "content://com.android.providers.downloads.documents/tree/downloads/document/downloads%2Fid%2F1"
        val result = OmniPaths.treeUriToDisplayPath(uri)
        assertTrue("不应崩溃且有内容：$result", result.isNotEmpty())
    }

    @Test
    fun `displayPath with unknown uri falls back gracefully`() {
        // 第三方 provider 的奇怪 uri 不能抛异常
        val result = OmniPaths.treeUriToDisplayPath("content://weird.provider/whatever")
        assertTrue(result.isNotEmpty())
    }

    @Test
    fun `stripStorageRoot removes prefix`() {
        assertEquals(
            "/Omni/OmniDownload",
            OmniPaths.stripStorageRoot("/storage/emulated/0/Omni/OmniDownload"),
        )
        assertEquals("/Omni", OmniPaths.stripStorageRoot("/Omni"))
        assertEquals("/", OmniPaths.stripStorageRoot("/storage/emulated/0"))
    }

    @Test
    fun `ellipsizeMiddle keeps head and tail`() {
        val text = "/Omni/格式转换/很长的子目录名"
        val out = OmniPaths.ellipsizeMiddle(text, 12)
        assertEquals(12, out.length)
        assertTrue("应保留开头", out.startsWith("/O"))
        assertTrue("应保留结尾", out.endsWith("名"))
        assertTrue("应含省略号", out.contains("…"))
    }

    @Test
    fun `ellipsizeMiddle no-op when short enough`() {
        assertEquals("/Omni/OmniDownload", OmniPaths.ellipsizeMiddle("/Omni/OmniDownload", 40))
        assertEquals("/Omni/OmniDownload", OmniPaths.ellipsizeMiddle("/Omni/OmniDownload", 0))
    }

    @Test
    fun `percentDecode handles chinese`() {
        // %E6%A0%BC%E5%BC%8F%E8%BD%AC%E6%8D%A2 = 格式转换
        assertEquals(
            "格式转换",
            OmniPaths.percentDecode("%E6%A0%BC%E5%BC%8F%E8%BD%AC%E6%8D%A2"),
        )
    }

    @Test
    fun `percentDecode leaves invalid escapes`() {
        // 非法转义原样保留，不抛异常
        assertEquals("%ZZ", OmniPaths.percentDecode("%ZZ"))
    }

    @Test
    fun `convert paths delegate to OmniPaths`() {
        // 兼容层必须与主实现一致，否则会出现两套路径各自演化
        assertEquals(OmniPaths.CONVERT_RELATIVE_DIR, ConvertPaths.RELATIVE_DIR)
        assertEquals(OmniPaths.CONVERT_DISPLAY_PATH, ConvertPaths.DEFAULT_DISPLAY_PATH)
        assertEquals(
            OmniPaths.CONVERT_FALLBACK_RELATIVE_DIR,
            ConvertPaths.FALLBACK_RELATIVE_DIR,
        )
    }
}
