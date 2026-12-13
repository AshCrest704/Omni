package com.ashcrest.omni.core.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 统一的请求/响应封装。
 *
 * ## 为什么不用 Retrofit
 *
 * 各平台端点返回结构极不稳定，需要大量容错与多路径回退。
 * 直接用 `Response` + `JsonElement` 手动取路径更可控，
 * 也能省掉 Retrofit 与 converter 约 400 KB。
 */
data class HttpResponse(
    val code: Int,
    val headers: Map<String, String>,
    val body: String,
    /** 跟随重定向后的最终 URL —— 短链展开的最省事实现 */
    val finalUrl: String,
) {
    val isSuccessful: Boolean get() = code in 200..299

    /** 大小写不敏感读 header（不同 CDN 的 `Content-Length` / `content-length` 不一致） */
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    fun requireSuccess(): HttpResponse {
        if (!isSuccessful) throw HttpException(code, "HTTP $code")
        return this
    }
}

class HttpException(val code: Int, message: String) : IOException(message)

/**
 * 统一请求构造与执行。
 *
 * 所有网络 IO 都走 [suspendCancellableCoroutine] 包装的 OkHttp 异步调用：
 * 协程取消时同步 `call.cancel()`，避免「协程已取消但连接还在下载」的泄漏。
 *
 * 客户端矩阵（超时差异）见 [HttpClients]。
 */
@Singleton
class HttpFetcher @Inject constructor(
    private val clients: HttpClients,
) {

    suspend fun get(
        url: String,
        userAgent: String = "",
        referer: String = "",
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val builder = Request.Builder().url(url)
        if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
        if (referer.isNotBlank()) builder.header("Referer", referer)
        builder.header("Accept", "application/json, text/plain, */*")
        builder.header("Accept-Language", "zh-CN,zh;q=0.9")
        headers.forEach { (k, v) -> builder.header(k, v) }
        return execute(clients.api, builder.build())
    }

    /** 抓网页 HTML：读超时更长，走 [HttpClients.page] */
    suspend fun getPage(
        url: String,
        userAgent: String = "",
        referer: String = "",
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val builder = Request.Builder().url(url)
        if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
        if (referer.isNotBlank()) builder.header("Referer", referer)
        builder.header(
            "Accept",
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        )
        builder.header("Accept-Language", "zh-CN,zh;q=0.9")
        headers.forEach { (k, v) -> builder.header(k, v) }
        return execute(clients.page, builder.build())
    }

    /**
     * HEAD 请求：只取响应头，不下载正文。
     *
     * 用于探测文件大小 —— 为一个 `Content-Length` 把几十 MB 的视频完整拉一遍
     * 是不可接受的浪费。部分 CDN 不支持 HEAD 时返回 405，
     * 调用方应退回 `Range: bytes=0-0` 的方式。
     */
    suspend fun head(
        url: String,
        userAgent: String = "",
        referer: String = "",
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val builder = Request.Builder().url(url).head()
        if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
        if (referer.isNotBlank()) builder.header("Referer", referer)
        builder.header("Accept-Encoding", "identity")
        headers.forEach { (k, v) -> builder.header(k, v) }
        return execute(clients.probe, builder.build())
    }

    suspend fun postJson(
        url: String,
        body: String,
        userAgent: String = "",
        referer: String = "",
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
        if (referer.isNotBlank()) builder.header("Referer", referer)
        builder.header("Accept", "application/json, text/plain, */*")
        headers.forEach { (k, v) -> builder.header(k, v) }
        return execute(clients.api, builder.build())
    }

    suspend fun postForm(
        url: String,
        form: Map<String, String>,
        userAgent: String = "",
        referer: String = "",
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val encoded = form.entries.joinToString("&") { (k, v) ->
            "${urlEncode(k)}=${urlEncode(v)}"
        }
        val body = encoded.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType())
        val builder = Request.Builder().url(url).post(body)
        if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
        if (referer.isNotBlank()) builder.header("Referer", referer)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return execute(clients.api, builder.build())
    }

    /**
     * 单跳重定向：读 `Location` 并解析相对路径。
     * 用于短链展开（`t.cn` / `b23.tv` / `v.kuaishou.com` / `163cn.tv` 等）。
     */
    suspend fun location(url: String, userAgent: String = ""): String? {
        val builder = Request.Builder().url(url).get()
        if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
        val response = execute(clients.noRedirect, builder.build())
        if (response.code !in 300..399) return null
        val loc = response.header("Location") ?: return null
        return runCatching { url.toHttpUrlOrNull()?.resolve(loc)?.toString() }.getOrNull() ?: loc
    }

    /**
     * 多跳展开，直到命中 [stopHosts] 之一或超过 [maxRedirects]。
     *
     * ## **[stopHosts] 只对「跳转之后落到的地址」生效，起点本身不参与判定。**
     *
     * 这是线上真实故障的修复：抖音分享短链 `v.douyin.com/xxx` 是 `douyin.com` 的子域，
     * 而抖音的终止域里就有 `douyin.com`。若在循环开头就对「当前地址」做判定，
     * 起点自己就命中了终止域，一跳都没跟就把短链原样返回，
     * 下游拿不到作品 ID，表现为 `[400] 无法从链接中提取作品 ID`。
     * 而 App 分享按钮生成的全是这种短链，等于整个平台不可用。
     *
     * 同域跳转（`a.x.com/1 → a.x.com/2`）是合法的，不做拦截；
     * 真正的自环由 [location] 的 `next == current` 兜住，超量由 [maxRedirects] 兜住。
     */
    suspend fun followManual(
        url: String,
        userAgent: String = "",
        maxRedirects: Int = 6,
        stopHosts: Set<String> = emptySet(),
    ): String {
        var current = url
        repeat(maxRedirects) {
            val next = location(current, userAgent) ?: return current
            if (next == current) return current
            val host = runCatching { next.toHttpUrlOrNull()?.host }.getOrNull()
            // 只对跳转落点判终止；起点（第 0 跳之前）绝不判
            if (shouldStopAfterHop(host, stopHosts)) return next
            current = next
        }
        return current
    }

    /** 自动跟随重定向，一次请求拿最终 URL */
    suspend fun effectiveUrl(url: String, userAgent: String = ""): String {
        val builder = Request.Builder().url(url).get()
        if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
        val response = execute(clients.page, builder.build())
        return response.finalUrl.ifBlank { url }
    }

    private suspend fun execute(client: OkHttpClient, request: Request): HttpResponse =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isCancelled) return
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { res ->
                            val body = runCatching { res.body.string() }.getOrDefault("")
                            val headers = buildMap {
                                for (i in 0 until res.headers.size) {
                                    put(res.headers.name(i), res.headers.value(i))
                                }
                            }
                            HttpResponse(
                                code = res.code,
                                headers = headers,
                                body = body,
                                finalUrl = res.request.url.toString(),
                            )
                        }
                    }
                    if (continuation.isCancelled) return
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }

    private fun urlEncode(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8")

    companion object {
        /**
         * 判断 [host] 是否属于 [stopHosts] 中的某个域。
         *
         * 规则：完全相等，或者是其子域（`www.douyin.com` 属于 `douyin.com`）。
         * **按标签比较而不是字符串后缀**，所以 `evil-douyin.com` 不属于 `douyin.com`。
         */
        fun isStopHost(host: String, stopHosts: Set<String>): Boolean {
            if (stopHosts.isEmpty()) return false
            val target = host.lowercase().trimEnd('.')
            val labels = target.split('.')
            return stopHosts.any { raw ->
                val stop = raw.lowercase().trimEnd('.')
                if (stop.isEmpty()) return@any false
                val stopLabels = stop.split('.')
                if (stopLabels.size > labels.size) return@any false
                // 取 target 的末尾若干个标签，与 stop 逐个比较
                labels.subList(labels.size - stopLabels.size, labels.size) == stopLabels
            }
        }

        /** 跟完一跳之后是否该停。抽成纯函数以便单测直接喂真实域名。 */
        fun shouldStopAfterHop(landedHost: String?, stopHosts: Set<String>): Boolean =
            landedHost != null && isStopHost(landedHost, stopHosts)
    }
}
