package com.ashcrest.omni.core.network

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 全局 HTTP 客户端矩阵。
 *
 * ## 为什么是「矩阵」而不是一个 client
 *
 * 三类请求的超时需求完全不同：
 *
 * | 客户端 | 读超时 | 用途 |
 * |---|---|---|
 * | [api] | 15s | 解析接口：必须快速失败，用户等着结果 |
 * | [page] | 20s | 抓 HTML：稍慢但要跟跳短链 |
 * | [transfer] | 60s | 下载：CDN 慢时读超时短了会误判失败 |
 * | [probe] | 8s | HEAD/Range 探测：只为拿大小与类型 |
 *
 * 混用一个 client 的结果要么解析慢得像卡死，要么下载频繁超时重试。
 *
 * ## 硬性约定
 *
 * **任何模块都不得自己 `OkHttpClient.Builder()`**，一律从这里注入。
 * 否则 CookieJar、连接池、DNS 缓存会各成一套，短链跟跳拿不到会话。
 */
@Singleton
class HttpClients @Inject constructor(
    private val cookieJar: PlatformCookieJar,
) {
    private val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** 解析接口用：读超时短，快速失败 */
    val api: OkHttpClient by lazy {
        base.newBuilder()
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** 抓网页 HTML 用：允许跟跳链与稍慢的响应 */
    val page: OkHttpClient by lazy {
        base.newBuilder()
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    /** 下载用：读超时长，且**不设 callTimeout**（大文件必然超过任何总时长） */
    val transfer: OkHttpClient by lazy {
        base.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    /** 探测用：HEAD / Range 试探大小与类型 */
    val probe: OkHttpClient by lazy {
        base.newBuilder()
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 短链展开专用：**必须关闭自动跟跳**。
     *
     * 手动跟跳才能拿到每一跳的 Location 与 Set-Cookie，
     * 也才能在「落点」而非「起点」上判定终止域
     * （见 `ShortLinkSpec` 的注释：这是 Arca 的线上故障根因）。
     */
    val noRedirect: OkHttpClient by lazy {
        base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
