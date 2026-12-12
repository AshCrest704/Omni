package com.ashcrest.omni.parser.douyin

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebView 捕获链路的纯 JVM 测试。
 *
 * ## 为什么这些测试必须存在
 *
 * WebView 方案的全部判定逻辑（脚本产出什么、怎么判、怎么映射成 MediaInfo）
 * 都被刻意留在 parser 模块 —— 那里不依赖 Android framework。
 * 于是「验证码动画被当成作品」「别的作品的地址被拿来下载」这类**致命误判**
 * 可以在这里用真实数据形态锁死，不必每次上真机试。
 *
 * 真机仍需验证的部分：WebView 能否真正把页面跑起来、抖音当前页面结构
 * 是否还带这些字段。本文件只保证「一旦拿到这些数据，我们的判定是对的」。
 */
class DouyinWebCaptureTest {

    private val target = "7696865347672319930"

    // ------------------------------------------------------------------ 脚本生成

    @Test
    fun `probe 脚本拒绝非法作品 ID`() {
        // 脚本是拼进 JS 字符串的，非法 ID 可能造成注入 —— 必须直接抛错
        for (invalid in listOf("", "abc", "123", "0696865347672319930", "76968653476723199301234")) {
            val thrown = runCatching { DouyinWebCaptureScript.probe(invalid) }.isFailure
            assertTrue("应当拒绝非法 ID: $invalid", thrown)
        }
    }

    @Test
    fun `probe 脚本包含目标 ID 与关键防御逻辑`() {
        val script = DouyinWebCaptureScript.probe(target)

        assertTrue("必须把目标 ID 写进脚本", script.contains("'$target'"))
        // 验证码动画防御的三要素
        assertTrue("必须校验 __vid 绑定", script.contains("__vid"))
        assertTrue("必须校验页面路径", script.contains("location.pathname"))
        assertTrue("必须识别验证码", script.contains("CHALLENGE_REQUIRED"))
        assertTrue("必须识别登录墙", script.contains("AUTH_REQUIRED"))
        // 递归搜索的三重上限
        assertTrue("必须有深度上限", script.contains("maxDepth"))
        assertTrue("必须有访问预算", script.contains("left"))
        assertTrue("必须用 WeakSet 防环", script.contains("WeakSet"))
        // 必须只接受 http(s)、拒绝带凭据的 URL
        assertTrue("必须过滤协议与凭据", script.contains("protocol") && script.contains("username"))
    }

    // ------------------------------------------------------------------ 判定协议

    @Test
    fun `脚本返回 ok 且作品 ID 匹配时判定为成功`() {
        val payload = """
            {"ok":true,"item":{"aweme_id":"$target","desc":"作品",
             "video":{"play_addr":{"url_list":["https://v3-web.douyinvod.com/a.mp4"]}}}}
        """.trimIndent()

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = payload), target)

        assertTrue(outcome.isSuccess)
        assertEquals(target, outcome.item?.str("aweme_id"))
        assertNull(outcome.failure)
    }

    @Test
    fun `脚本返回的作品 ID 不匹配时必须拒绝`() {
        // 页面可能把推荐位/上一个视频塞进来，绝不能当目标作品下载
        val payload = """
            {"ok":true,"item":{"aweme_id":"1111111111111111",
             "video":{"play_addr":{"url_list":["https://v3-web.douyinvod.com/wrong.mp4"]}}}}
        """.trimIndent()

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = payload), target)

        assertNull("ID 不匹配必须丢弃", outcome.item)
        assertEquals(DouyinCaptureFailure.EMPTY, outcome.failure)
    }

    @Test
    fun `验证码页判定为 CHALLENGE_REQUIRED 而不是作品`() {
        // 关键回归：抖音的滑块验证页会用铺满屏幕的 <video> 播放验证动画。
        // 脚本必须靠 __vid 绑定校验把它挡掉，判定成「需要验证」。
        val payload = """{"ok":false,"reason":"CHALLENGE_REQUIRED","terminal":true}"""

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = payload), target)

        assertNull(outcome.item)
        assertEquals(DouyinCaptureFailure.CHALLENGE_REQUIRED, outcome.failure)
    }

    @Test
    fun `登录墙判定为 AUTH_REQUIRED`() {
        val payload = """{"ok":false,"reason":"AUTH_REQUIRED","terminal":true}"""

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = payload), target)

        assertEquals(DouyinCaptureFailure.AUTH_REQUIRED, outcome.failure)
    }

    @Test
    fun `空页面判定为 EMPTY`() {
        val payload = """{"ok":false,"reason":"EMPTY","terminal":false}"""

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = payload), target)

        assertEquals(DouyinCaptureFailure.EMPTY, outcome.failure)
    }

    @Test
    fun `超时前已看到验证码时优先报验证而不是超时`() {
        // 用户该看到的原因是「要验证」，不是「超时」——后者会让他去反复重试
        val payload = """{"ok":false,"reason":"CHALLENGE_REQUIRED","terminal":true}"""

        val outcome = interpretDouyinCapture(
            DouyinCaptureRaw(payload = payload, timedOut = true),
            target,
        )

        assertEquals(DouyinCaptureFailure.CHALLENGE_REQUIRED, outcome.failure)
    }

    @Test
    fun `纯粹超时判定为 TIMEOUT`() {
        val outcome = interpretDouyinCapture(
            DouyinCaptureRaw(payload = """{"ok":false,"reason":"EMPTY","terminal":false}""", timedOut = true),
            target,
        )

        assertEquals(DouyinCaptureFailure.TIMEOUT, outcome.failure)
    }

    @Test
    fun `没有脚本产出且超时时判定为 TIMEOUT`() {
        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = null, timedOut = true), target)

        assertEquals(DouyinCaptureFailure.TIMEOUT, outcome.failure)
    }

    @Test
    fun `WebView 不可用时判定为 UNAVAILABLE`() {
        val outcome = interpretDouyinCapture(
            DouyinCaptureRaw(unavailableReason = "无法创建 WebView"),
            target,
        )

        assertEquals(DouyinCaptureFailure.UNAVAILABLE, outcome.failure)
    }

    @Test
    fun `脚本文本被再包一层引号时也能解析`() {
        // evaluateJavascript 对字符串返回值会再 JSON 编码一次，必须兼容
        val inner = """{"ok":true,"item":{"aweme_id":"$target","video":{"play_addr":{"url_list":["https://x/a.mp4"]}}}}"""
        val wrapped = ParseSupport.lenientJson.encodeToString(
            kotlinx.serialization.json.JsonPrimitive.serializer(),
            kotlinx.serialization.json.JsonPrimitive(inner),
        )

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = wrapped), target)

        assertTrue("被引号包裹的 JSON 必须能解析", outcome.isSuccess)
    }

    // ------------------------------------------------------------------ 网络层截获

    @Test
    fun `截获的同源接口响应优先于脚本结论`() {
        // 站点自己签名的接口响应是最可信的一路数据
        val intercepted = """
            {"status_code":0,"aweme_detail":{"aweme_id":"$target","desc":"截获作品",
             "video":{"play_addr":{"url_list":["https://v3-web.douyinvod.com/intercepted.mp4"]}}}}
        """.trimIndent()

        val outcome = interpretDouyinCapture(
            DouyinCaptureRaw(
                payload = """{"ok":false,"reason":"EMPTY","terminal":false}""",
                intercepted = listOf(intercepted),
            ),
            target,
        )

        assertTrue(outcome.isSuccess)
        assertEquals(
            "https://v3-web.douyinvod.com/intercepted.mp4",
            outcome.item?.at("video")?.obj()?.at("play_addr")?.obj()?.at("url_list")
                ?.arr()?.firstOrNull()?.str(),
        )
    }

    @Test
    fun `截获响应里只有别的作品时不采纳`() {
        val intercepted = """{"item_list":[{"aweme_id":"1111111111111111","video":{"play_addr":{"url_list":["https://x/w.mp4"]}}}]}"""

        val outcome = interpretDouyinCapture(
            DouyinCaptureRaw(payload = null, intercepted = listOf(intercepted), timedOut = true),
            target,
        )

        assertNull(outcome.item)
        assertEquals(DouyinCaptureFailure.TIMEOUT, outcome.failure)
    }

    @Test
    fun `findAwemeItem 能从嵌套任意深的位置找到作品`() {
        val body = """
            {"a":{"b":{"c":[{"d":{"aweme_detail":{"aweme_id":"$target",
             "video":{"play_addr":{"url_list":["https://v3-web.douyinvod.com/nested.mp4"]}}}}}]}}}
        """.trimIndent()

        val item = findAwemeItem(body, target)

        assertNotNull(item)
        assertEquals(target, item?.str("aweme_id"))
    }

    @Test
    fun `findAwemeItem 拒绝无播放地址的空壳节点`() {
        // 只匹配 aweme_id、video 里没有任何可用 url 的节点不能算命中，
        // 否则会走到「已获取数据但没有可下载地址」这条误导性文案
        val body = """{"item_list":[{"aweme_id":"$target","desc":"空壳","video":{"play_addr":{}}}]}"""

        assertNull(findAwemeItem(body, target))
    }

    @Test
    fun `findAwemeItem 接受图集作品`() {
        val body = """
            {"item_list":[{"aweme_id":"$target","desc":"图文",
             "images":[{"url_list":["https://p3-sign.douyinpic.com/a.jpeg"]}]}]}
        """.trimIndent()

        assertNotNull(findAwemeItem(body, target))
    }

    @Test
    fun `findAwemeItem 对非 JSON 与超长正文安全返回 null`() {
        assertNull(findAwemeItem("not json at all", target))
        assertNull(findAwemeItem("", target))
        assertNull(findAwemeItem("x".repeat(3_000_000), target))
    }

    // ------------------------------------------------------------------ 端到端：脚本产出 → DouyinMapper

    /**
     * 这一段用**注入脚本的真实输出格式**（由 `DouyinWebCaptureScript` 生成的
     * JS 在 Node 里跑出来的结果，逐字段粘贴）验证「捕获 → 映射」全程：
     * 只要 [interpretDouyinCapture] 判定成功，[DouyinMapper] 必须能产出可下载的 [MediaInfo]。
     */
    @Test
    fun `脚本产出的视频作品能被 DouyinMapper 映射成可下载档位`() {
        val payload = """
            {"ok":true,"item":{
              "aweme_id":"$target",
              "desc":"目标作品",
              "author":{"nickname":"作者"},
              "create_time":1730000000,
              "video":{"duration":5500,"width":1080,"height":1920,
                "bit_rate":[
                  {"bit_rate":5000,"gear_name":"1080p","fps":30,"width":1080,"height":1920,
                   "codec_type":"","isH265":true,
                   "play_addr":{"url_list":["https://v26-web.douyinvod.com/hi.mp4"],"width":1080,"height":1920}},
                  {"bit_rate":2000,"gear_name":"720p","fps":0,"width":720,"height":1280,
                   "codec_type":"","isH265":false,
                   "play_addr":{"url_list":["https://v3-web.douyinvod.com/lo.mp4"],"width":720,"height":1280}}
                ],
                "play_addr":{"url_list":["https://v26-web.douyinvod.com/hi.mp4"],"width":1080,"height":1920},
                "cover":{"url_list":["https://p3-sign.douyinpic.com/cover.jpeg"],"width":0,"height":0}
              },
              "music":{"title":"背景音乐","play_url":{"url_list":["https://lf3.douyin.com/music.mp3"]}}
            }}
        """.trimIndent()

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = payload), target)
        val item = requireNotNull(outcome.item) { "应当判定为成功" }

        val media = requireNotNull(DouyinMapper.toMedia(item)) { "应当能映射出 MediaInfo" }

        assertEquals(MediaType.VIDEO, media.type)
        assertEquals(target, media.workId)
        assertEquals("目标作品", media.title)
        assertEquals("作者", media.author)
        assertEquals(5500L, media.durationMs)
        assertEquals("https://lf3.douyin.com/music.mp3", media.musicUrl)

        // 两档清晰度都要在，且按面积降序（1080P 在前）
        assertTrue("应当有至少 2 个档位，实际 ${media.variants.size}", media.variants.size >= 2)
        val first = media.variants.first()
        assertEquals(1080, first.width)
        assertEquals(1920, first.height)
        // v26-web 主机必须被改写成 v26-luna，否则拿不到可用画质
        assertTrue(
            "v26-web 必须改写为 v26-luna：${first.url}",
            first.url.contains("v26-luna.douyinvod.com"),
        )
        // 下载时必须带平台 UA 与 Referer
        assertEquals(DouyinConstants.REFERER, media.referer)
        assertEquals(DouyinConstants.UA_MOBILE_ANDROID, media.userAgent)
        // 封面不能是空
        assertEquals("https://p3-sign.douyinpic.com/cover.jpeg", media.cover)
    }

    @Test
    fun `脚本产出的图集作品能被 DouyinMapper 映射成图片与实况`() {
        val payload = """
            {"ok":true,"item":{
              "aweme_id":"$target","desc":"图文作品","author":{"nickname":"图文作者"},"create_time":0,
              "video":{"duration":0,"width":0,"height":0,"bit_rate":[]},
              "images":[
                {"url_list":["https://p3-sign.douyinpic.com/a.jpeg"],"clip_type":0},
                {"url_list":["https://p3-sign.douyinpic.com/b.jpeg","https://p9-sign.douyinpic.com/b.jpeg"],
                 "clip_type":5,
                 "video":{"play_addr":{"url_list":["https://v3-web.douyinvod.com/live.mp4"]}}}
              ]
            }}
        """.trimIndent()

        val outcome = interpretDouyinCapture(DouyinCaptureRaw(payload = payload), target)
        val media = requireNotNull(DouyinMapper.toMedia(requireNotNull(outcome.item)))

        assertEquals(MediaType.LIVE, media.type)
        assertEquals(2, media.images.size)
        // 实况视频必须与图片下标一一对应：第 0 张不是实况 → 空串占位
        assertEquals(2, media.liveVideos.size)
        assertEquals("", media.liveVideos[0])
        assertTrue("第 2 张应当是实况", media.liveVideos[1].contains("live.mp4"))
        assertEquals("实况图会同时保存图片与视频。", media.note.substringAfter("已包含背景音乐。").trim())
    }

    @Test
    fun `验证码动画地址不会进入映射链路`() {
        // 完整回归：页面是验证码页 + 全屏 video 动画 → 判定 CHALLENGE_REQUIRED，
        // 因此根本不会产出 item，也就不会走到 DouyinMapper
        val outcome = interpretDouyinCapture(
            DouyinCaptureRaw(
                payload = """{"ok":false,"reason":"CHALLENGE_REQUIRED","terminal":true}""",
                intercepted = emptyList(),
            ),
            target,
        )

        assertNull("验证码页绝不能产出作品节点", outcome.item)
        assertEquals(DouyinCaptureFailure.CHALLENGE_REQUIRED, outcome.failure)
        assertFalse(outcome.isSuccess)
    }
}
