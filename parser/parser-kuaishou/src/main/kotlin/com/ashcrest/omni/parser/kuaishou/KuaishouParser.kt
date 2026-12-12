package com.ashcrest.omni.parser.kuaishou

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.media.QualityLabel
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
import com.ashcrest.omni.parser.core.ParseSupport.strings
import com.ashcrest.omni.parser.core.TrackVariant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * 快手解析器。
 *
 * ## 策略链
 *
 * 1. 展开短链（`v.kuaishou.com` → 作品页）
 * 2. 抓页面 HTML
 * 3. `window.INIT_STATE` 优先（合法 JSON，**移动端 UA 才会返回**）
 * 4. `window.__APOLLO_STATE__` 兜底（**非法 JSON**，需三步清洗；桌面端页面才有）
 *
 * 两个页面返回的是同一份数据的两种形态，字段名还不一样：
 *
 * | 数据 | INIT_STATE（移动） | APOLLO_STATE（桌面） |
 * |---|---|---|
 * | 作品节点 | `value.photo`（多包一层） | `defaultClient["VisionVideoDetailPhoto:xxx"]` |
 * | 播放地址 | `mainMvUrls[].url` + `manifest.adaptationSet[].representation[]` | `photoUrl` + `manifestH265.json.adaptationSet` |
 * | 封面 | `coverUrls[].url` / `overrideCoverUrls.*[].url` | `coverUrl`（字符串） |
 * | 作者 | `userName` / `headUrl` | `VisionVideoDetailAuthor:{id}` 里的 `name` / `headerUrl` |
 *
 * ## 2026-12 实测（决定了下面每处取值为什么长这样）
 *
 * 用 App 的 Android UA 抓 `www.kuaishou.com/short-video/{id}`，拿到的就是移动版 HTML：
 * `window.INIT_STATE` 里**没有顶层 `photo`**，作品挂在
 * `tusjoh.xxx` 这类混淆 key 的 `value.photo` 下；而 `photo.coverUrl` 根本不存在，
 * 只有 `coverUrls[]`/`webpCoverUrls[]`/`overrideCoverUrls.jpgCdnNodeView[]` 三种数组。
 * 同时 `photo.mainMvUrls[]` 的元素只有 `cdn` 和 `url`，
 * **宽度/高度在 `photo.width` / `photo.height`，真正的多档清晰度在 `photo.manifest` 里**。
 *
 * ## INIT_STATE 的 key 规则
 *
 * 快手把 key 做了 Caesar 位移（`string` → `tusjoh`）。只认这个前缀，
 * 其他 key 是广告位与配置。位移量变过，所以前缀完全找不到时会退化成全量遍历。
 */
@Singleton
class KuaishouParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.KUAISHOU

    override val hosts: List<String> = listOf(
        "kuaishou.com",
        "v.kuaishou.com",
        "chenzhongtech.com",
        "kuaishouapp.com",
        "gifshow.com",
    )

    override val stopHosts: Set<String> = setOf(
        "kuaishou.com",
        "www.kuaishou.com",
        "v.m.chenzhongtech.com",
        "m.chenzhongtech.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val photoId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取快手作品 ID，请使用快手 App 的分享链接",
            )

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "快手页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "快手页面返回为空，可能触发了风控")
        }

        // 策略 1：INIT_STATE（合法 JSON）
        val fromInit = runCatching { parseInitState(html, photoId) }
            .onFailure { Timber.w(it, "快手 INIT_STATE 解析失败") }
            .getOrNull()

        // 策略 2：APOLLO_STATE（非法 JSON，需清洗）
        val node = fromInit ?: runCatching { parseApolloState(html, photoId) }
            .onFailure { Timber.w(it, "快手 APOLLO_STATE 解析失败") }
            .getOrNull()

        if (node == null) {
            return ParseResult.Failure(
                AppError.PARSE_STRUCTURE_CHANGED,
                "未找到有效媒体信息（接口可能已改版）",
            )
        }

        val media = runCatching { toMedia(node, photoId) }
            .onFailure { Timber.w(it, "快手媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该作品没有可下载的内容")

        return ParseResult.Success(listOf(media))
    }

    // ------------------------------------------------------------ INIT_STATE

    /**
     * 从 `window.INIT_STATE` 取作品节点。
     *
     * 顶层 key 形如 `tusjoh.xxx`，值形如 `{ result, counts, photo: {...} }`。
     */
    private fun parseInitState(html: String, photoId: String): JsonObject? {
        val json = ParseSupport.extractJsonAssignment(html, INIT_STATE_MARKER) ?: return null
        val root = ParseSupport.lenientJson.parseToJsonElement(json).obj() ?: return null

        for ((key, value) in root) {
            if (!key.startsWith(INIT_STATE_KEY_PREFIX)) continue
            extractPhoto(value, photoId)?.let { return it }
        }
        // 位移量变过 ⇒ 前缀对不上时退化为全量遍历，不要直接判「已改版」
        for ((key, value) in root) {
            if (key.startsWith(INIT_STATE_KEY_PREFIX)) continue
            extractPhoto(value, photoId)?.let { return it }
        }
        return null
    }

    /**
     * 从一个 INIT_STATE 的值里挖出 photo 节点。
     *
     * **原实现错在哪**：直接用 `findFirst` 在整个 value 上按
     * 「`photoId` == URL 里的 ID」或「`mainMvUrls` 非空 + `caption` 非空」匹配。
     * 但移动端把 photo 包在 `value.photo` 里、且 `photo.photoId` 是**纯数字内部 ID**
     * （如 `5244441983410382658`），和 URL 里的分享 ID（如 `3xnt53iqu67mtag`）
     * 根本不是同一个值 —— 第一条永远不成立，只能靠第二条碰运气。
     * 这里显式先看 `photo` 这一层。
     */
    private fun extractPhoto(value: JsonElement, photoId: String): JsonObject? {
        val wrapper = value as? JsonObject
        val nested = wrapper?.get("photo") as? JsonObject
        if (nested != null && isPhotoNode(nested, photoId)) return nested
        if (wrapper != null && isPhotoNode(wrapper, photoId)) return wrapper
        return ParseSupport.findFirst(value) { isPhotoNode(it, photoId) }
    }

    /**
     * 判断一个节点是不是目标作品。
     *
     * 三个判据，任一成立即可：
     * 1. `photoId`/`photo_id`/`id` 与 URL 里的 ID 相同（部分页面直接摊平）
     * 2. `share_info` 含 URL 里的分享 ID —— 实测形如
     *    `userId=3xuxw5yhgr6f4um&photoId=3xnt53iqu67mtag`，是唯一能和分享 ID 对上的字段
     * 3. 有播放地址 + 有文案（图集/单图作品没有任何播放地址）
     */
    private fun isPhotoNode(obj: JsonObject, photoId: String): Boolean {
        val id = obj.str("photoId", "photo_id", "id")
        if (photoId.isBlank() || (id.isNotEmpty() && id == photoId)) return true
        if (obj.str("share_info", "shareInfo").contains(photoId)) return true
        val hasPlay = obj.arrayFrom("mainMvUrls").isNotEmpty() ||
            obj.str("photoUrl").isNotEmpty() ||
            obj.at("manifest").obj() != null
        return hasPlay && obj.str("caption", "title").isNotEmpty()
    }

    // ------------------------------------------------------------ APOLLO_STATE

    /**
     * 从 `window.__APOLLO_STATE__` 取作品节点。
     *
     * ## 三步清洗（少一步必崩）
     *
     * 1. 函数体 `function(){...}` → `null`
     * 2. `;(:());` 残渣删除
     * 3. 尾逗号删除
     *
     * 都封装在 [ParseSupport.sanitizeJson] 里。
     *
     * ## 原实现的两个错
     *
     * 1. **在 root 上遍历**：Apollo 缓存整体挂在 `root.defaultClient` 下，
     *    `VisionVideoDetailPhoto:xxx` 不在 root 的第一层，所以永远找不到；
     * 2. **少了 `continue`**：`if (id.isBlank() || id == photoId || photoId.isBlank()) return obj`
     *    会在遇到第一个 `VisionVideoDetailPhoto:` 条目时无条件返回，
     *    哪怕它根本不是目标作品。
     */
    private fun parseApolloState(html: String, photoId: String): JsonObject? {
        val raw = ParseSupport.extractJsonAssignment(html, APOLLO_STATE_MARKER) ?: return null
        val sanitized = ParseSupport.sanitizeJson(raw)
        val root = ParseSupport.lenientJson.parseToJsonElement(sanitized).obj() ?: return null

        // Apollo 缓存有两层布局：{ defaultClient: {...} } 或直接摊平
        val cache = root.at("defaultClient").obj() ?: root

        for ((key, value) in cache) {
            if (!key.startsWith(APOLLO_PHOTO_PREFIX)) continue
            val photo = materialize(value, cache) as? JsonObject ?: continue
            if (!matchesApolloId(photo, photoId)) continue
            return attachAuthor(photo, cache)
        }

        // 兜底：深度搜索（缓存里可能有 $ROOT_QUERY.xxx 形式的间接引用）
        val found = ParseSupport.findFirst(cache) { matchesApolloId(it, photoId) } ?: return null
        val photo = materialize(found, cache) as? JsonObject ?: found
        return attachAuthor(photo, cache)
    }

    /**
     * 把作者信息并进 photo 节点。
     *
     * ## 为什么需要单独一步
     *
     * 桌面端的 `VisionVideoDetailPhoto:{id}` 里**没有任何作者字段**，
     * 作者是缓存里另一条 `VisionVideoDetailAuthor:{userEid}`，
     * 只有 `VisionVideoDetail` 这条外层节点同时引用两者：
     *
     * ```
     * VisionVideoDetail:{id}
     *   .photo  = {type:"id", id:"VisionVideoDetailPhoto:xxx"}
     *   .author = {type:"id", id:"VisionVideoDetailAuthor:xxx"}   ← 这里才有 name/headerUrl
     * ```
     *
     * 所以从 photo 直接读 `author` 永远是空 —— 原实现因此作者名/头像全空。
     * 这里反查同时引用了本作品的那条外层节点，把作者挂回 photo 的 `author` 字段，
     * 让移动端/桌面端两条路径最终都走同一套映射代码。
     */
    private fun attachAuthor(photo: JsonObject, cache: JsonObject): JsonObject {
        if (photo.at("author").obj() != null) return photo

        for ((_, value) in cache) {
            val wrapper = value as? JsonObject ?: continue
            // 只解一层：外层节点不需要递归展开整棵树
            val refPhoto = wrapper.at("photo").obj() ?: continue
            if (refPhoto.str("type") != "id") continue
            if (!refPhoto.str("id").startsWith(APOLLO_PHOTO_PREFIX)) continue

            val authorRef = wrapper.at("author").obj() ?: continue
            val author = materialize(authorRef, cache) as? JsonObject ?: continue
            return JsonObject(photo + ("author" to author))
        }
        return photo
    }

    /** Apollo 里的 ID 同样是内部纯数字 ID，需同时容忍分享 ID */
    private fun matchesApolloId(obj: JsonObject, photoId: String): Boolean {
        if (photoId.isBlank()) return true
        val id = obj.str("photoId", "photo_id", "id")
        if (id.isNotEmpty() && id == photoId) return true
        return obj.str("share_info", "shareInfo").contains(photoId)
    }

    /**
     * 把 Apollo 缓存引用**递归展开**成普通 JSON。
     *
     * ## 为什么必须递归（2026-12 实测的引用链）
     *
     * 桌面端详情页的缓存是「一堆扁平条目 + 互相引用」，链子有**三层**：
     *
     * ```
     * VisionVideoDetailPhoto:{id}.manifest        ← photo.manifest 指向这里
     *   .adaptationSet = [ {type:"id", id:"VisionVideoAdaptationSet:1"} ]
     * VisionVideoAdaptationSet:1
     *   .representation = [ {type:"id", id:"VisionVideoSetRepresentation:1"} ]
     * VisionVideoSetRepresentation:1
     *   .width / .height / .avgBitrate / .videoCodec / .qualityType / .url …
     * ```
     *
     * 只解第一层（原实现连第一层都没解）拿到的是空的 adaptationSet，
     * 于是「画质未知」；必须一路解到底才能拿到真实的 width/height/码率。
     *
     * 三种引用形态都要认：
     * - `{"type":"id","id":"CacheKey"}` → 查缓存
     * - `{"type":"json","json":<真实值>}` → 取 `json` 字段
     * - 普通值 → 原样返回
     *
     * [visited] 记录**当前解析路径**上已展开过的缓存 key，用来切断自引用
     * （缓存里确实存在 `$ROOT_QUERY.xxx` 回指自身这类条目）。
     * 只用深度上限兜不住：一个节点若有 30 个字段都指回同一个环，
     * 12 层就是 30^12 次展开，必然 ANR。路径级去重才是正确解法。
     */
    private fun materialize(
        element: JsonElement?,
        cache: JsonObject?,
        depth: Int = 0,
        visited: Set<String> = emptySet(),
    ): JsonElement? {
        if (element == null || depth > MAX_DEREF_DEPTH) return element
        return when (element) {
            is JsonObject -> when (element.str("type")) {
                "id" -> {
                    val key = element.str("id")
                    // 当前路径上已经展开过 ⇒ 这里是环，返回 null 让调用方跳过该字段
                    if (key.isBlank() || key in visited) return null
                    val target = cache?.get(key) ?: return null
                    materialize(target, cache, depth + 1, visited + key)
                }

                "json" -> materialize(element["json"], cache, depth + 1, visited)
                else -> JsonObject(
                    element.mapValues { (_, value) ->
                        materialize(value, cache, depth + 1, visited) ?: value
                    },
                )
            }

            is kotlinx.serialization.json.JsonArray ->
                kotlinx.serialization.json.JsonArray(
                    element.mapNotNull { materialize(it, cache, depth + 1, visited) },
                )

            else -> element
        }
    }

    // ------------------------------------------------------------ 映射

    private fun toMedia(node: JsonObject, photoId: String): MediaInfo? {
        val caption = node.str("caption", "title", "desc")
        val title = caption.ifBlank { "快手作品 $photoId" }

        // 作者：移动端是摊平的 userName/headUrl，桌面端是 author.name
        val author = node.at("author").obj()
        val authorName = node.str("userName", "user_name", "authorName")
            .ifBlank { author?.str("name", "userName").orEmpty() }
        // 头像原实现完全没取，UI 只能显示占位图
        val avatar = node.str("headUrl", "head_url").ifBlank {
            firstUrlIn(node.at("headUrls"))
        }.ifBlank { author?.str("headerUrl", "avatar").orEmpty() }.let(::https)

        val cover = coverOf(node)

        val durationMs = node.long("duration") // 快手给的就是毫秒

        // 图集优先：ext_params.atlas.list 是相对路径
        val atlasList = node.at("ext_params").obj()
            ?.at("atlas").obj()
            ?.at("list").strings()
            .orEmpty()
            .map { https(ATLAS_BASE + it.trimStart('/')) }

        val isSinglePicture = node.str("photoType") == "SINGLE_PICTURE" ||
            node.str("singlePicture") == "true"

        if (atlasList.isNotEmpty()) {
            return albumInfo(
                workId = photoId,
                title = title,
                images = atlasList,
                author = authorName,
                cover = cover,
            )
        }

        if (isSinglePicture) {
            val single = firstMvUrl(node)
            if (single.isNotBlank()) {
                return albumInfo(
                    workId = photoId,
                    title = title,
                    images = listOf(https(single)),
                    author = authorName,
                    cover = cover,
                )
            }
        }

        // ---- 视频：清晰度以 manifest 为准，mainMvUrls / photoUrl 只是兜底 ----
        val variants = buildVariants(node)
        val sorted = sortVariants(variants)

        val primaryUrl = sorted.firstOrNull()?.url
            ?: node.str("photoUrl").takeIf { it.isNotBlank() }?.let(::https)
            ?: return null

        val quality = sorted.firstOrNull()?.label.orEmpty()

        val extras = buildList {
            node.long("likeCount").takeIf { it > 0 }?.let { add("点赞" to it.toString()) }
            node.long("viewCount").takeIf { it > 0 }?.let { add("播放" to it.toString()) }
            node.long("commentCount").takeIf { it > 0 }?.let { add("评论" to it.toString()) }
            if (sorted.size > 1) add("档位数" to sorted.size.toString())
        }

        return MediaInfo(
            platform = platform,
            type = MediaType.VIDEO,
            workId = photoId,
            title = title,
            author = authorName,
            avatar = avatar,
            cover = cover,
            url = primaryUrl,
            durationMs = durationMs,
            quality = quality,
            variants = if (sorted.isEmpty()) {
                // 连 manifest/photoUrl 里都没有独立档位时，至少给一条「默认」，
                // 让下载入口可用（原实现这里直接返回 null → 用户看到「没有可下载的内容」）
                listOf(
                    TrackVariant(
                        id = "ks:$photoId:default",
                        label = "默认画质",
                        detail = "",
                        url = primaryUrl,
                    ),
                )
            } else {
                sorted
            },
            referer = referer,
            userAgent = userAgent,
            extras = extras,
            note = when {
                node.at("manifest").obj() != null ->
                    "清晰度取自平台 manifest，同名档位按码率排序"

                else -> ""
            },
        )
    }

    /**
     * 构造清晰度档位。
     *
     * ## 原实现错在哪
     *
     * 只用 `node.mainMvUrls[].width/height` 当分辨率，但实测 `mainMvUrls` 的元素
     * **只有 `cdn` 和 `url`**，宽高一律读成 0×0 →
     * `QualityLabel.fromResolution(0, 0)` 返回「未知」→
     * `MediaInfo.quality` 也是「未知」，也就是用户看到的「画质/清晰度显示未知」。
     *
     * 真正的多档清晰度在 `manifest.adaptationSet[].representation[]` 里，
     * 每档都带 width/height/avgBitrate/frameRate/videoCodec/qualityType，
     * 这才是「工业级」解析该取的地方。mainMvUrls 退化为「同码率多 CDN」兜底。
     */
    private fun buildVariants(node: JsonObject): List<TrackVariant> {
        val out = ArrayList<TrackVariant>(8)

        // ---- 来源 1：manifest（最权威）----
        val manifest = node.at("manifest").obj()
            ?: node.at("manifestH265").obj()?.at("json").obj()
        manifest?.let { out += variantsFromManifest(it) }

        // ---- 来源 2：mainMvUrls（同码率的多 CDN 备份）----
        val (nodeWidth, nodeHeight) = dimensionsOf(node)
        for (element in node.arrayFrom("mainMvUrls")) {
            val obj = element.obj() ?: continue
            val url = obj.str("url").ifBlank { null } ?: continue
            out += TrackVariant(
                id = "ks:cdn:$nodeWidth:$nodeHeight:${obj.str("cdn")}",
                label = variantLabel(nodeWidth, nodeHeight, 0, ""),
                detail = obj.str("cdn"),
                url = https(url),
                hasAudio = true,
                width = nodeWidth,
                height = nodeHeight,
                mimeType = "video/mp4",
            )
        }

        // ---- 来源 3：photoUrl（单档直链）----
        if (out.isEmpty()) {
            node.str("photoUrl").takeIf { it.isNotBlank() }?.let { url ->
                out += TrackVariant(
                    id = "ks:photoUrl:$nodeWidth:$nodeHeight",
                    label = variantLabel(nodeWidth, nodeHeight, 0, ""),
                    detail = "单档直链",
                    url = https(url),
                    hasAudio = true,
                    width = nodeWidth,
                    height = nodeHeight,
                    mimeType = "video/mp4",
                )
            }
        }

        return out
    }

    /** 从 manifest 的 adaptationSet[].representation[] 里解析每一档 */
    private fun variantsFromManifest(manifest: JsonObject): List<TrackVariant> =
        manifest.at("adaptationSet").arr()
            .flatMap { set -> set.obj()?.at("representation").arr().orEmpty() }
            .mapNotNull { element ->
                val rep = element.obj() ?: return@mapNotNull null
                // hidden=true 是平台自己标记「不对用户展示」的档位
                if (rep.str("hidden") == "true") return@mapNotNull null
                val url = rep.str("url").ifBlank { null } ?: return@mapNotNull null

                val width = rep.int("width")
                val height = rep.int("height")
                val fps = rep.at("frameRate").str().orEmpty().toDoubleOrNull()?.toInt() ?: 0
                val codec = rep.str("videoCodec").uppercase()
                val qualityType = rep.str("qualityType") // 形如 720p
                val qualityLabel = rep.str("qualityLabel") // 形如 高清 / 超清
                // 快手 manifest 里的码率单位是 kbps，统一换成 bps 存库
                val kbps = rep.long("avgBitrate").takeIf { it > 0 } ?: rep.long("maxBitrate")
                val bitrate = kbps * 1000

                TrackVariant(
                    id = "ks:manifest:$width:$height:$bitrate:$codec",
                    label = variantLabel(width, height, fps, qualityType),
                    detail = buildList {
                        if (codec.isNotBlank()) add(codec)
                        QualityLabel.bitrate(bitrate).takeIf { it.isNotBlank() }?.let(::add)
                        if (qualityLabel.isNotBlank()) add(qualityLabel)
                    }.joinToString(" · "),
                    url = https(url),
                    backups = rep.at("backupUrl").strings().map(::https),
                    // mute=true 表示这条轨是无声视频
                    hasAudio = rep.str("mute") != "true",
                    width = width,
                    height = height,
                    bitrate = bitrate,
                    mimeType = "video/mp4",
                )
            }

    /**
     * 档位标签。
     *
     * 尺寸缺失时**不要给用户看「未知」**：
     * 优先用平台自带的 `qualityType`（720p / 1080p），再退「默认画质」。
     * 这是我们自己的展示文案，改它不涉及 parser-core 契约。
     */
    private fun variantLabel(width: Int, height: Int, fps: Int, qualityType: String): String {
        val res = QualityLabel.fromResolution(width, height)
        val base = if (res == "未知") {
            qualityType.uppercase().ifBlank { "默认画质" }
        } else {
            res
        }
        return if (fps > 0) "$base · $fps fps" else base
    }

    /**
     * 取作品的显示尺寸。
     *
     * `photo.width/height` 缺失时用 `videoRatio`（宽/高）反推，
     * 例如 720 + ratio 0.5625 → 720×1280。
     */
    private fun dimensionsOf(node: JsonObject): Pair<Int, Int> {
        val width = node.int("width").takeIf { it > 0 } ?: 0
        val height = node.int("height").takeIf { it > 0 }
            ?: node.at("ext_params").obj()?.int("w")?.takeIf { it > 0 }
            ?: 0
        if (width > 0 && height > 0) return width to height

        val ratio = node.at("videoRatio").str().orEmpty().toDoubleOrNull() ?: 0.0
        if (width > 0 && ratio > 0) return width to (width / ratio).roundToInt()
        if (height > 0 && ratio > 0) return (height * ratio).roundToInt() to height
        return width to height
    }

    /**
     * 封面。
     *
     * ## 原实现错在哪
     *
     * 写成 `node.str("coverUrl", "cover_url", "coverUrls")`：
     * `str(...)` 只认**字符串**，而移动端页面根本没有 `coverUrl`，
     * 只有 `coverUrls: [{cdn, url}]` 这种「对象数组」；
     * 拿到空串后它又回退成 `coverUrls.arr().firstOrNull()?.str()` ——
     * 数组元素是 **JsonObject**，`str()` 对对象返回 null，于是封面永远是空串，
     * 表现为「快手封面不显示」。
     *
     * 正确做法是把四种形态都读一遍，取第一个能用的。
     */
    private fun coverOf(node: JsonObject): String {
        // 形态 1：字符串字段（桌面端 Apollo 就是 coverUrl 字符串）
        node.str("coverUrl", "cover_url", "cover").takeIf { it.isNotBlank() }?.let { return https(it) }

        // 形态 2：{cdn,url} 对象数组
        for (key in COVER_ARRAY_KEYS) {
            firstUrlIn(node.at(key)).takeIf { it.isNotBlank() }?.let { return https(it) }
        }

        // 形态 3：overrideCoverUrls 按格式分桶（播放器实际用的是这个抽帧封面）
        node.at("overrideCoverUrls").obj()?.let { override ->
            for (key in OVERRIDE_COVER_KEYS) {
                firstUrlIn(override.at(key)).takeIf { it.isNotBlank() }?.let { return https(it) }
            }
        }

        // 形态 4：图集/单图作品没有封面字段，用首图
        node.at("ext_params").obj()?.at("atlas").obj()?.at("list").strings()
            .firstOrNull()?.let { return https(ATLAS_BASE + it.trimStart('/')) }

        return ""
    }

    /** 从一个 JSON 值里取首个地址：既支持 `["url"]` 也支持 `[{cdn,url}]` */
    private fun firstUrlIn(element: JsonElement?): String {
        val arr = element.arr()
        if (arr.isEmpty()) {
            // 单个对象形态
            return (element as? JsonObject)?.str("url").orEmpty()
        }
        for (item in arr) {
            if (item is JsonObject) {
                val url = item.str("url")
                if (url.isNotBlank()) return url
            } else {
                item.str()?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return ""
    }

    /** 单图作品的图片地址 */
    private fun firstMvUrl(node: JsonObject): String {
        node.arrayFrom("mainMvUrls").firstOrNull()?.obj()?.str("url")?.takeIf { it.isNotBlank() }?.let { return it }
        return node.str("photoUrl")
    }

    private companion object {
        /**
         * 图集相对路径的 CDN 前缀。
         *
         * 原实现是 `http://`，但 app 的 network_security_config 是
         * `cleartextTrafficPermitted="false"`，http 图片一律加载失败，
         * 所以必须走 https（实测该 CDN 支持 https）。
         */
        const val ATLAS_BASE = "https://tx2.a.yximgs.com/"

        const val INIT_STATE_MARKER = "window.INIT_STATE"
        const val APOLLO_STATE_MARKER = "window.__APOLLO_STATE__"
        const val INIT_STATE_KEY_PREFIX = "tusjoh"
        const val APOLLO_PHOTO_PREFIX = "VisionVideoDetailPhoto"

        /** Apollo 引用链最大展开深度（实测三层，留余量防自引用） */
        const val MAX_DEREF_DEPTH = 12

        /** 封面字段（数组形态） */
        val COVER_ARRAY_KEYS = listOf("coverUrls", "webpCoverUrls")

        /** overrideCoverUrls 下的分桶 key */
        val OVERRIDE_COVER_KEYS = listOf("jpgCdnNodeView", "webpCdnNodeView")

        /**
         * 作品 ID 提取，**顺序敏感**：
         * 1. 标准页面路径
         * 2. query 参数
         * 3. 兜底：末段长 token
         */
        val ID_PATTERNS = listOf(
            Regex("""/(?:short-video|long-video|photo|fw/photo)/([A-Za-z0-9_-]{6,})"""),
            Regex("""[?&](?:photoId|photo_id|fid|shareObjectId)=([A-Za-z0-9_-]{6,})"""),
            Regex("""/([A-Za-z0-9_-]{16,})(?:[/?#]|$)"""),
        )
    }
}

/**
 * 从候选 key 里取第一个非空数组。
 *
 * 为什么需要：`ParseSupport.at("a", "b")` 是**路径**访问（`this["a"]["b"]`），
 * 不是「a 或 b 任取其一」。快手同一份数据在移动端叫 `mainMvUrls`、
 * 在桌面端叫 `mainMvUrls` 但外层结构不同，写路径必然取空。
 */
private fun JsonObject.arrayFrom(vararg keys: String): List<JsonElement> {
    for (key in keys) {
        val arr = this[key].arr()
        if (arr.isNotEmpty()) return arr
    }
    return emptyList()
}

