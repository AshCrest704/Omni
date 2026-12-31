package com.ashcrest.omni.parser.bilibili

import com.ashcrest.omni.core.common.media.QualityLabel
import com.ashcrest.omni.core.common.media.MediaExtras
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.common.url.Urls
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
 * 哔哩哔哩解析器。
 *
 * ## 接口链
 *
 * 1. `x/web-interface/view?bvid=` → 拿标题、分 P（每 P 的 `cid`）
 * 2. `x/player/playurl?bvid=&cid=&qn=127&fnval=4048&fourk=1` → 拿 DASH 流
 *
 * ## 关键：直链必须改写主机
 *
 * 实测 `upos-*` 系列原始域名在 App 外请求会被 403 或限速到几十 KB/s。
 * 改写为镜像域名后即可正常下载。**这一步不能省**，否则用户看到「下载失败」。
 *
 * ## 不做音视频合并
 *
 * DASH 是音视频分离的。本项目不打包 ffmpeg，因此提供「视频轨」与「音频轨」
 * 两个独立下载项，并在 UI 标注「需分别保存」。这是对「工业级」的诚实取舍。
 */
@Singleton
class BilibiliParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.BILIBILI

    override val hosts: List<String> = listOf("bilibili.com", "b23.tv", "bili2233.cn")

    override val stopHosts: Set<String> = setOf("bilibili.com", "www.bilibili.com", "m.bilibili.com")

    override val maxRedirects: Int = 6

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        // 直接粘贴 BV 号
        val bare = expanded.trim()
        val bvid = when {
            BARE_BV.matches(bare) -> bare
            else -> firstGroup(listOf(BV_IN_PATH), expanded)
                ?: BV_ANY.find(expanded)?.value
        } ?: return ParseResult.Failure(
            AppError.INVALID_INPUT,
            "无法从链接中提取 BV 号，请使用哔哩哔哩 App 的分享链接",
        )

        val view = fetchView(bvid) ?: return ParseResult.Failure(
            AppError.PARSE_NOT_FOUND,
            "未能获取视频信息，可能是稿件已删除或需要登录",
        )

        val title = view.str("title").ifBlank { "B站视频 $bvid" }
        val owner = view.at("owner").obj()
        val author = owner?.str("name").orEmpty()
        // 头像：原实现完全没取，UI 只能显示占位图
        val avatar = Urls.withScheme(owner?.str("face").orEmpty())
        // 封面：原实现只补了 `//` 开头的情况，**漏掉了 `http://`**。
        // 实测 view 接口的 pic 绝大多数是 http（BV1GJ411x7h7 → http://i1.hdslb.com/...），
        // 而 app 的 network_security_config 是 cleartextTrafficPermitted="false"，
        // http 图片一律被系统拦掉，表现就是「B站封面不显示」。
        // Urls.withScheme 只补协议头、不改写 http→https，所以这里再显式升一次 https。
        val cover = toHttps(Urls.withScheme(view.str("pic")))
        val durationMs = view.long("duration") * 1000

        // 分 P：每 P 有自己的 cid
        val pages = view.at("pages").arr()
        val items = ArrayList<MediaInfo>()

        if (pages.isEmpty()) {
            // 没有分 P 信息时用顶层 cid
            val cid = view.long("cid")
            if (cid > 0) {
                buildItem(bvid, cid, 1, title, author, avatar, cover, durationMs)?.let(items::add)
            }
        } else {
            pages.forEachIndexed { index, node ->
                val page = node.obj() ?: return@forEachIndexed
                val cid = page.long("cid")
                if (cid <= 0) return@forEachIndexed
                val pageTitle = page.str("part").ifBlank { title }
                // 分 P 的 duration 缺失时退回顶层总时长，避免显示 0
                val pageDuration = (page.long("duration") * 1000).takeIf { it > 0 } ?: durationMs
                // 单 P 视频不加后缀，多 P 才加「P1 标题」
                val displayTitle = if (pages.size == 1) title else "P${index + 1} $pageTitle"
                buildItem(
                    bvid = bvid,
                    cid = cid,
                    pageIndex = index + 1,
                    title = displayTitle,
                    author = author,
                    avatar = avatar,
                    cover = cover,
                    durationMs = pageDuration,
                )?.let(items::add)
            }
        }

        if (items.isEmpty()) {
            return ParseResult.Failure(
                AppError.PARSE_NO_MEDIA,
                "该视频没有可下载的流（可能是充电专属或地区限制）",
            )
        }

        return ParseResult.Success(items)
    }

    /** 拉取视频元信息 */
    private suspend fun fetchView(bvid: String): JsonObject? {
        val response = safeGet("$VIEW_API?bvid=$bvid") ?: return null
        val root = runCatching {
            ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
        }.getOrNull() ?: return null

        if (root.long("code") != 0L) {
            Timber.w("B站 view 接口 code=%d msg=%s", root.long("code"), root.str("message"))
            return null
        }
        return root.at("data").obj()
    }

    /**
     * 为单个分 P 构造可下载项。
     *
     * @return 拿不到流时返回 null
     */
    private suspend fun buildItem(
        bvid: String,
        cid: Long,
        pageIndex: Int,
        title: String,
        author: String,
        avatar: String,
        cover: String,
        durationMs: Long,
    ): MediaInfo? {
        val query = "bvid=$bvid&cid=$cid&qn=$QN&fnval=$FNVAL&fourk=$FOURK"
        val response = safeGet("$PLAYURL_API?$query") ?: return null
        val root = runCatching {
            ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
        }.getOrNull() ?: return null

        if (root.long("code") != 0L) {
            Timber.w("B站 playurl code=%d", root.long("code"))
            return null
        }

        val data = root.at("data").obj() ?: return null
        val dash = data.at("dash").obj()

        // ---- DASH 路线（音视频分离）----
        if (dash != null) {
            val videoVariants = dash.at("video").arr()
                .mapNotNull { node -> node.obj()?.let(::dashVideoVariant) }
            val audioVariants = buildList {
                addAll(
                    dash.at("audio").arr()
                        .mapNotNull { node -> node.obj()?.let(::dashAudioVariant) },
                )
                // 部分视频有杜比/无损音轨
                addAll(
                    dash.at("dolby").obj()?.at("audio").arr()
                        .mapNotNull { node -> node.obj()?.let(::dashAudioVariant) },
                )
            }

            val sortedVideo = sortVariants(videoVariants)
            if (sortedVideo.isEmpty()) return null

            val primary = sortedVideo.first()
            val bestAudio = audioVariants.maxByOrNull { it.bitrate }

            return MediaInfo(
                platform = platform,
                type = com.ashcrest.omni.core.common.media.MediaType.VIDEO,
                workId = "$bvid-$cid",
                title = title,
                author = author,
                avatar = avatar,
                cover = cover,
                url = primary.url,
                durationMs = durationMs,
                // DASH 轨的 width/height 是真实码流尺寸，按短边判定画质
                // （竖屏 1080×1920 必须显示 1080P，不能因为 height=1920 就标 2K）
                quality = QualityLabel.fromResolution(primary.width, primary.height),
                variants = sortedVideo,
                referer = referer,
                userAgent = userAgent,
                extras = buildList {
                    add("BV号" to bvid)
                    add("分P" to pageIndex.toString())
                    if (bestAudio != null) {
                        add(MediaExtras.AUDIO_TRACK_KEY to bestAudio.url)
                        add(AUDIO_QUALITY_KEY to bestAudio.label)
                    }
                },
                note = DASH_NOTE,
            )
        }

        // ---- 兜底：durl（整段 flv/mp4，含音轨）----
        val durl = data.at("durl").arr()
            .mapNotNull { node -> node.obj()?.str("url")?.ifBlank { null } }
            .map { rewriteCdn(it) }
        if (durl.isEmpty()) return null

        val variants = durl.mapIndexed { index, url ->
            TrackVariant(
                id = "$bvid-$cid-durl-$index",
                label = if (durl.size == 1) "默认画质" else "分段 ${index + 1}",
                detail = "含音轨",
                url = url,
                hasAudio = true,
            )
        }

        return MediaInfo(
            platform = platform,
            type = com.ashcrest.omni.core.common.media.MediaType.VIDEO,
            workId = "$bvid-$cid",
            title = title,
            author = author,
            avatar = avatar,
            cover = cover,
            url = variants.first().url,
            durationMs = durationMs,
            quality = variants.first().label,
            variants = variants,
            referer = referer,
            userAgent = userAgent,
            extras = listOf("BV号" to bvid, "分P" to pageIndex.toString()),
        )
    }

    /** DASH 视频轨 */
    private fun dashVideoVariant(node: JsonObject): TrackVariant? {
        val codecs = node.str("codecs").lowercase()
        // 只接受 avc / hevc：av01 / vp9 在多数安卓设备上无法硬解
        if (VIDEO_CODEC_PREFIXES.none { codecs.startsWith(it) }) return null

        // at("a","b") 是路径访问，取不到候选 key；baseUrl / base_url 必须分开试
        val url = node.str("baseUrl", "base_url").ifBlank {
            node.arrayFrom("backupUrl", "backup_url").firstOrNull()?.str().orEmpty()
        }
        if (url.isBlank()) return null

        val width = node.int("width")
        val height = node.int("height")
        val bitrate = node.long("bandwidth")
        // 实测 DASH 的 frameRate 是**字符串**（"25" / "30" / "60"），
        // 用 long("frameRate") 会恒得 0（jsonPrimitive.toLongOrNull 对字符串数字其实可以，
        // 但写成 str 显式转换能同时兼容 "25" 与 25.0 两种形态）
        val fps = node.str("frameRate", "frame_rate").toDoubleOrNull()?.toInt() ?: 0
        val codecLabel = when {
            codecs.startsWith("hev") || codecs.startsWith("hvc") -> "HEVC"
            else -> "AVC"
        }

        return TrackVariant(
            id = "bili:$width:$height:$bitrate:$codecLabel",
            // 标签带上尺寸与帧率，UI 的「清晰度」列表才有信息量
            label = labelOf(width, height, fps),
            detail = buildString {
                append(codecLabel)
                if (bitrate > 0) append(" · ${bitrate / 1000} kbps")
            },
            url = rewriteCdn(url),
            backups = node.arrayFrom("backupUrl", "backup_url")
                .mapNotNull { it.str()?.ifBlank { null } }
                .map { rewriteCdn(it) },
            // DASH 视频轨本身不含音轨
            hasAudio = false,
            width = width,
            height = height,
            bitrate = bitrate,
        )
    }

    /** DASH 音频轨 */
    private fun dashAudioVariant(node: JsonObject): TrackVariant? {
        val url = node.str("baseUrl", "base_url").ifBlank {
            node.arrayFrom("backupUrl", "backup_url").firstOrNull()?.str().orEmpty()
        }
        if (url.isBlank()) return null

        val bitrate = node.long("bandwidth")
        return TrackVariant(
            id = "bili-audio:$bitrate",
            label = if (bitrate > 0) "${bitrate / 1000} kbps" else "音频",
            detail = "音频轨",
            url = rewriteCdn(url),
            hasAudio = true,
            bitrate = bitrate,
            mimeType = "audio/mp4",
        )
    }

    /**
     * 直链主机改写。
     *
     * `upos-*` 系列原始域名在 App 外请求会被 403 或限速，
     * 必须改成镜像域名才能正常下载。这是 B 站解析最关键的一步。
     */
    private fun rewriteCdn(url: String): String {
        if (!url.contains("upos-")) return url
        return runCatching {
            val uri = java.net.URI(url)
            java.net.URI(
                uri.scheme ?: "https",
                uri.userInfo,
                CDN_HOST,
                uri.port,
                uri.path,
                uri.query,
                uri.fragment,
            ).toString()
        }.getOrDefault(url)
    }

    /**
     * 把 http 封面/头像升到 https。
     *
     * 必要性：app 的 network_security_config 是
     * `cleartextTrafficPermitted="false"`，明文 http 图片会被系统直接拒绝加载，
     * 而 B 站 view 接口的 `pic` 绝大多数就是 `http://i1.hdslb.com/...`。
     * 实测同一资源 https 可用（HEAD 200，image/jpeg），所以升级是安全的。
     */
    private fun toHttps(url: String): String = when {
        url.isBlank() -> url
        url.startsWith("http://", ignoreCase = true) ->
            "https://" + url.substringAfter("://")

        else -> url
    }

    private companion object {
        const val VIEW_API = "https://api.bilibili.com/x/web-interface/view"
        const val PLAYURL_API = "https://api.bilibili.com/x/player/playurl"

        /** 请求最高画质（127 = 8K） */
        const val QN = "127"

        /** DASH 能力位：音视频分离 + 高码率 */
        const val FNVAL = "4048"

        /** 允许 4K */
        const val FOURK = "1"

        /** 直链必须改写的镜像域名 */
        const val CDN_HOST = "upos-sz-mirrorhw.bilivideo.com"

        const val DASH_NOTE = "该视频为 DASH 音视频分离，需分别保存视频轨与音频轨"

        const val AUDIO_QUALITY_KEY = "音质"

        val BV_IN_PATH = Regex("""/video/(BV[1-9A-HJ-NP-Za-km-z]{10})""")
        val BV_ANY = Regex("""BV[1-9A-HJ-NP-Za-km-z]{10}""")
        val BARE_BV = Regex("""^BV[1-9A-HJ-NP-Za-km-z]{10}$""")

        /** 只接受这些编码前缀 */
        val VIDEO_CODEC_PREFIXES = listOf("avc", "hev", "hvc")
    }
}

/**
 * 从候选 key 里取第一个非空数组。
 *
 * `ParseSupport.at("a", "b")` 是**路径**访问（`this["a"]["b"]`），
 * 不是「a 或 b 任取其一」。B 站 DASH 轨的备份地址同时存在
 * `backupUrl` 与 `backup_url` 两种拼写，用路径取必有一个落空。
 */
private fun JsonObject.arrayFrom(vararg keys: String): List<kotlinx.serialization.json.JsonElement> {
    for (key in keys) {
        val arr = this[key].arr()
        if (arr.isNotEmpty()) return arr
    }
    return emptyList()
}
