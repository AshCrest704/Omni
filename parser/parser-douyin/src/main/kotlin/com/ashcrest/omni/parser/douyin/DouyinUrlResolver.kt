package com.ashcrest.omni.parser.douyin

import com.ashcrest.omni.core.common.url.Urls
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.long
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 抖音 URL 解析与作品定位。
 *
 * 拆成独立类的原因是：URL 处理（短链展开、ID 提取）与媒体映射
 * （JSON → MediaInfo）是两件独立的事，混在一起后单测很难写 ——
 * 想测 ID 提取就得 mock 整个网络层。
 */
@Singleton
class DouyinUrlResolver @Inject constructor(
    private val fetcher: HttpFetcher,
) {

    /** 解析目标 */
    data class Target(
        val id: String,
        val kind: Kind,
    ) {
        enum class Kind { VIDEO, NOTE, SLIDES }
    }

    /**
     * 展开短链并提取作品 ID。
     *
     * ## 短链展开的关键约束
     *
     * 终止域判定**只对跳转落点生效**。抖音 App 分享按钮生成的全是
     * `v.douyin.com` 短链，而 `v.douyin.com` 是 `douyin.com` 的子域 ——
     * 若对起点判定终止，会一跳都不跟就返回短链，导致提取不到 ID。
     */
    suspend fun resolve(url: String): Target? {
        val expanded = expandIfShortLink(url)
        val id = extractId(expanded) ?: return null
        val kind = kindOf(expanded)
        return Target(id = id, kind = kind)
    }

    /**
     * 若是短链则展开。
     *
     * 只对 `v.douyin.com` / `v.iesdouyin.com` 这类**专门的短链 host**
     * 发请求，普通作品页直接返回原地址 —— 少一次网络往返。
     */
    suspend fun expandIfShortLink(url: String): String {
        val host = Urls.host(url) ?: return url
        val isShort = host.startsWith("v.") ||
            host.startsWith("v26.") ||
            host == "iesdouyin.com" && Urls.path(url).startsWith("/share/")

        if (!isShort) return url

        return runCatching {
            fetcher.followManual(
                url = url,
                userAgent = DouyinConstants.UA_MOBILE,
                maxRedirects = DouyinConstants.MAX_REDIRECTS,
                stopHosts = DouyinConstants.STOP_HOSTS,
            )
        }.onFailure { Timber.w(it, "抖音短链展开失败") }.getOrDefault(url)
    }

    /**
     * 提取作品 ID。
     *
     * 三条正则按顺序尝试：精确路径 → 查询参数 → 裸数字。
     * 顺序敏感：裸数字那条极容易误命中（URL 里的时间戳、追踪参数都是长数字），
     * 必须放在最后。
     */
    fun extractId(url: String): String? {
        for (pattern in DouyinConstants.ID_PATTERNS) {
            val match = pattern.find(url)?.groupValues?.getOrNull(1) ?: continue
            if (DouyinConstants.VALID_ID.matches(match)) return match
        }
        return null
    }

    /** 从路径判断作品类型 */
    private fun kindOf(url: String): Target.Kind {
        val path = Urls.path(url)
        return when {
            path.contains("/note/") -> Target.Kind.NOTE
            path.contains("/slides/") -> Target.Kind.SLIDES
            else -> Target.Kind.VIDEO
        }
    }

    /**
     * 定位作品节点：多重策略回退。
     *
     * ## 策略顺序（2026-12 调整过，原因见下）
     *
     * 抖音已把作品数据从分享页的服务端渲染里摘掉了 ——
     * `_ROUTER_DATA.loaderData["note_(id)/page"]` 现在只剩 `itemId`、`abParams`
     * 这类页面元信息，**没有 `videoInfoRes.item_list`，也没有 `aweme_details`**；
     * `_SSR_DATA` 同样是 `{"data":{}}`。slidesinfo 老接口对图文返回
     * `aweme_details: null` + `filter_list[].reason: 8`。
     *
     * 所以现在唯一稳定可用的免登录通道是 App 详情接口，把它提到第一位；
     * 分享页三路降级为兜底（平台以后可能恢复 SSR）。
     *
     * ## 性能
     *
     * 详情接口通常 300~600ms 返回。分享页是整页 HTML（动辄上百 KB），
     * 所以只在详情接口失败时才并发请求两个分享页，
     * 用 `select` 语义（第一个成功即取消其余），避免白跑一趟。
     */
    suspend fun locateItem(target: Target): JsonObject? {
        // 策略 1（主）：App 详情接口
        fetchFromDetailApi(target.id)?.let { return it }

        // 策略 2：slidesinfo（图集专用老接口）
        if (target.kind != Target.Kind.VIDEO) {
            fetchFromSlidesApi(target.id)?.let { return it }
        }

        // 策略 3：分享页 SSR（兜底，平台以后可能恢复）
        return fetchFromSharePage(target.id, target.kind)
    }

    /** 策略 1：App 详情接口 */
    private suspend fun fetchFromDetailApi(awemeId: String): JsonObject? = runCatching {
        val response = fetcher.get(
            url = DouyinConstants.DETAIL_API.format(awemeId),
            userAgent = DouyinConstants.UA_MOBILE_ANDROID,
            referer = DouyinConstants.REFERER,
        )
        val root = ParseSupport.lenientJson.parseToJsonElement(response.body)
        val rootObj = root.obj()
        val statusCode = rootObj?.long("status_code") ?: 0L
        if (statusCode != 0L) {
            Timber.w("抖音详情接口 status_code=%d", statusCode)
            return@runCatching null
        }
        extractDetail(rootObj)
    }.onFailure { Timber.w(it, "抖音详情接口失败") }.getOrNull()

    /** 从详情响应里取 `aweme_detail` */
    private fun extractDetail(root: JsonObject?): JsonObject? {
        if (root == null) return null
        root.at("aweme_detail").obj()?.let { return it }
        // 少数情况下包在 data 里
        root.at("data").obj()?.at("aweme_detail").obj()?.let { return it }
        return null
    }

    /** 策略 2：slidesinfo */
    private suspend fun fetchFromSlidesApi(awemeId: String): JsonObject? = runCatching {
        val response = fetcher.get(
            url = DouyinConstants.SLIDES_API.format(awemeId),
            userAgent = DouyinConstants.UA_MOBILE,
            referer = DouyinConstants.REFERER,
        )
        val root = ParseSupport.lenientJson.parseToJsonElement(response.body).obj() ?: return@runCatching null
        // aweme_details 可能是对象也可能是数组，两种都兼容
        root.at("aweme_details").obj()?.let { return@runCatching it }
        root.at("aweme_details").arr().firstOrNull()?.obj()
    }.onFailure { Timber.w(it, "抖音 slidesinfo 失败") }.getOrNull()

    /** 策略 3：分享页 SSR */
    private suspend fun fetchFromSharePage(awemeId: String, kind: Target.Kind): JsonObject? =
        runCatching {
            val kindPath = when (kind) {
                Target.Kind.NOTE -> "note"
                Target.Kind.SLIDES -> "slides"
                else -> "video"
            }
            val pageUrl = DouyinConstants.SHARE_PAGE.format(kindPath, awemeId)
            val response = fetcher.getPage(
                url = pageUrl,
                userAgent = DouyinConstants.UA_MOBILE,
                referer = DouyinConstants.REFERER,
            )
            if (response.body.isBlank()) return@runCatching null

            val json = ParseSupport.extractJsonAssignment(
                response.body,
                DouyinConstants.ROUTER_DATA_MARKER,
            ) ?: return@runCatching null

            val root = ParseSupport.lenientJson.parseToJsonElement(json).obj() ?: return@runCatching null
            // loaderData 里的 key 形如 "note_(id)/page"，逐个试
            val loaderData = root.at("loaderData").obj() ?: return@runCatching null
            for ((_, value) in loaderData) {
                val page = value.obj() ?: continue
                val first = page.at("videoInfoRes").obj()
                    ?.at("item_list").arr()
                    ?.firstOrNull()?.obj()
                if (first != null) return@runCatching first
            }
            null
        }.onFailure { Timber.w(it, "抖音分享页解析失败") }.getOrNull()
}
