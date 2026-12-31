package com.ashcrest.omni.parser.douyin

/**
 * 抖音解析所需的全部硬编码常量。
 *
 * 平台改版时**优先只改这个文件**。每一条都标注了来源与用途。
 */
internal object DouyinConstants {

    // ------------------------------------------------------------------ 域名

    /** 能识别的域名（含短链与 CDN 直链） */
    val HOSTS = listOf(
        "douyin.com",
        "iesdouyin.com",
        "amemv.com",
        // 媒体 CDN 直链：用户从下载页「复制下载链接」拿到的就是这些
        "douyinvod.com",
        "douyinpic.com",
        "douyinstatic.com",
        "snssdk.com",
        "byteimg.com",
    )

    /** 短链展开时要落到这些域名才算完成 */
    val STOP_HOSTS = setOf(
        "www.douyin.com",
        "douyin.com",
        "www.iesdouyin.com",
        "iesdouyin.com",
    )

    /**
     * 视频直链所在的候选字段，**顺序即优先级**。
     *
     * 2024 之后新作品常见只给 `play_addr_h264` / `play_addr_265`（HEVC）；
     * 老作品才是裸 `play_addr`。`bytevc1` 是抖音对 HEVC 的另一种叫法。
     */
    val PLAY_ADDR_KEYS = listOf(
        "play_addr",
        "playAddr",
        "play_addr_h264",
        "playAddrH264",
        "play_addr_265",
        "playAddrH265",
        "play_addr_bytevc1",
        "playAddrBytevc1",
    )

    // ------------------------------------------------------------------ 接口

    /** 分享页（兜底）：拿 `window._ROUTER_DATA` */
    const val SHARE_PAGE = "https://www.douyin.com/share/%s/%s/"

    /** 图集老接口，返回 `aweme_details` 数组 */
    const val SLIDES_API =
        "https://www.iesdouyin.com/web/api/v2/aweme/slidesinfo/?aweme_ids=%5B%s%5D&request_source=200"

    /**
     * 单作品详情接口（免签名免 Cookie）。
     *
     * **2026-12 实测：该通道已被签名校验拦住。**
     * 用有效作品 ID（如 6792858421352729859）请求，返回：
     * `{"status_code":3004008,"extra":{...}}`，正文 176 字节，没有 `aweme_detail`；
     * 而**非法** ID 返回 `status_code: 0` + `filter_detail.filter_reason: "core_dep"`。
     * 换 `device_platform=android/webapp` 则直接返回空正文。
     *
     * 保留这个常量是因为：一旦平台放开（历史上放开过多次），
     * 它就是唯一能一次拿到图文/视频/实况全量数据的通道。
     */
    const val DETAIL_API =
        "https://api.amemv.com/aweme/v1/aweme/detail/?aweme_id=%s&aid=6383&device_platform=web&version_code=190500&version_name=19.5.0"

    /**
     * iteminfo 老接口，返回 `item_list`。
     *
     * 2026-12 实测：HTTP 200，但**正文 0 字节**，接口已下线。
     * 留作策略链里最便宜的一档（一次 GET，成功就直接拿到完整节点）。
     */
    const val ITEM_INFO_API =
        "https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/?item_ids=%s"

    /** 原画直链端点：需要先拿 vid，再跟随最多 3 跳 302 */
    const val ORIGINAL_PLAY_API =
        "https://aweme.snssdk.com/aweme/v1/play/?video_id=%s&ratio=default&line=0"

    // ------------------------------------------------------------------ WebView 兜底

    /**
     * 视频作品页（WebView 兜底捕获时加载）。
     *
     * 用 `www.douyin.com/video/{id}` 而不是分享页 `/share/video/{id}/`：
     * 分享页现在只剩 itemId（SSR 已空），而作品页会真正把播放器与数据加载起来。
     * 这个地址是同类实现常用的公共接口。
     */
    const val WATCH_PAGE = "https://www.douyin.com/video/%s"

    /** 图文作品页 */
    const val NOTE_PAGE = "https://www.douyin.com/note/%s"

    /**
     * 捕获期间允许 WebView 导航的域名（含子域）。
     *
     * 必须限制：抖音页面会往 App 深链（`snssdk1128://`）、下载页、广告页跳，
     * 一旦跳走就再也拿不到目标数据，白白耗掉超时预算。
     */
    val CAPTURE_PAGE_HOSTS = setOf("douyin.com", "iesdouyin.com")

    /**
     * 需要顺带截获正文的同源接口路径前缀。
     *
     * 站点自己发起的 `/aweme/v1/...` 请求带着 `a_bogus` 等签名，
     * 用页面 Cookie 原样重放一次就能拿到完整正文 —— 这是本方案最可靠的一路数据，
     * 也是纯 HTTP 路径拿不到的东西。
     */
    val CAPTURE_INTERCEPT_PATHS = listOf("/aweme/v1/")

    /** WebView 捕获用的 UA（移动端；换桌面 UA 是失败时的第一个排查点） */
    val CAPTURE_UA: String
        get() = com.ashcrest.omni.core.network.PlatformHeaders.ANDROID_UA

    // ------------------------------------------------------------------ 正则

    /**
     * 作品 ID 三条兜底，**顺序敏感**：先精确路径，再查询参数，最后裸数字。
     *
     * `/share/forward/{id}/` 是 2026-12 实测的短链落点（`v.douyin.com/xxx`
     * → 302 → `www.douyin.com/share/forward/{id}/?...`），必须靠第一条精确命中；
     * 否则会落到裸数字那条，被 `?timestamp=1581585608` 之类的参数抢先误命中。
     */
    val ID_PATTERNS = listOf(
        Regex("""/(?:video|note|slides|share/slides|share/forward|share/video|share/note)/(\d{16,20})"""),
        Regex("""(?:modal_id|aweme_id|vid|item_ids)=(\d{16,20})"""),
        Regex("""\b(\d{16,20})\b"""),
    )

    /** 合法 aweme_id：不以 0 开头的 16~20 位数字 */
    val VALID_ID = Regex("""^[1-9]\d{15,19}$""")

    /** 分享页里的路由数据标记 */
    const val ROUTER_DATA_MARKER = "window._ROUTER_DATA"

    // ------------------------------------------------------------------ 去水印

    /** 视频地址转无水印的中间态标记 */
    const val WATERMARK_MARKER = "/playwm/"

    /** 图片水印标记 */
    const val IMAGE_WATERMARK_MARKER = "dy-water"

    /** 提档参数 */
    const val UPSCALE_RATIO = "1080p"

    // ------------------------------------------------------------------ 请求头

    val UA_MOBILE: String
        get() = com.ashcrest.omni.core.network.PlatformHeaders.IOS_UA

    val UA_MOBILE_ANDROID: String
        get() = com.ashcrest.omni.core.network.PlatformHeaders.ANDROID_UA

    val REFERER: String
        get() = "https://www.douyin.com/"

    // ------------------------------------------------------------------ 数值

    /** 短链展开最大跳数 */
    const val MAX_REDIRECTS = 8

    /**
     * WebView 兜底捕获的总超时。
     *
     * 20 秒是「页面加载 + 站点自身接口 + 轮询探测」的预算：
     * 抖音首屏很重，给 10 秒以内几乎必然失败；再长用户会以为卡死。
     */
    const val CAPTURE_TIMEOUT_MS = 20_000L

}
