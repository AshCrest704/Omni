package com.ashcrest.omni.core.common.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件名处理测试。
 *
 * 平台文案几乎必然含路径分隔符、非法字符、超长文本，
 * 不处理会直接导致落盘失败或文件被截断。
 */
class MediaNamesTest {

    @Test
    fun `replaces path separators`() {
        val name = MediaNames.baseName("视频/第1集\\下")
        assertFalse(name.contains('/'))
        assertFalse(name.contains('\\'))
    }

    @Test
    fun `replaces windows illegal chars`() {
        val name = MediaNames.baseName("a:b*c?d\"e<f>g|h")
        listOf(':', '*', '?', '"', '<', '>', '|').forEach { ch ->
            assertFalse("不应包含 $ch", name.contains(ch))
        }
    }

    @Test
    fun `removes control characters`() {
        val name = MediaNames.baseName("标题\n带换行\r和制表\t符")
        assertFalse(name.contains('\n'))
        assertFalse(name.contains('\r'))
        assertFalse(name.contains('\t'))
    }

    @Test
    fun `removes zero width characters`() {
        val name = MediaNames.baseName("标题\u200B带\uFEFF零宽")
        assertFalse(name.contains('\u200B'))
        assertFalse(name.contains('\uFEFF'))
    }

    @Test
    fun `empty title falls back`() {
        assertEquals("Omni作品", MediaNames.baseName(""))
        assertEquals("Omni作品", MediaNames.baseName("   "))
        assertEquals("Omni作品", MediaNames.baseName("..."))
    }

    @Test
    fun `long title truncated by utf8 bytes`() {
        val long = "很长的标题".repeat(100)
        val name = MediaNames.baseName(long)
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 160)
    }

    @Test
    fun `truncation does not split surrogate pairs`() {
        // emoji 是代理对，直接 substring 会切出半个字符
        val emoji = "😀".repeat(100)
        val name = MediaNames.baseName(emoji)
        // 不应出现替换字符（U+FFFD）
        assertFalse(name.contains('\uFFFD'))
        // 长度应是 3 字节（每个 emoji 4 字节，160/4 = 40 个）
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 160)
    }

    @Test
    fun `truncation keeps file extension`() {
        // 回归测试：系统下载器下载的文件没有后缀。
        // 根因是截断时从前往后累加字节，长标题把末尾的 `.mp4` 一起截掉了。
        val long = "很长的标题".repeat(100) + ".mp4"
        val name = MediaNames.truncateByUtf8Bytes(long, 180)

        assertTrue("截断后必须保留扩展名，实际：$name", name.endsWith(".mp4"))
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 180)
    }

    @Test
    fun `truncation keeps short extension when title is huge`() {
        val long = "标题".repeat(500) + ".jpg"
        val name = MediaNames.truncateByUtf8Bytes(long, 60)

        assertTrue("实际：$name", name.endsWith(".jpg"))
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 60)
    }

    @Test
    fun `truncation treats non extension dot as part of title`() {
        // `标题.第2集` 里的 `.第2集` 不是扩展名（含非 ASCII 字母），
        // 不应该被当成后缀保留下来
        val text = "很长的标题".repeat(100) + ".第2集"
        val name = MediaNames.truncateByUtf8Bytes(text, 180)

        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 180)
        assertFalse("非 ASCII 后缀不应被当作扩展名", name.endsWith(".第2集"))
    }

    @Test
    fun `fileName combines role and index`() {
        assertEquals(
            "标题-原图-1.jpg",
            MediaNames.fileName(base = "标题", extension = "jpg", role = "原图", index = 1),
        )
        assertEquals(
            "标题.mp4",
            MediaNames.fileName(base = "标题", extension = "mp4"),
        )
        assertEquals(
            "标题-视频-2.mp4",
            MediaNames.fileName(base = "标题", extension = "mp4", role = "视频", index = 2),
        )
    }

    @Test
    fun `extensionFromUrl ignores query`() {
        assertEquals("mp4", MediaNames.extensionFromUrl("https://a.com/v.mp4?x=1"))
        // `.jpeg` 保留原扩展名，不做 jpg 归一化（归一化交给调用方）
        assertEquals("jpeg", MediaNames.extensionFromUrl("https://a.com/i.jpeg#frag"))
        assertEquals(null, MediaNames.extensionFromUrl("https://a.com/no-ext"))
    }

    /**
     * 抖音/快手 CDN 的典型形态：path 最后一段是无扩展名哈希。
     *
     * 这是 `.bin` 问题的触发条件 —— 只要这里返回 null，调用方就必须
     * 按媒体类型兜底，而不能落到 `bin`。
     */
    @Test
    fun `extensionFromUrl returns null for cdn hash path`() {
        assertEquals(
            null,
            MediaNames.extensionFromUrl("https://v26-luna.douyinvod.com/abc/video/tos/cn/"),
        )
        assertEquals(
            null,
            MediaNames.extensionFromUrl(
                "https://v26-luna.douyinvod.com/xxxx/video/tos/cn/abc123/?a=6383&br=1000",
            ),
        )
    }

    @Test
    fun `extensionFor maps mime types`() {
        assertEquals("mp4", MediaNames.extensionFor("video/mp4", fallback = "bin"))
        assertEquals("jpg", MediaNames.extensionFor("image/jpeg", fallback = "bin"))
        assertEquals("png", MediaNames.extensionFor("image/png", fallback = "bin"))
        assertEquals("mp3", MediaNames.extensionFor("audio/mpeg", fallback = "bin"))
        // Content-Type 可能带参数，必须能剥掉
        assertEquals("mp4", MediaNames.extensionFor("video/mp4; charset=utf-8", fallback = "bin"))
    }

    /**
     * 关键回归：`extensionFor(null)` 不再产出 `bin`。
     *
     * 旧签名把兜底写死为 "bin"，抖音/快手直链没有扩展名 + 无 MIME 时
     * 全部落成 .bin。现在兜底由调用方按媒体类型给出。
     */
    @Test
    fun `extensionFor never falls back to bin`() {
        assertEquals("mp4", MediaNames.extensionFor(null, fallback = "mp4"))
        assertEquals("jpg", MediaNames.extensionFor(null, fallback = "jpg"))
        assertEquals("m4a", MediaNames.extensionFor(null, fallback = "m4a"))
        // 未知 MIME（含通用二进制类型）同样走调用方兜底
        assertEquals("mp4", MediaNames.extensionFor("application/octet-stream", fallback = "mp4"))
        assertEquals("jpg", MediaNames.extensionFor("binary/octet-stream", fallback = "jpg"))
        assertEquals("mp4", MediaNames.extensionFor("", fallback = "mp4"))
        // 空 fallback 时表示「确实不知道」，返回空串而不是 bin
        assertEquals("", MediaNames.extensionFor("application/octet-stream", fallback = ""))
    }

    @Test
    fun `extensionOf reads extension`() {
        assertEquals("mp4", MediaNames.extensionOf("标题-视频-1.mp4"))
        assertEquals("jpg", MediaNames.extensionOf("标题.jpg"))
        assertEquals("", MediaNames.extensionOf("标题-无扩展名"))
        // 隐藏文件名（`.nomedia`）不算扩展名
        assertEquals("", MediaNames.extensionOf(".nomedia"))
    }

    /**
     * Content-Type 兜底：只有「扩展名是猜的」时才允许被响应头改写。
     */
    @Test
    fun `correctedFileName uses actual content type`() {
        // URL 无扩展名 → 入队时猜了 mp4，实际是 png → 纠正
        assertEquals(
            "标题-原图-1.png",
            MediaNames.correctedFileName(
                fileName = "标题-原图-1.mp4",
                actualMime = "image/png",
                allowCorrection = true,
            ),
        )
        // URL 自带扩展名 → 不允许改写（尊重平台给的明确信息）
        assertEquals(
            "标题.jpeg",
            MediaNames.correctedFileName(
                fileName = "标题.jpeg",
                actualMime = "image/jpeg",
                allowCorrection = false,
            ),
        )
        // 响应头是通用二进制 → 保持原样
        assertEquals(
            "标题.mp4",
            MediaNames.correctedFileName(
                fileName = "标题.mp4",
                actualMime = "application/octet-stream",
                allowCorrection = true,
            ),
        )
        // 没有扩展名且响应头不可用 → 原样
        assertEquals(
            "标题",
            MediaNames.correctedFileName("标题", null, allowCorrection = true),
        )
    }
}

/**
 * 格式化测试。
 */
class FormatsTest {

    @Test
    fun `bytes formatting`() {
        assertEquals("512 B", Formats.bytes(512))
        assertEquals("1 KB", Formats.bytes(1024))
        assertEquals("1.24 MB", Formats.bytes(1_300_000))
        assertEquals("未知", Formats.bytes(-1))
    }

    @Test
    fun `speed formatting`() {
        assertEquals("--", Formats.speed(0))
        assertTrue(Formats.speed(1024).endsWith("/s"))
    }

    @Test
    fun `duration formatting`() {
        assertEquals("03:21", Formats.duration(201_000))
        assertEquals("1:02:33", Formats.duration(3_753_000))
        assertEquals("--:--", Formats.duration(0))
    }

    @Test
    fun `percent formatting`() {
        assertEquals("0%", Formats.percent(0f))
        assertEquals("100%", Formats.percent(1f))
        assertEquals("42.5%", Formats.percent(0.425f))
        // 越界要夹紧，不能出现 120%
        assertEquals("100%", Formats.percent(1.2f))
        assertEquals("0%", Formats.percent(Float.NaN))
    }

    @Test
    fun `eta formatting`() {
        assertEquals("--", Formats.eta(0))
        assertEquals("45 秒", Formats.eta(45))
        assertEquals("1 分 20 秒", Formats.eta(80))
        assertEquals("1 时 0 分", Formats.eta(3600))
    }
}
