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
     * 作品定位结果。
     *
     * 原实现只返回 `JsonObject?`，失败原因全被吞成 null，
     * 上层只能给一句含糊的「可能是私密作品、已删除，或平台接口已变更」——
     * 用户无法判断该换网络、该去 App 里下、还是该等更新。
     * 现在把「为什么失败」一起带出去，文案才能分开写。
     */
    data class Outcome(
        val item: JsonObject?,
        val failure: Failure?,
    ) {
        enum class Failure {
            /** 平台要签名/登录（3004008、403、429 风控），本地 HTTP 拿不到数据 */
            NEED_LOGIN,

            /** 平台明确回了 filter_detail（作品被过滤：已删除 / 仅作者可见 / 审核中） */
            NOT_FOUND,

            /** 接口有响应但结构不对：平台改版 */
            STRUCTURE_CHANGED,

            /** 请求本身没发出去 / 超时：与「作品不存在」是两回事，不能误导用户 */
            NETWORK,
        }

        val isSuccess: Boolean get() = item != null
    }

    /**
     * 展开短链并提取作品 ID。
     *
     * ## 短链展开的关键约束
     *
     * 终止域判定**只对跳转落点生效**。抖音 App 分享按钮生成的全是
     * `v.douyin.com` 短链，而 `v.douyin.com` 是 `douyin.com` 的子域 ——
     * 若对起点判定终止，会一跳都不跟就返回短链，导致提取不到 ID。
     * （这条约束由 [HttpFetcher.followManual] 保证，本类不再自己判起点。）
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
     * ## 只认真正的短链 host
     *
     * 原实现把 `v26.` 开头的 host 也当短链（`host.startsWith("v26.")`）——
     * 那是 `v26-luna.douyinvod.com` 这类**媒体 CDN**，请求它只会换回一个
     * 302 到 206 分片地址，纯属浪费一次往返，还可能把直链改写坏。
     * 短链只有 `v.douyin.com` / `v.iesdouyin.com` 这两类。
     */
    suspend fun expandIfShortLink(url: String): String {
        val host = Urls.host(url) ?: return url
        val isShort = host in SHORT_HOSTS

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
     * ## 2026-12 实测的通道状态（每条都亲自打过）
     *
     * | 通道 | 结果 |
     * |---|---|
     * | `api.amemv.com/aweme/v1/aweme/detail/`（免签名） | 有效作品 ID 返回 `status_code: 3004008`（缺签名/风控），正文 176 字节 |
     * | 同上，非法 ID | `status_code: 0` + `filter_detail.filter_reason: core_dep` |
     * | `iesdouyin.com/.../iteminfo/` | HTTP 200 但**正文为空**（接口已下线） |
     * | `iesdouyin.com/.../slidesinfo/` | `aweme_details: null` + `filter_list[].reason: 8` |
     * | `www.douyin.com/share/video/{id}/` SSR | `_ROUTER_DATA` 只剩页面元信息（`itemId`/`abParams`），没有作品数据 |
     * | `www.douyin.com/aweme/v1/web/aweme/detail/` | HTTP 403（需要 a_bogus 签名） |
     *
     * 结论：**免签名的 HTTP 通道目前全部关闭**。要真正恢复抖音解析，
     * 必须在 WebView 里用页面同源 Cookie 发请求（参考 OmniDownloader 的
     * `DouyinVideoBrowser`），或在 Kotlin 里实现 a_bogus 签名 —— 两件事都
     * 超出「platform 模块只做 识别→请求→映射」的职责边界，需要另立任务。
     *
     * 所以这里的策略链保留为「一旦某条通道恢复就能直接用」，
     * 同时把失败原因一层层记下来，让上层能给出准确的文案。
     */
    suspend fun locateItem(target: Target): Outcome {
        val failures = ArrayList<Outcome.Failure>(4)

        // 策略 1（主）：App 详情接口
        probeDetailApi(target.id)?.let { probe ->
            probe.item?.let { return Outcome(it, null) }
            probe.failure?.let(failures::add)
        }

        // 策略 2：iteminfo 老接口（已下线，保留是因为它一旦恢复就是最省事的通道）
        fetchFromItemInfoApi(target.id)?.let { return Outcome(it, null) }

        // 策略 3：slidesinfo（图集专用老接口）
        if (target.kind != Target.Kind.VIDEO) {
            val slides = fetchFromSlidesApi(target.id)
            slides.item?.let { return Outcome(it, null) }
            slides.failure?.let(failures::add)
        }

        // 策略 4：分享页 SSR（兜底，平台以后可能恢复）
        fetchFromSharePage(target.id, target.kind)?.let { return Outcome(it, null) }

        // 全部失败：按「最能解释现状」的顺序挑一个原因
        val failure = when {
            failures.contains(Outcome.Failure.NEED_LOGIN) -> Outcome.Failure.NEED_LOGIN
            failures.contains(Outcome.Failure.NOT_FOUND) -> Outcome.Failure.NOT_FOUND
            failures.contains(Outcome.Failure.NETWORK) -> Outcome.Failure.NETWORK
            else -> Outcome.Failure.STRUCTURE_CHANGED
        }
        return Outcome(null, failure)
    }

    /** 一次探测的结果：要么拿到节点，要么说明为什么拿不到 */
    private data class Probe(val item: JsonObject?, val failure: Outcome.Failure?)

    /**
     * 策略 1：App 详情接口。
     *
     * 原实现只看 `status_code != 0` 就放弃，并且把 `filter_detail` 忽略掉，
     * 于是「需要签名」和「作品被删」两种完全不同的情况都退化成 null。
     */
    private suspend fun probeDetailApi(awemeId: String): Probe? {
        val response = try {
            fetcher.get(
                url = DouyinConstants.DETAIL_API.format(awemeId),
                userAgent = DouyinConstants.UA_MOBILE_ANDROID,
                referer = DouyinConstants.REFERER,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // 连接失败/超时：这是网络问题，不能报成「作品已删除」
            Timber.w(e, "抖音详情接口网络失败")
            return Probe(null, Outcome.Failure.NETWORK)
        }

        // HTTP 层就能判定的风控/限流
        when (response.code) {
            401, 403 -> return Probe(null, Outcome.Failure.NEED_LOGIN)
            429 -> return Probe(null, Outcome.Failure.NEED_LOGIN)
        }
        if (response.body.isBlank()) {
            // 换 device_platform 时平台会直接回空体（实测），同样算「不给数据」
            return Probe(null, Outcome.Failure.NEED_LOGIN)
        }

        val root = runCatching {
            ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
        }.getOrNull() ?: return Probe(null, Outcome.Failure.STRUCTURE_CHANGED)

        val statusCode = root.long("status_code")
        if (statusCode != 0L) {
            Timber.w("抖音详情接口 status_code=%d", statusCode)
            return Probe(null, classifyStatusCode(statusCode))
        }

        extractDetail(root)?.let { return Probe(it, null) }

        // filter_detail 存在 ⇒ 平台主动过滤了这个作品
        root.at("filter_detail").obj()?.let { filter ->
            val reason = filter.str("filter_reason")
            Timber.w("抖音详情接口被过滤，filter_reason=%s", reason)
            return Probe(null, Outcome.Failure.NOT_FOUND)
        }
        return Probe(null, Outcome.Failure.STRUCTURE_CHANGED)
    }

    /**
     * 把详情接口的 status_code 翻译成失败类型。
     *
     * - `3004008`：2026-12 实测，**有效**作品 ID 在免签名请求下的固定返回，
     *   正文只有 `{"status_code":3004008,...}`。属于「平台要签名/风控」。
     * - `8` / `2154`：平台侧的「作品不可见」类错误码。
     */
    private fun classifyStatusCode(code: Long): Outcome.Failure = when (code) {
        STATUS_NEED_SIGN, STATUS_RISK_CONTROL -> Outcome.Failure.NEED_LOGIN
        STATUS_ITEM_INVISIBLE -> Outcome.Failure.NOT_FOUND
        else -> Outcome.Failure.STRUCTURE_CHANGED
    }

    /** 从详情响应里取 `aweme_detail` */
    private fun extractDetail(root: JsonObject?): JsonObject? {
        if (root == null) return null
        root.at("aweme_detail").obj()?.let { return it }
        // 少数情况下包在 data 里
        root.at("data").obj()?.at("aweme_detail").obj()?.let { return it }
        return null
    }

    /**
     * 策略 2：iteminfo 老接口，返回 `item_list`。
     *
     * 2026-12 实测该接口返回 200 空正文，保留它只是因为它一旦恢复
     * 就是最短路径（一次请求直接拿到完整作品节点）。
     */
    private suspend fun fetchFromItemInfoApi(awemeId: String): JsonObject? = runCatching {
        val response = fetcher.get(
            url = DouyinConstants.ITEM_INFO_API.format(awemeId),
            userAgent = DouyinConstants.UA_MOBILE,
            referer = DouyinConstants.REFERER,
        )
        if (response.body.isBlank()) return@runCatching null
        val root = ParseSupport.lenientJson.parseToJsonElement(response.body).obj() ?: return@runCatching null
        root.at("item_list").arr().firstOrNull()?.obj()
    }.onFailure { Timber.w(it, "抖音 iteminfo 失败") }.getOrNull()

    /** 策略 3：slidesinfo */
    private suspend fun fetchFromSlidesApi(awemeId: String): Probe = runCatching {
        val response = fetcher.get(
            url = DouyinConstants.SLIDES_API.format(awemeId),
            userAgent = DouyinConstants.UA_MOBILE,
            referer = DouyinConstants.REFERER,
        )
        if (response.body.isBlank()) return@runCatching Probe(null, Outcome.Failure.NEED_LOGIN)
        val root = ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
            ?: return@runCatching Probe(null, Outcome.Failure.STRUCTURE_CHANGED)

        // aweme_details 可能是对象也可能是数组，两种都兼容
        root.at("aweme_details").obj()?.let { return@runCatching Probe(it, null) }
        root.at("aweme_details").arr().firstOrNull()?.obj()?.let { return@runCatching Probe(it, null) }

        // filter_list[].reason = 8 表示平台过滤了这个作品
        val filtered = root.at("filter_list").arr().any { it.obj() != null }
        Probe(null, if (filtered) Outcome.Failure.NOT_FOUND else Outcome.Failure.STRUCTURE_CHANGED)
    }.onFailure { Timber.w(it, "抖音 slidesinfo 失败") }.getOrNull()
        ?: Probe(null, Outcome.Failure.STRUCTURE_CHANGED)

    /** 策略 4：分享页 SSR */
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

            // 2026-12 实测：分享页已经不再 SSR 作品数据，这里只是「平台哪天恢复了」的兜底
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
                    .firstOrNull()?.obj()
                if (first != null) return@runCatching first
            }
            null
        }.onFailure { Timber.w(it, "抖音分享页解析失败") }.getOrNull()

    private companion object {
        /** 真正的短链 host（媒体 CDN 不在此列） */
        val SHORT_HOSTS = setOf("v.douyin.com", "v.iesdouyin.com", "v.amemv.com")

        /** 免签名请求下「要签名/被风控」的状态码 */
        const val STATUS_NEED_SIGN = 3004008L

        /** 风控类状态码 */
        const val STATUS_RISK_CONTROL = 2154L

        /** 作品不可见类状态码 */
        const val STATUS_ITEM_INVISIBLE = 8L
    }
}
