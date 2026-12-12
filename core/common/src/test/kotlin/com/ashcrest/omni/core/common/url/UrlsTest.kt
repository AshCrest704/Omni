package com.ashcrest.omni.core.common.url

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * URL 工具测试。
 *
 * 重点覆盖**域名标签比较**：`evil-douyin.com` 绝不能被判为 `douyin.com` 的子域。
 */
class UrlsTest {

    @Test
    fun `hostMatches accepts exact domain`() {
        assertTrue(Urls.hostMatches("douyin.com", "douyin.com"))
    }

    @Test
    fun `hostMatches accepts subdomain`() {
        assertTrue(Urls.hostMatches("v.douyin.com", "douyin.com"))
        assertTrue(Urls.hostMatches("www.douyin.com", "douyin.com"))
    }

    @Test
    fun `hostMatches rejects lookalike domain`() {
        // 这是安全边界：注册 evil-douyin.com 不能冒充 douyin.com
        assertFalse(Urls.hostMatches("evil-douyin.com", "douyin.com"))
        assertFalse(Urls.hostMatches("notdouyin.com", "douyin.com"))
        assertFalse(Urls.hostMatches("douyin.com.evil.net", "douyin.com"))
    }

    @Test
    fun `hostMatches rejects null and empty`() {
        assertFalse(Urls.hostMatches(null, "douyin.com"))
        assertFalse(Urls.hostMatches("", "douyin.com"))
    }

    @Test
    fun `hostMatchesAny works across list`() {
        val domains = listOf("bilibili.com", "b23.tv")
        assertTrue(Urls.hostMatchesAny("www.bilibili.com", domains))
        assertTrue(Urls.hostMatchesAny("b23.tv", domains))
        assertFalse(Urls.hostMatchesAny("bilibili.com.evil.net", domains))
    }

    @Test
    fun `extractFirst pulls url out of share text`() {
        val share = "7.43 复制打开抖音，看看【某某的作品】 https://v.douyin.com/iAbCdEf/ 复制此链接"
        assertEquals("https://v.douyin.com/iAbCdEf/", Urls.extractFirst(share))
    }

    @Test
    fun `extractFirst trims trailing punctuation`() {
        val text = "看这个 https://b23.tv/abc123，很有意思"
        val extracted = Urls.extractFirst(text)
        assertTrue(extracted!!.startsWith("https://b23.tv/abc123"))
        assertFalse(extracted.endsWith("，"))
    }

    @Test
    fun `extractFirst returns null for plain text`() {
        assertNull(Urls.extractFirst("这段文字里没有链接"))
        assertNull(Urls.extractFirst(""))
    }

    @Test
    fun `extractFirst handles bare domain`() {
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD", Urls.extractFirst("www.bilibili.com/video/BV1xx411c7mD"))
    }

    @Test
    fun `withScheme adds https to protocol relative`() {
        assertEquals(
            "https://f.video.weibocdn.com/abc.mp4",
            Urls.withScheme("//f.video.weibocdn.com/abc.mp4"),
        )
    }

    @Test
    fun `withScheme preserves existing scheme`() {
        assertEquals("https://a.com/x", Urls.withScheme("https://a.com/x"))
        assertEquals("http://a.com/x", Urls.withScheme("http://a.com/x"))
    }

    @Test
    fun `normalize adds scheme`() {
        assertEquals("https://a.com/x", Urls.normalize("a.com/x"))
        assertEquals("https://a.com/x", Urls.normalize("//a.com/x"))
    }

    @Test
    fun `stripQuery removes query and fragment`() {
        assertEquals(
            "https://a.com/video/123",
            Urls.stripQuery("https://a.com/video/123?x=1&y=2#t=5"),
        )
    }

    @Test
    fun `path extracts path without query`() {
        assertEquals("/video/BV1xx", Urls.path("https://www.bilibili.com/video/BV1xx?p=1"))
    }
}
