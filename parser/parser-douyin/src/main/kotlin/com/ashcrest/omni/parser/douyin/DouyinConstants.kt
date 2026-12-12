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

    // ------------------------------------------------------------------ 接口

    /** 分享页（兜底）：拿 `window._ROUTER_DATA` */
    const val SHARE_PAGE = "https://www.douyin.com/share/%s/%s/"
    const val SHARE_PAGE_IES = "https://www.iesdouyin.com/share/%s/%s/"

    /** 图集老接口，返回 `aweme_details` 数组 */
    const val SLIDES_API =
        "https://www.iesdouyin.com/web/api/v2/aweme/slidesinfo/?aweme_ids=%5B%s%5D&request_source=200"

    /**
     * 单作品详情接口（免签名免 Cookie）。
     *
     * **这是当前唯一稳定可用的通道**：2026-12 实测，抖音已把作品数据
     * 从分享页的 SSR 里摘掉（`_ROUTER_DATA` 只剩页面元信息，
     * `_SSR_DATA` 是 `{"data":{}}`），slidesinfo 对图文返回
     * `aweme_details: null` + `filter_list[].reason: 8`。
     * 只有这个接口还能返回完整的 `aweme_detail`（图文/视频/实况图都有）。
     */
    const val DETAIL_API =
        "https://api.amemv.com/aweme/v1/aweme/detail/?aweme_id=%s&aid=6383&device_platform=web&version_code=190500&version_name=19.5.0"

    /** 原画直链端点：需要先拿 vid，再跟随最多 3 跳 302 */
    const val ORIGINAL_PLAY_API =
        "https://aweme.snssdk.com/aweme/v1/play/?video_id=%s&ratio=default&line=0"

    // ------------------------------------------------------------------ 正则

    /** 作品 ID 三条兜底，**顺序敏感**：先精确路径，再查询参数，最后裸数字 */
    val ID_PATTERNS = listOf(
        Regex("""/(?:video|note|slides|share/slides)/(\d{16,20})"""),
        Regex("""(?:modal_id|aweme_id|vid)=(\d{16,20})"""),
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

    /** 原画端点最多跟 3 跳 302 */
    const val MAX_PLAY_REDIRECTS = 3

    /** Live Photo 批量提纯的并发上限 */
    const val LIVE_BATCH_LIMIT = 30
}
