package com.ashcrest.omni.parser.netease

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.BaseParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.long
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.TrackVariant
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/**
 * 网易云音乐解析器。
 *
 * ## eapi 加密（这是本平台唯一的难点）
 *
 * - 算法：`AES/ECB/PKCS5Padding`
 * - **key = `e82ckenh8dichen8` 的 UTF-8 原始 16 字节，无 IV、无 KDF**
 * - 明文模板：
 *   `path + "-36cd479b6b5-" + payload + "-36cd479b6b5-" + md5("nobody" + path + "use" + payload + "md5forencrypt")`
 * - 输出**小写 hex** 作为 form 的 `params` 值
 *
 * ## 音质降级
 *
 * 未登录/非会员时 `lossless` 会返回空 url，必须继续降级到 `exhigh` / `standard`。
 * 硬取最高档会让整个解析失败。
 */
@Singleton
class NeteaseParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.NETEASE

    override val hosts: List<String> = listOf(
        "music.163.com",
        "163cn.tv",
        "y.music.163.com",
        "interface3.music.163.com",
    )

    override val stopHosts: Set<String> = setOf("music.163.com", "y.music.163.com")

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val songId = extractSongId(expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取歌曲 ID，请使用网易云音乐 App 的分享链接",
            )

        val detail = fetchDetail(songId)
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未能获取歌曲信息，可能是版权受限或需要登录",
            )

        val media = runCatching { toMedia(detail, songId) }
            .onFailure { Timber.w(it, "网易云媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, ParseSupport.noMediaMessage("歌曲"))

        return ParseResult.Success(listOf(media))
    }

    /** 歌曲 ID：query 里的 `id=`（含 hash 路由 `#/song?id=`） */
    private fun extractSongId(url: String): String? {
        Regex("""[?&#]id=(\d{5,15})""").find(url)?.groupValues?.getOrNull(1)?.let { return it }
        // 直接粘贴 ID
        val bare = url.trim()
        if (BARE_ID.matches(bare)) return bare
        // 路径里的 /song/{id}
        Regex("""/song/(\d{5,15})""").find(url)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    /**
     * 歌曲详情。
     *
     * `POST /api/v3/song/detail`，form 字段 `c=[{"id":<id>,"v":0}]`。
     */
    private suspend fun fetchDetail(songId: String): JsonObject? {
        val form = mapOf("c" to """[{"id":$songId,"v":0}]""")
        val response = safePostForm(DETAIL_API, form) ?: return null

        val root = runCatching {
            ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
        }.getOrNull() ?: return null

        if (root.long("code") != 200L) {
            Timber.w("网易云 detail code=%d", root.long("code"))
            return null
        }

        return root.at("songs").arr().firstOrNull()?.obj()
    }

    private suspend fun toMedia(song: JsonObject, songId: String): MediaInfo? {
        val name = song.str("name")
        val artists = song.at("ar", "artists").arr()
            .mapNotNull { it.obj()?.str("name")?.ifBlank { null } }
            .joinToString("/")
        val album = song.at("al", "album").obj()
        val albumName = album?.str("name").orEmpty()
        val cover = album?.str("picUrl").orEmpty()
        val durationMs = song.long("dt", "duration")

        // 逐档降级拿音源
        val variants = ArrayList<TrackVariant>(3)
        var qualityLabel = ""

        for (level in LEVELS) {
            val url = fetchPlayUrl(songId, level) ?: continue
            val label = QUALITY_LABELS[level] ?: level
            if (qualityLabel.isBlank()) qualityLabel = label
            variants += TrackVariant(
                id = "ne:$level",
                label = label,
                detail = level,
                url = url,
                hasAudio = true,
                mimeType = "audio/mpeg",
            )
        }

        if (variants.isEmpty()) return null

        val primary = variants.first()

        return MediaInfo(
            platform = platform,
            type = MediaType.AUDIO,
            workId = songId,
            title = name.ifBlank { "网易云歌曲 $songId" },
            author = artists,
            cover = cover,
            musicUrl = primary.url,
            musicTitle = name,
            durationMs = durationMs,
            quality = qualityLabel,
            variants = variants,
            referer = referer,
            userAgent = userAgent,
            extras = buildList {
                if (albumName.isNotBlank()) add("专辑" to albumName)
                add("音质档位" to variants.size.toString())
            },
        )
    }

    /**
     * 取某一档音源直链。
     *
     * eapi 加密后作为 form 的 `params` 提交。
     *
     * @return 该档不可用（未登录/无版权）时返回 null，调用方继续降级
     */
    private suspend fun fetchPlayUrl(songId: String, level: String): String? {
        val payload = """{"ids":"[$songId]","level":"$level","encodeType":"$ENCODE_TYPE","csrf_token":""}"""
        val params = try {
            eapiEncrypt(PLAY_EAAPI_PATH, payload)
        } catch (t: Throwable) {
            Timber.w(t, "网易云 eapi 加密失败")
            return null
        }

        val response = safePostForm(
            url = PLAY_API,
            form = mapOf("params" to params),
            headers = mapOf("Cookie" to COOKIE_PREFIX),
        ) ?: return null

        val root = runCatching {
            ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
        }.getOrNull() ?: return null

        val data = root.at("data").arr().firstOrNull()?.obj() ?: return null
        val url = data.str("url")
        // 空 url 表示该档不可用（未登录 / 无版权 / 非会员）
        if (url.isBlank()) return null
        return https(url)
    }

    /**
     * eapi 加密。
     *
     * 明文 = `path + "-36cd479b6b5-" + payload + "-36cd479b6b5-" + md5(digest)`
     * 其中 `digest = "nobody" + path + "use" + payload + "md5forencrypt"`
     *
     * @return 小写 hex 密文
     */
    private fun eapiEncrypt(path: String, payload: String): String {
        val digestInput = "nobody$path" + "use" + payload + "md5forencrypt"
        val digest = md5Hex(digestInput)
        val plain = "$path-36cd479b6b5-$payload-36cd479b6b5-$digest"

        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        val key = SecretKeySpec(EAPI_KEY.toByteArray(Charsets.UTF_8), "AES")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return encrypted.joinToString("") { "%02x".format(it) }
    }

    private fun md5Hex(input: String): String {
        val digest = java.security.MessageDigest.getInstance("MD5")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val DETAIL_API = "https://interface3.music.163.com/api/v3/song/detail"
        const val PLAY_API = "https://interface3.music.163.com/eapi/song/enhance/player/url/v1"

        /** eapi 明文里的接口路径 */
        const val PLAY_EAAPI_PATH = "/api/song/enhance/player/url/v1"

        /** eapi 密钥：16 字节原始 UTF-8，无 IV、无 KDF */
        const val EAPI_KEY = "e82ckenh8dichen8"

        /** 官方桌面客户端的固定 Cookie 前缀，必须带 */
        const val COOKIE_PREFIX = "os=pc; appver=8.9.75;"

        const val ENCODE_TYPE = "flac"

        /**
         * 音质档位尝试顺序：从高到低。
         *
         * `hires` 原本只出现在 [QUALITY_LABELS] 里、不在本列表内 ——
         * 也就是说那行标签永远取不到（死数据）。
         * 这里把它补进尝试顺序：账号无 Hires 权限时该档位会返回空 URL，
         * 循环自然跳到下一档，不会影响可用性。
         */
        val LEVELS = listOf("hires", "lossless", "exhigh", "standard")

        val QUALITY_LABELS = mapOf(
            "standard" to "标准音质",
            "exhigh" to "极高音质",
            "lossless" to "无损音质",
            "hires" to "Hires 音质",
        )

        val BARE_ID = Regex("""^\d{5,15}$""")
    }
}
