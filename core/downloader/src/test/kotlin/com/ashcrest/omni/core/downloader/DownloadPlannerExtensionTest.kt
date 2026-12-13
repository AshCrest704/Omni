package com.ashcrest.omni.core.downloader

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.TrackVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 下载文件名扩展名推导测试。
 *
 * ## 守护的 bug
 *
 * 用户下载下来的文件全是 `.bin`。根因不在某个下载引擎的实现，
 * 而在 `MediaNames.extensionFor` 的兜底写死成 `"bin"`：
 * 抖音/快手 CDN 的直链是无扩展名哈希（`.../video/tos/cn/xxx?a=6383`），
 * `extensionFromUrl` 返回 null，`extensionFor(null)` 又返回 `"bin"`，
 * 于是自建引擎和系统下载器都落成 `.bin`。
 *
 * 这些用例锁定「按媒体类型兜底」的行为，任何一处退回 `bin` 都会失败。
 */
class DownloadPlannerExtensionTest {

    private fun media(
        url: String? = null,
        variants: List<TrackVariant> = emptyList(),
        images: List<String> = emptyList(),
        liveVideos: List<String> = emptyList(),
        musicUrl: String = "",
        extras: List<Pair<String, String>> = emptyList(),
    ) = MediaInfo(
        platform = Platform.DOUYIN,
        type = MediaType.VIDEO,
        workId = "7400000000000000000",
        title = "测试作品",
        author = "作者",
        url = url,
        images = images,
        liveVideos = liveVideos,
        musicUrl = musicUrl,
        variants = variants,
        extras = extras,
    )

    private val videoOnly = DownloadPlanner.Contents(
        video = true, image = false, live = false, audio = false,
    )

    private val allContents = DownloadPlanner.Contents(
        video = true, image = true, live = true, audio = true,
    )

    // ------------------------------------------------------------ 触发条件

    /** 抖音 CDN 的典型无扩展名路径：这是 .bin 的触发条件本身 */
    private val douyinCdn = "https://v26-luna.douyinvod.com/abc123/video/tos/cn/tos-cn-ve-15/xyz/?a=6383&br=1000"

    @Test
    fun `video job without url extension and null mime becomes mp4`() {
        val jobs = DownloadPlanner.plan(
            media = media(variants = listOf(TrackVariant(id = "v", label = "1080P", detail = "", url = douyinCdn))),
            contents = videoOnly,
        )
        assertEquals(1, jobs.size)
        assertEquals("测试作品.mp4", jobs.single().fileName)
    }

    @Test
    fun `video job with octet-stream mime becomes mp4`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                variants = listOf(
                    TrackVariant(
                        id = "v", label = "1080P", detail = "",
                        url = douyinCdn, mimeType = "application/octet-stream",
                    ),
                ),
            ),
            contents = videoOnly,
        )
        assertEquals("测试作品.mp4", jobs.single().fileName)
    }

    @Test
    fun `image job without extension becomes jpg`() {
        val jobs = DownloadPlanner.plan(
            media = media(images = listOf("https://p3-sign.douyinpic.com/tos-cn-i/hash123")),
            contents = allContents,
        )
        val image = jobs.single { it.mediaType == MediaType.IMAGE }
        assertTrue("图片应兜底 jpg，实际 ${image.fileName}", image.fileName.endsWith(".jpg"))
    }

    @Test
    fun `live video job without extension becomes mp4`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                images = listOf("https://p3-sign.douyinpic.com/tos-cn-i/hash123"),
                liveVideos = listOf("https://v26-luna.douyinvod.com/abc/live/hash456"),
            ),
            contents = allContents,
        )
        val live = jobs.single { it.mediaType == MediaType.LIVE }
        assertTrue("实况视频应兜底 mp4，实际 ${live.fileName}", live.fileName.endsWith(".mp4"))
    }

    @Test
    fun `dash audio track becomes m4a`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                variants = listOf(TrackVariant(id = "v", label = "1080P", detail = "", url = douyinCdn)),
                // B 站 DASH 音频轨：URL 里常是 .m4s 分片后缀，但产物是 m4a
                extras = listOf(
                    DownloadPlanner.AUDIO_TRACK_KEY to
                        "https://upos-sz-mirrorhw.bilivideo.com/audio/xxx.m4s?deadline=1",
                ),
            ),
            contents = allContents,
        )
        val audio = jobs.single { it.mediaType == MediaType.AUDIO }
        assertEquals("测试作品-音频.m4a", audio.fileName)
    }

    @Test
    fun `music url becomes mp3`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                variants = listOf(TrackVariant(id = "v", label = "1080P", detail = "", url = douyinCdn)),
                musicUrl = "https://sf3-cdn-tos.douyinstatic.com/obj/ies-music/hash789",
            ),
            contents = allContents,
        )
        val audio = jobs.single { it.mediaType == MediaType.AUDIO }
        assertEquals("测试作品-音频.mp3", audio.fileName)
    }

    @Test
    fun `no job ever ends with bin`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                variants = listOf(TrackVariant(id = "v", label = "1080P", detail = "", url = douyinCdn)),
                images = listOf("https://p3-sign.douyinpic.com/tos-cn-i/hash123"),
                liveVideos = listOf("https://v26-luna.douyinvod.com/abc/live/hash456"),
                musicUrl = "https://sf3-cdn-tos.douyinstatic.com/obj/ies-music/hash789",
            ),
            contents = allContents,
        )
        assertTrue(jobs.isNotEmpty())
        jobs.forEach { job ->
            assertFalse("任务 ${job.jobKey} 落成了 .bin：${job.fileName}", job.fileName.endsWith(".bin"))
        }
    }

    // ------------------------------------------------------------ 不破坏既有行为

    @Test
    fun `url extension is respected`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                variants = listOf(
                    TrackVariant(id = "v", label = "1080P", detail = "", url = "https://a.com/v.webm?x=1"),
                ),
            ),
            contents = videoOnly,
        )
        assertEquals("测试作品.webm", jobs.single().fileName)
    }

    @Test
    fun `explicit mime is respected`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                variants = listOf(
                    TrackVariant(
                        id = "v", label = "1080P", detail = "",
                        url = douyinCdn, mimeType = "video/webm",
                    ),
                ),
            ),
            contents = videoOnly,
        )
        assertEquals("测试作品.webm", jobs.single().fileName)
    }

    @Test
    fun `hls playlist is not treated as product`() {
        val jobs = DownloadPlanner.plan(
            media = media(
                variants = listOf(
                    TrackVariant(
                        id = "v", label = "1080P", detail = "",
                        url = "https://a.com/master.m3u8?token=1",
                    ),
                ),
            ),
            contents = videoOnly,
        )
        // 播放列表不是产物：扩展名走媒体类型兜底，而不是存成 .m3u8
        assertEquals("测试作品.mp4", jobs.single().fileName)
    }
}
