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

    @Test
    fun `extensionFor maps mime types`() {
        assertEquals("mp4", MediaNames.extensionFor("video/mp4"))
        assertEquals("jpg", MediaNames.extensionFor("image/jpeg"))
        assertEquals("png", MediaNames.extensionFor("image/png"))
        assertEquals("mp3", MediaNames.extensionFor("audio/mpeg"))
        assertEquals("bin", MediaNames.extensionFor(null))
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
