package com.ashcrest.omni.core.downloader.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 捕获流程里纯判定逻辑的测试。
 *
 * 这三块（导航白名单、探测协议、旁听筛选）都是**最容易写错且真机上最难复现**的：
 * 导航白名单写松了，页面跳去 App 深链，用户只看到「超时」；
 * 探测协议写松了，页面还在加载就被判成「无数据」；
 * 旁听筛选写松了，会把播放器的分片请求也当接口响应重放一遍。
 * 所以在纯 JVM 里逐条锁死，真机只用来验证「抖音当前页面结构」。
 */
class WebCapturePolicyTest {

    // ------------------------------------------------------------------ 导航白名单

    @Test
    fun `只允许 http 与 https 导航`() {
        val hosts = setOf("douyin.com")
        assertTrue(WebCapturePolicy.isAllowedNavigation("https://www.douyin.com/video/1", "www.douyin.com", hosts))
        assertTrue(WebCapturePolicy.isAllowedNavigation("http://www.douyin.com/video/1", "www.douyin.com", hosts))

        // 抖音的 App 深链与各种 intent 一律拦下：跳走就再也拿不到数据
        val blocked = listOf(
            "snssdk1128://aweme/detail/7696865347672319930",
            "intent://scan/#Intent;scheme=zxing;end",
            "market://details?id=com.ss.android.ugc.aweme",
            "javascript:void(0)",
            "file:///sdcard/evil.html",
            "about:blank",
        )
        for (url in blocked) {
            assertFalse("应当拦下：$url", WebCapturePolicy.isAllowedNavigation(url, "", hosts))
        }
    }

    @Test
    fun `允许根域及其子域`() {
        val hosts = setOf("douyin.com", "iesdouyin.com")
        assertTrue(WebCapturePolicy.isAllowedNavigation("https://douyin.com/x", "douyin.com", hosts))
        assertTrue(WebCapturePolicy.isAllowedNavigation("https://www.douyin.com/x", "www.douyin.com", hosts))
        assertTrue(WebCapturePolicy.isAllowedNavigation("https://v.douyin.com/abc", "v.douyin.com", hosts))
        assertTrue(WebCapturePolicy.isAllowedNavigation("https://www.iesdouyin.com/x", "www.iesdouyin.com", hosts))
    }

    @Test
    fun `不允许多拼一个标签的仿冒域名`() {
        // 按标签比较，不能按字符串后缀 —— `evildouyin.com` 与 `douyin.com.evil.net` 都必须拦
        val hosts = setOf("douyin.com")
        assertFalse(WebCapturePolicy.isAllowedNavigation("https://evildouyin.com/x", "evildouyin.com", hosts))
        assertFalse(WebCapturePolicy.isAllowedNavigation("https://douyin.com.evil.net/x", "douyin.com.evil.net", hosts))
        assertFalse(WebCapturePolicy.isAllowedNavigation("https://notdouyin.com/x", "notdouyin.com", hosts))
    }

    @Test
    fun `host 为空时拒绝而不是放行`() {
        val hosts = setOf("douyin.com")
        assertFalse(WebCapturePolicy.isAllowedNavigation("https:///path", "", hosts))
        assertFalse(WebCapturePolicy.isAllowedNavigation("https://www.douyin.com/x", "", hosts))
    }

    @Test
    fun `白名单为空时只校验协议`() {
        assertTrue(WebCapturePolicy.isAllowedNavigation("https://any.example/x", "any.example", emptySet()))
        assertFalse(WebCapturePolicy.isAllowedNavigation("ftp://any.example/x", "any.example", emptySet()))
    }

    // ------------------------------------------------------------------ 探测协议

    @Test
    fun `ok 为 true 时立刻结束捕获`() {
        val verdict = WebCapturePolicy.verdictOf("""{"ok":true,"item":{"aweme_id":"1"}}""")

        assertNotNull(verdict)
        assertTrue(verdict!!.ok)
        assertTrue(verdict.isConclusive)
    }

    @Test
    fun `terminal 为 true 时也立刻结束捕获`() {
        for (reason in listOf("CHALLENGE_REQUIRED", "AUTH_REQUIRED", "UNAVAILABLE")) {
            val verdict = WebCapturePolicy.verdictOf("""{"ok":false,"reason":"$reason","terminal":true}""")
            assertNotNull(verdict)
            assertTrue("$reason 应当立即结束", verdict!!.isConclusive)
            assertFalse(verdict.ok)
        }
    }

    @Test
    fun `terminal 为 false 时继续轮询`() {
        val verdict = WebCapturePolicy.verdictOf("""{"ok":false,"reason":"EMPTY","terminal":false}""")

        assertNotNull(verdict)
        assertFalse("还没数据就继续等", verdict!!.isConclusive)
    }

    @Test
    fun `脚本没有产出时继续轮询而不是放弃`() {
        // 页面脚本报错、返回 undefined 都是常态，不能因此提前判失败
        assertNull(WebCapturePolicy.verdictOf(null))
        assertNull(WebCapturePolicy.verdictOf(""))
        assertNull(WebCapturePolicy.verdictOf("   "))
        assertNull(WebCapturePolicy.verdictOf("null"))
        assertNull(WebCapturePolicy.verdictOf("undefined"))
        assertNull(WebCapturePolicy.verdictOf("not json"))
        assertNull(WebCapturePolicy.verdictOf("[1,2,3]"))
    }

    @Test
    fun `字符串形式的 true 不算结论`() {
        // 只认 JSON 布尔字面量：`"true"` 是字符串，说明脚本写错了字段类型
        val verdict = WebCapturePolicy.verdictOf("""{"ok":"true","terminal":"true"}""")
        assertNotNull(verdict)
        assertFalse(verdict!!.isConclusive)
    }

    // ------------------------------------------------------------------ evaluateJavascript 返回值

    @Test
    fun `evaluateJavascript 的 null 与空值都归一化为 null`() {
        assertNull(WebCapturePolicy.normalizeProbeValue(null, 100))
        assertNull(WebCapturePolicy.normalizeProbeValue("", 100))
        assertNull(WebCapturePolicy.normalizeProbeValue("  ", 100))
        // JS 的 null / undefined 都被序列化成字符串 "null"
        assertNull(WebCapturePolicy.normalizeProbeValue("null", 100))
    }

    @Test
    fun `正常的 JSON 原文原样保留`() {
        val payload = """{"ok":true,"item":{"aweme_id":"1"}}"""
        assertEquals(payload, WebCapturePolicy.normalizeProbeValue(payload, 1000))
        // 两端空白要去掉（回调值有时带换行）
        assertEquals(payload, WebCapturePolicy.normalizeProbeValue("  $payload\n", 1000))
    }

    @Test
    fun `超大的返回值丢弃`() {
        // 8MB 以上的「结果」不可能是我们要的 JSON，读回来只会卡主线程
        val huge = "x".repeat(101)
        assertNull(WebCapturePolicy.normalizeProbeValue(huge, 100))
        assertEquals(huge, WebCapturePolicy.normalizeProbeValue(huge, 101))
    }

    // ------------------------------------------------------------------ 旁听筛选

    @Test
    fun `只旁听命中前缀的接口`() {
        val prefixes = listOf("/aweme/v1/")

        assertTrue(WebCapturePolicy.shouldIntercept("https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=1", prefixes))
        assertTrue(WebCapturePolicy.shouldIntercept("https://www.douyin.com/aweme/v1/web/aweme/post/", prefixes))

        // 播放器分片、图片、静态资源都不该重放
        assertFalse(WebCapturePolicy.shouldIntercept("https://v3-web.douyinvod.com/aaa/video/tos/cn/1", prefixes))
        assertFalse(WebCapturePolicy.shouldIntercept("https://p3-sign.douyinpic.com/cover.jpeg", prefixes))
        assertFalse(WebCapturePolicy.shouldIntercept("https://www.douyin.com/favicon.ico", prefixes))
        assertFalse(WebCapturePolicy.shouldIntercept("", prefixes))
    }

    @Test
    fun `前缀为空时不旁听任何请求`() {
        assertFalse(WebCapturePolicy.shouldIntercept("https://www.douyin.com/aweme/v1/x", emptyList()))
        // 空前缀绝不能匹配一切
        assertFalse(WebCapturePolicy.shouldIntercept("https://www.douyin.com/aweme/v1/x", listOf("", " ")))
    }
}
