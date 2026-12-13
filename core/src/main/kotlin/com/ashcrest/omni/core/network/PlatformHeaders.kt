package com.ashcrest.omni.core.network

/**
 * 各平台的请求头基线。
 *
 * ## 为什么必须逐平台配置
 *
 * 这些平台的 CDN 有防盗链：Referer 不对直接 403，
 * UA 不对会返回桌面版 HTML（结构完全不同）或直接空响应。
 * 所以「统一一个 UA」是行不通的，必须按平台给。
 *
 * 数据来自参考项目实测（Mori / OmniDownloader / PipePipe / Sealplus /
 * short-video-parser），以及 Arca 的真机验证。
 */
object PlatformHeaders {

    /** Android 手机 UA，国内平台通用 */
    const val ANDROID_UA =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro Build/BP1A.250305.019) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"

    /** 桌面 UA，海外平台网页端需要 */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    /** iPhone UA，抖音/小红书某些接口只对移动端返回完整数据 */
    const val IOS_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1"

    /**
     * 取某平台解析请求用的 UA。
     *
     * 注意：这里的 [platformKey] 用 `Platform.key` 的字符串形式，
     * 避免 core:network 反向依赖 core:common 的枚举（虽然它确实依赖）。
     */
    fun userAgent(platformKey: String): String = when (platformKey) {
        "douyin", "kuaishou", "xiaohongshu", "toutiao", "pipixia", "pipigaoxiao",
        "zuiyou", "doubao", "jimeng", "weibo",
        -> ANDROID_UA

        "bilibili" -> ANDROID_UA
        "netease" -> DESKTOP_UA
        "youtube", "x", "instagram" -> DESKTOP_UA
        else -> ANDROID_UA
    }

    /**
     * 取某平台请求所需的 Referer。
     *
     * 空串表示「不需要 / 由调用方决定」。
     */
    fun referer(platformKey: String): String = when (platformKey) {
        "douyin" -> "https://www.douyin.com/"
        "kuaishou" -> "https://www.kuaishou.com/"
        "bilibili" -> "https://www.bilibili.com/"
        "xiaohongshu" -> "https://www.xiaohongshu.com/"
        "weibo" -> "https://weibo.com/"
        "netease" -> "https://music.163.com/"
        "toutiao" -> "https://www.toutiao.com/"
        "pipixia" -> "https://h5.pipix.com/"
        "pipigaoxiao" -> "https://www.ippzone.com/"
        "zuiyou" -> "https://www.izuiyou.com/"
        "doubao" -> "https://www.doubao.com/"
        "jimeng" -> "https://jimeng.jianying.com/"
        "youtube" -> "https://www.youtube.com/"
        "x" -> "https://x.com/"
        "instagram" -> "https://www.instagram.com/"
        else -> ""
    }
}
