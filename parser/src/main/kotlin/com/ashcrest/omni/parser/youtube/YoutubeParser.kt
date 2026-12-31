package com.ashcrest.omni.parser.youtube

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.media.MediaExtras
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.BaseParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.int
import com.ashcrest.omni.parser.core.ParseSupport.long
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.TrackVariant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/**
 * YouTube 解析器。
 *
 * ## 路线
 *
 * 走 InnerTube（YouTube 官方的内部 API）：
 * `POST https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false`
 *
 * 多客户端探针：`VISIONOS` / `IOS` / `WEB`，任一成功即用。
 *
 * ## 明确不引入 NewPipeExtractor
 *
 * 它会把 `n` 参数解密所需的 Rhino（约 1.2 MB）连带进来。
 * 本项目不做音视频合并，只需要拿到可用直链；
 * 遇到需要 `n-sig` 的格式**直接跳过并标注**，而不是硬解。
 */
@Singleton
class YoutubeParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.YOUTUBE

    override val hosts: List<String> = listOf(
        "youtube.com",
        "youtu.be",
        "m.youtube.com",
        "music.youtube.com",
    )

    override val stopHosts: Set<String> = setOf(
        "www.youtube.com",
        "youtube.com",
        "m.youtube.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val videoId = extractVideoId(expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取视频 ID，请使用 YouTube 的分享链接",
            )

        val player = fetchPlayer(videoId)
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未能获取视频信息（可能需要登录、地区限制或视频已删除）",
            )

        // 状态检查：LOGIN_REQUIRED / AGE_VERIFICATION_REQUIRED 等
        val status = player.at("playabilityStatus").obj()?.str("status").orEmpty()
        if (status.isNotEmpty() && status != "OK") {
            val reason = player.at("playabilityStatus").obj()?.str("reason").orEmpty()
            val message = when (status) {
                "LOGIN_REQUIRED" -> "该视频需要登录 YouTube 才能观看"
                "AGE_VERIFICATION_REQUIRED" -> "该视频有年龄限制，无法解析"
                "UNPLAYABLE" -> "该视频当前不可播放（$reason）"
                "ERROR" -> "该视频不存在或已被删除"
                else -> "该视频无法解析（$status）"
            }
            return ParseResult.Failure(AppError.PARSE_NEED_LOGIN, message)
        }

        val media = runCatching { toMedia(player, videoId) }
            .onFailure { Timber.w(it, "YouTube 媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, ParseSupport.noMediaMessage("视频"))

        return ParseResult.Success(listOf(media))
    }

    /** 视频 ID：`watch?v=` / `youtu.be/` / `shorts/` / `embed/` */
    private fun extractVideoId(url: String): String? {
        for (pattern in ID_PATTERNS) {
            pattern.find(url)?.groupValues?.getOrNull(1)?.let { id ->
                if (id.length == 11) return id
            }
        }
        // 直接粘贴 11 位 ID
        val bare = url.trim()
        return bare.takeIf { BARE_ID.matches(it) }
    }

    /**
     * 多客户端探针。
     *
     * 不同客户端拿到的格式集合不同：`VISIONOS` / `IOS` 通常能拿到
     * 不需要 `n-sig` 解密的直链，`WEB` 作为兜底。
     */
    private suspend fun fetchPlayer(videoId: String): JsonObject? {
        for (client in CLIENTS) {
            val body = buildString {
                append("""{"videoId":"$videoId","""")
                append(""""context":{"client":{""")
                append(""""clientName":"${client.name}",""")
                append(""""clientVersion":"${client.version}",""")
                append(""""hl":"zh-CN","gl":"US"}}""")
                append("}")
            }

            val response = runCatching {
                fetcher.postJson(
                    url = INNERTUBE_API,
                    body = body,
                    userAgent = client.userAgent,
                    referer = "https://www.youtube.com/",
                    headers = mapOf("X-Youtube-Client-Name" to client.clientId),
                )
            }.getOrNull() ?: continue

            if (!response.isSuccessful) continue

            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
            }.getOrNull() ?: continue

            // streamingData 存在才算拿到可播放数据
            if (root.at("streamingData").obj() != null) {
                Timber.d("YouTube 客户端 %s 命中", client.name)
                return root
            }
        }
        return null
    }

    private fun toMedia(player: JsonObject, videoId: String): MediaInfo? {
        val details = player.at("videoDetails").obj()
        val title = details?.str("title").orEmpty()
        val author = details?.str("author").orEmpty()
        val durationMs = (details?.long("lengthSeconds") ?: 0L) * 1000
        val cover = details?.at("thumbnail").obj()
            ?.at("thumbnails").arr()
            .lastOrNull()?.obj()
            ?.str("url").orEmpty()

        val streaming = player.at("streamingData").obj() ?: return null

        // 合并格式（含音轨）
        val progressive = streaming.at("formats").arr()
            .mapNotNull { it.obj()?.let(::formatVariant) }
            .filter { it.hasAudio }

        // 自适应格式（音视频分离）
        val adaptive = streaming.at("adaptiveFormats").arr()
            .mapNotNull { it.obj()?.let(::formatVariant) }

        val adaptiveVideo = adaptive.filter { !it.hasAudio && it.mimeType?.startsWith("video/") == true }
        val adaptiveAudio = adaptive.filter { it.mimeType?.startsWith("audio/") == true }

        val variants = (sortVariants(progressive + adaptiveVideo))
        if (variants.isEmpty()) return null

        val primary = variants.first()
        val bestAudio = adaptiveAudio.maxByOrNull { it.bitrate }

        // 标注：分离的音视频需要分别保存
        val isSeparate = primary.hasAudio.not()
        val note = buildString {
            if (isSeparate) append("该格式为音视频分离，需分别保存视频轨与音频轨。")
            if (streaming.at("formats").arr().isEmpty() && progressive.isEmpty()) {
                append("该视频未提供合并格式。")
            }
        }.trim()

        return MediaInfo(
            platform = platform,
            type = MediaType.VIDEO,
            workId = videoId,
            title = title.ifBlank { "YouTube 视频 $videoId" },
            author = author,
            cover = cover,
            url = primary.url,
            durationMs = durationMs,
            quality = primary.label,
            variants = variants,
            referer = "https://www.youtube.com/",
            userAgent = com.ashcrest.omni.core.network.PlatformHeaders.DESKTOP_UA,
            extras = buildList {
                add("视频ID" to videoId)
                if (bestAudio != null) add(MediaExtras.AUDIO_TRACK_KEY to bestAudio.url)
            },
            note = note,
        )
    }

    /** 把一个 format 节点转成档位 */
    private fun formatVariant(node: JsonObject): TrackVariant? {
        val url = node.str("url")
        // 需要 signatureCipher 的格式直接跳过：无 Rhino 无法解密 n-sig
        if (url.isBlank()) return null

        val mime = node.str("mimeType")
        val width = node.int("width")
        val height = node.int("height")
        val bitrate = node.long("bitrate")
        val fps = node.int("fps")
        val hasAudio = mime.startsWith("audio/") || node.str("audioQuality").isNotBlank()

        val codec = when {
            mime.contains("av01") -> "AV1"
            mime.contains("vp9") || mime.contains("vp09") -> "VP9"
            mime.contains("avc") -> "AVC"
            mime.contains("mp4a") -> "AAC"
            mime.contains("opus") -> "Opus"
            else -> ""
        }

        return TrackVariant(
            id = "yt:${node.int("itag")}:$codec",
            label = if (width > 0 && height > 0) {
                QualityLabel(width, height, fps)
            } else {
                node.str("qualityLabel", "audioQuality").ifBlank { "音频" }
            },
            detail = buildString {
                if (codec.isNotBlank()) append(codec)
                if (bitrate > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${bitrate / 1000} kbps")
                }
            },
            url = url,
            hasAudio = hasAudio,
            width = width,
            height = height,
            bitrate = bitrate,
            mimeType = mime,
        )
    }

    private fun QualityLabel(width: Int, height: Int, fps: Int): String {
        val res = com.ashcrest.omni.core.common.media.QualityLabel.fromResolution(width, height)
        return if (fps > 0) "$res · $fps fps" else res
    }

    /** InnerTube 客户端配置 */
    private data class Client(
        val name: String,
        val version: String,
        val clientId: String,
        val userAgent: String,
    )

    private companion object {
        const val INNERTUBE_API =
            "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false"

        /**
         * 客户端探针顺序。
         *
         * `VISIONOS` 与 `IOS` 通常能拿到不需要 `n-sig` 的直链；
         * `WEB` 作为最后兜底。
         */
        val CLIENTS = listOf(
            Client(
                name = "VISIONOS",
                version = "1.02.10",
                clientId = "101",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
            ),
            Client(
                name = "IOS",
                version = "20.10.4",
                clientId = "5",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            ),
            Client(
                name = "WEB",
                version = "2.20250101.00.00",
                clientId = "1",
                userAgent = com.ashcrest.omni.core.network.PlatformHeaders.DESKTOP_UA,
            ),
        )

        val ID_PATTERNS = listOf(
            Regex("""[?&]v=([a-zA-Z0-9_-]{11})"""),
            Regex("""youtu\.be/([a-zA-Z0-9_-]{11})"""),
            Regex("""/(?:shorts|embed|live)/([a-zA-Z0-9_-]{11})"""),
        )

        val BARE_ID = Regex("""^[a-zA-Z0-9_-]{11}$""")
    }
}
