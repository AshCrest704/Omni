package com.ashcrest.omni.parser.douyin

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.media.QualityLabel
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.int
import com.ashcrest.omni.parser.core.ParseSupport.long
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.ParseSupport.strings
import com.ashcrest.omni.parser.core.TrackVariant
import kotlinx.serialization.json.JsonObject

/**
 * 把抖音的作品 JSON 节点转成 [MediaInfo]。
 *
 * ## 去水印与清晰度的核心规则（逐条来自实测，不可简化）
 *
 * 1. `/playwm/` → `/play/`（wm = watermark）
 * 2. `aweme.snssdk.com` + path `/aweme/v1/play/` → 改写 host 为 `www.douyin.com`
 *    并补 `ratio=1080p`
 * 3. 清晰度按 `width*height` 降序、再按 `bitrate` 降序；
 *    **顶层 `video.width/height` 不可信**（它描述上传源，不是实际码流）
 * 4. 图集：`images[]` 逐张取最优地址，剔除水印、`~tplv-` 降权、`q(数字)` 大者优先
 * 5. Live Photo：`clip_type ∈ {3,5}` 或 `live_photo_type == 1` 或 `image.video != null`
 * 6. 图集作品的顶层 `video` 节点装的是**背景音乐**，不能当视频轨
 */
internal object DouyinMapper {

    /**
     * 主映射。
     *
     * @param item 作品节点（`aweme_detail` 或 `item_list[i]`）
     */
    fun toMedia(item: JsonObject): MediaInfo? {
        val awemeId = item.str("aweme_id", "awemeId")
        val desc = item.str("desc", "caption")
        val author = item.at("author").obj()
        // 原实现写成 item.at("video", "videoInfoRes")：`at` 是**路径**访问（item.video.videoInfoRes），
        // 不是「video 或 videoInfoRes」。抖音作品节点里不存在这一层，video 恒为 null，
        // 于是视频作品一律「没有可下载的资源」。候选 key 必须用 objectFrom。
        val video = item.objectFrom("video", "videoInfoRes")

        val imagesNode = item.at("images").arr().ifEmpty {
            item.at("image_list").arr()
        }

        val imageUrls = imagesNode.mapNotNull { img -> bestImageUrl(img.obj()) }
            .filter { it.isNotBlank() }

        // 实况视频必须与图片下标一一对应；非实况位置填空串以保持对齐
        val liveVideos: List<String> = if (imageUrls.isNotEmpty()) {
            imageUrls.indices.map { index ->
                imagesNode.getOrNull(index)?.obj()?.let { liveVideoUrl(it) }.orEmpty()
            }
        } else {
            emptyList()
        }

        val hasImages = imageUrls.isNotEmpty()
        val variants = buildVariants(video, hasImages = hasImages)
        val primary = variants.firstOrNull()

        val type = when {
            hasImages && liveVideos.any { it.isNotBlank() } -> MediaType.LIVE
            hasImages -> MediaType.IMAGE
            else -> MediaType.VIDEO
        }

        // 图集/纯视频都没解析出任何内容 → 让上层报 404，而不是返回空壳
        if (!hasImages && variants.isEmpty()) return null

        val music = item.at("music").obj()
        val musicUrl = music?.at("play_url")?.let { playUrl ->
            // play_url 可能是对象（含 url_list）或直接是字符串
            playUrl.obj()?.at("url_list")?.arr()?.firstOrNull()?.str().orEmpty()
                .ifBlank { playUrl.str() }
        }.orEmpty()

        val durationMs = video?.long("duration", "duration_ms") ?: 0L
        val publishMs = normalizeEpoch(item.long("create_time", "createTime"))

        val statistics = item.at("statistics").obj()
        val extras = buildList {
            if (statistics != null) {
                statistics.long("digg_count").takeIf { it > 0 }?.let { add("点赞" to it.toString()) }
                statistics.long("comment_count").takeIf { it > 0 }?.let { add("评论" to it.toString()) }
                statistics.long("share_count").takeIf { it > 0 }?.let { add("分享" to it.toString()) }
                statistics.long("collect_count").takeIf { it > 0 }?.let { add("收藏" to it.toString()) }
            }
            if (hasImages) add("图片数" to imageUrls.size.toString())
            if (liveVideos.any { it.isNotBlank() }) {
                add("实况图" to liveVideos.count { it.isNotBlank() }.toString())
            }
        }

        val qualityLabel = when (type) {
            MediaType.LIVE -> "${imageUrls.size} 张实况图"
            MediaType.IMAGE -> "${imageUrls.size} 张图片"
            else -> primary?.label.orEmpty()
        }

        val note = buildString {
            if (musicUrl.isNotBlank()) append("已包含背景音乐。")
            if (type == MediaType.LIVE) append("实况图会同时保存图片与视频。")
        }.trim()

        return MediaInfo(
            platform = Platform.DOUYIN,
            type = type,
            workId = awemeId.ifBlank { stableIdFrom(item) },
            title = desc.ifBlank { "抖音作品 $awemeId" },
            author = author?.str("nickname", "nickName").orEmpty(),
            avatar = author?.firstUrlFrom("avatar_thumb", "avatarThumb", "avatar_medium").orEmpty(),
            cover = coverUrl(video, item, imageUrls.firstOrNull()),
            url = primary?.url,
            images = imageUrls,
            liveVideos = liveVideos,
            musicUrl = musicUrl,
            musicTitle = music?.str("title", "music_name").orEmpty(),
            durationMs = durationMs,
            publishTimeMs = publishMs,
            quality = qualityLabel,
            variants = variants,
            referer = DouyinConstants.REFERER,
            userAgent = DouyinConstants.UA_MOBILE_ANDROID,
            extras = extras,
            note = note,
        )
    }

    // ------------------------------------------------------------------ 视频规格

    /**
     * 视频直链所在的候选字段，**顺序即优先级**。
     *
     * 2024 之后新作品常见只给 `play_addr_h264` / `play_addr_265`（HEVC）；
     * 老作品才是裸 `play_addr`。`bytevc1` 是抖音对 HEVC 的另一种叫法。
     */
    private val PLAY_ADDR_KEYS = listOf(
        "play_addr",
        "playAddr",
        "play_addr_h264",
        "playAddrH264",
        "play_addr_265",
        "playAddrH265",
        "play_addr_bytevc1",
        "playAddrBytevc1",
    )

    /**
     * 构造清晰度列表。
     *
     * 来源优先级：
     * 1. `video.bitRateList` / `video.bit_rate` 数组（按码率降序）
     * 2. `video.play_addr.url_list`（只有一档）
     * 3. `video.uri` 走原画端点
     *
     * **图集 / 实况图（`hasImages == true`）必须整段跳过**：
     * 这类作品的顶层 `video` 节点装的是背景音乐。
     * 实测 `aweme_type=68` 的图文作品，顶层 `video.play_addr.url_list`
     * 指向 `ies-music/xxx.mp3`；若照常建规格，会得到一个「视频」规格指向 mp3，
     * 随后被当成视频下载、校验失败。
     */
    private fun buildVariants(video: JsonObject?, hasImages: Boolean): List<TrackVariant> {
        if (video == null) return emptyList()
        if (hasImages) return emptyList()

        val out = ArrayList<TrackVariant>(8)

        val bitRates = video.arrayFrom("bitRateList", "bit_rate", "bitRate")

        for (node in bitRates) {
            val obj = node.obj() ?: continue
            val urls = playAddresses(obj)
            if (urls.isEmpty()) continue

            // 宽高两种位置都要看：真实响应里 `bit_rate[].play_addr` 内才有 width/height，
            // 档位节点本身往往没有。只读节点会拿到 0×0，导致排序与标签全错。
            // （原实现用 at("play_addr", "playAddr") 取路径，恒为 null，标签因此退化成「未知」。）
            val playAddr = obj.objectFrom("play_addr", "playAddr")
            val width = obj.int("width").takeIf { it > 0 } ?: playAddr?.int("width") ?: 0
            val height = obj.int("height").takeIf { it > 0 } ?: playAddr?.int("height") ?: 0
            val bitrate = obj.long("bitRate", "bit_rate")
            val isH265 = obj.str("isH265", "is_h265").let { it == "true" || it == "1" }

            out += TrackVariant(
                id = "dy:$width:$height:${if (isH265) "h265" else "h264"}:$bitrate",
                label = QualityLabel.fromResolution(width, height),
                detail = buildString {
                    append(if (isH265) "HEVC" else "AVC")
                    if (bitrate > 0) append(" · ${bitrate / 1000} kbps")
                },
                url = urls.first(),
                backups = urls.drop(1),
                hasAudio = true,
                width = width,
                height = height,
                bitrate = bitrate,
            )
        }

        // 兜底 A：play_addr 家族
        //
        // 2024 之后的详情响应经常只给 `play_addr_h264` / `play_addr_265` / `play_addr_bytevc1`，
        // 不再给 `play_addr`。原实现只认 `play_addr`/`playAddr`（且还是按路径取，恒 null），
        // 于是一条轨都拿不到 —— 这是「没有可下载的资源」的第二个成因。
        // 把所有 play_addr* 一起收集。
        if (out.isEmpty()) {
            for (key in PLAY_ADDR_KEYS) {
                val addr = video.objectFrom(key) ?: continue
                val urls = playAddresses(addr)
                if (urls.isEmpty()) continue
                // 分辨率优先用地址节点自己的（它就是真实码流），退回顶层
                val width = addr.int("width").takeIf { it > 0 } ?: video.int("width")
                val height = addr.int("height").takeIf { it > 0 } ?: video.int("height")
                val bitrate = addr.long("bit_rate", "bitRate", "data_size").takeIf { it > 0 }
                    ?: video.long("bit_rate", "bitRate")
                out += TrackVariant(
                    id = "dy:${key}:$width:$height",
                    label = QualityLabel.fromResolution(width, height),
                    detail = if (bitrate > 0) "AVC · ${bitrate / 1000} kbps" else "AVC",
                    url = urls.first(),
                    backups = urls.drop(1),
                    hasAudio = true,
                    width = width,
                    height = height,
                    bitrate = bitrate,
                )
            }
        }

        // 兜底 B：uri 走原画端点
        if (out.isEmpty()) {
            val vid = video.at("uri").str().orEmpty()
            if (vid.isNotBlank()) {
                val encoded = java.net.URLEncoder.encode(vid, "UTF-8")
                out += TrackVariant(
                    id = "dy:original",
                    label = "原画",
                    detail = "需二次跳转",
                    url = DouyinConstants.ORIGINAL_PLAY_API.format(encoded),
                    hasAudio = true,
                )
            }
        }

        return sortVariants(out)
    }

    /**
     * 按清晰度排序：先分辨率面积，再码率。
     *
     * 面积用 `width * height` 而不是短边：同为 1080P 时，
     * 1920×1080 与 1440×1080 需要区分，后者面积更小应该排后面。
     */
    fun sortVariants(variants: List<TrackVariant>): List<TrackVariant> =
        variants.distinctBy { it.url }.sortedWith(
            compareByDescending<TrackVariant> { it.width.toLong() * it.height }
                .thenByDescending { it.bitrate },
        )

    /**
     * 提取一个节点里的全部候选地址，并做去水印改写。
     *
     * 兼容三种入参形态：
     * - `play_addr` 节点本身：地址直接是节点的 `url_list`
     * - `bit_rate` 档位：地址嵌在 `playAddr[]` 里
     * - `bit_rate` 档位：地址嵌在 `play_addr.url_list` 里
     *
     * 同档内优先级：含 `v3-web` → 含 `v26-web`（改 host 为 v26-luna）→ 其余。
     */
    private fun playAddresses(node: JsonObject): List<String> {
        // 形态 A：节点本身就是 play_addr
        val directUrlList = node.at("url_list").strings()

        // 形态 B：bit_rate 档位，地址在 playAddr[]
        val fromPlayAddr = node.at("playAddr").arr()
            .mapNotNull { it.obj()?.str("src")?.ifBlank { null } }

        // 形态 C：bit_rate 档位，地址在 play_addr.url_list（也可能是 playAddr.url_list）
        val fromUrlList = node.objectFrom("play_addr", "playAddr")
            ?.at("url_list").strings()
            .orEmpty()

        val all = (directUrlList + fromPlayAddr + fromUrlList).distinct()
        if (all.isEmpty()) return emptyList()

        val ordered = buildList {
            all.firstOrNull { it.contains("v3-web") }?.let(::add)
            all.firstOrNull { it.contains("v26-web") }?.let { add(rewriteV26(it)) }
            all.forEach { if (it !in this) add(it) }
        }
        return ordered.map { watermarkFree(it) }.distinct()
    }

    /** v26-web 主机必须改写，否则拿不到可用画质 */
    private fun rewriteV26(url: String): String =
        if (url.contains("v26-web")) replaceHost(url, "v26-luna.douyinvod.com") else url

    /**
     * 去水印三连：
     * 1. `/playwm/` → `/play/`
     * 2. `aweme.snssdk.com/aweme/v1/play/` → `www.douyin.com` + `ratio=1080p`
     * 3. 补 `mime_type=video_mp4`
     */
    private fun watermarkFree(raw: String): String {
        var url = toHttps(raw).replace(DouyinConstants.WATERMARK_MARKER, "/play/")
        if (url.contains("aweme.snssdk.com") && url.contains("/aweme/v1/play/")) {
            url = replaceHost(url, "www.douyin.com")
            url = appendQueryIfAbsent(url, "ratio", DouyinConstants.UPSCALE_RATIO)
        }
        return appendQueryIfAbsent(url, "mime_type", "video_mp4")
    }

    // ------------------------------------------------------------------ 图集

    /**
     * 图片最优地址。
     *
     * 候选 = `url_list` ∪ `urlList` ∪ `download_url_list`
     * 排序：剔除水印 → 无 `~tplv-` 转码优先 → 路径 `q(\d+)` 数值大者优先
     */
    private fun bestImageUrl(image: JsonObject?): String? {
        if (image == null) return null

        val candidates = buildList {
            addAll(image.at("url_list").strings())
            addAll(image.at("urlList").strings())
            addAll(image.at("download_url_list").strings())
        }.distinct()

        if (candidates.isEmpty()) return null

        val clean = candidates.filterNot { isWatermarked(it) }
        val pool = clean.ifEmpty { candidates }

        return pool.sortedWith(
            compareBy<String>(
                // 无 ~tplv- 的排前面（0 < 1）
                { if (it.contains("~tplv-")) 1 else 0 },
                // q 数值大的排前面
                { -(qualityNumber(it) ?: 0) },
            ),
        ).firstOrNull()
    }

    private fun isWatermarked(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(DouyinConstants.IMAGE_WATERMARK_MARKER) ||
            lower.contains("watermark")
    }

    /** 路径里的 `q75` / `q100` 之类质量档位 */
    private fun qualityNumber(url: String): Int? =
        Regex("""(?:[:_-])q(\d{1,3})(?:[.:_]|$)""")
            .find(url)?.groupValues?.getOrNull(1)?.toIntOrNull()

    /**
     * Live Photo 的视频地址。
     *
     * 判定：`clip_type ∈ {3,5}`、`live_photo_type == 1`、或存在 video 节点。
     */
    private fun liveVideoUrl(image: JsonObject): String? {
        val clipType = image.int("clip_type", "clipType")
        val liveType = image.int("live_photo_type", "livePhotoType")
        val hasVideo = image.at("video").obj() != null
        val isLive = clipType == 3 || clipType == 5 || liveType == 1 || hasVideo
        if (!isLive) return null

        val video = image.at("video").obj() ?: return null
        val urls = buildList {
            addAll(
                video.at("playAddr").arr()
                    .mapNotNull { it.obj()?.str("src")?.ifBlank { null } },
            )
            // at("a","b") 是路径访问，取不到候选 key；这里必须逐个试
            addAll(
                video.objectFrom("play_addr_h264", "playAddrH264")
                    ?.at("url_list").strings()
                    .orEmpty(),
            )
            addAll(
                video.objectFrom("play_addr", "playAddr")
                    ?.at("url_list").strings()
                    .orEmpty(),
            )
            addAll(
                video.objectFrom("play_addr_265", "playAddrH265")
                    ?.at("url_list").strings()
                    .orEmpty(),
            )
        }.distinct()

        if (urls.isEmpty()) return null
        val preferred = urls.firstOrNull { it.contains("v3-web") }
            ?: urls.firstOrNull { it.contains("v26-web") }?.let(::rewriteV26)
            ?: urls.first()
        return watermarkFree(preferred)
    }

    // ------------------------------------------------------------------ 封面

    private fun coverUrl(video: JsonObject?, item: JsonObject, fallback: String?): String {
        val chain = listOf(
            video?.firstUrlFrom("originCover", "origin_cover"),
            video?.firstUrlFrom("cover"),
            video?.firstUrlFrom("dynamicCover", "dynamic_cover"),
            item.firstUrlFrom("cover"),
            fallback,
        )
        return chain.filterNotNull().firstOrNull { it.isNotBlank() }.orEmpty()
    }

    // ------------------------------------------------------------------ 小工具

    /**
     * 时间戳归一化到毫秒。
     *
     * 抖音的 `create_time` 是**秒**，但部分接口混用毫秒。
     * 小于 1e12 视为秒（1e12 ms ≈ 2001 年，秒级时间戳要到公元 33658 年才到这个量级）。
     */
    private fun normalizeEpoch(raw: Long): Long = when {
        raw <= 0L -> 0L
        raw < 1_000_000_000_000L -> raw * 1000
        else -> raw
    }

    /** 作品没有 aweme_id 时用内容的稳定摘要兜底（避免 taskKey 冲突） */
    private fun stableIdFrom(item: JsonObject): String {
        val seed = item.str("desc", "caption") + item.at("video").obj()?.str("uri").orEmpty()
        return "dy-" + Integer.toHexString(seed.hashCode())
    }

    private fun toHttps(url: String): String = when {
        url.isBlank() -> url
        url.startsWith("//") -> "https:$url"
        url.startsWith("http://", true) -> "https://" + url.substringAfter("://")
        url.startsWith("https://", true) -> url
        else -> "https://$url"
    }

    private fun replaceHost(url: String, newHost: String): String = runCatching {
        val uri = java.net.URI(url)
        java.net.URI(
            uri.scheme ?: "https",
            uri.userInfo,
            newHost,
            uri.port,
            uri.path,
            uri.query,
            uri.fragment,
        ).toString()
    }.getOrDefault(url)

    /**
     * 只在 query 里没有该参数时追加，避免覆盖平台已给的值。
     *
     * 不用正则：key 是动态参数，每次 `Regex(...)` 都要重新编译模式；
     * 直接用「分隔符 + key + =」的子串查找，语义等价且无编译开销。
     */
    private fun appendQueryIfAbsent(url: String, key: String, value: String): String {
        if (url.contains("?$key=") || url.contains("&$key=")) return url
        val separator = if (url.contains('?')) '&' else '?'
        return "$url$separator$key=$value"
    }
}
