package com.ashcrest.omni.core.downloader.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.ashcrest.omni.core.network.HttpClients
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * 「不可见 WebView + 脚本注入」捕获器。
 *
 * ## 它解决什么问题
 *
 * 有些平台（抖音是典型）已经把免签名 HTTP 接口全部关掉：纯 OkHttp 拿到的
 * 要么是空正文、要么是 403。唯一还行的路是**让页面自己去拿数据**——
 * 页面带着自己的 Cookie、自己的签名请求接口，我们只负责把它请求回来的东西读走。
 *
 * ## 硬性约束（全部来自真实故障，不可简化）
 *
 * 1. **WebView 只在主线程创建/销毁**。用主线程 [Handler] 构造了一个
 *    [CoroutineDispatcher]，不走 `Dispatchers.Main`（core 模块不额外依赖
 *    coroutines-android，也让「哪个线程」这件事显式可查）。
 * 2. **必须用 applicationContext 构造**。用 Activity 会泄漏，且解析是长任务，
 *    用户随时会退出页面。
 * 3. **不可见，但一定要有尺寸**。未附着窗口的 WebView 里如果 viewport 是 0×0，
 *    页面所有元素的 `getBoundingClientRect()` 都是 0，DOM 兜底（`<video>`）必然失败。
 *    所以创建后立刻 `measure` + `layout` 出真实尺寸。
 * 4. **绝不静默弹任何东西**。JS 弹窗、权限请求、文件选择、多窗口全部拒绝，
 *    也不创建任何悬浮窗 / 覆盖层 —— 用户最多只会看到调用方发布的进度文案。
 * 5. **超时与取消都要立刻 `destroy()`**。解析被用户取消时不能留下后台页面继续跑。
 * 6. **导航受控**。只允许留在平台自己的域名下；一旦页面往 App 深链 / 下载页跳，
 *    立即拦下，否则超时预算会被白白耗光。
 */
@Singleton
class WebViewScriptRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clients: HttpClients,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainDispatcher = HandlerDispatcher(mainHandler)

    /** 同一时刻只让一个捕获页面活着：多个 WebView 并发抢 CPU 会让两边都超时 */
    private val gate = Mutex()

    /** 截获接口响应用的后台线程（`shouldInterceptRequest` 在 WebView 的网络线程上回调，不能阻塞它） */
    private val interceptExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "omni-webview-intercept").apply { isDaemon = true }
    }

    /**
     * 执行一次页面捕获。
     *
     * @return [WebScriptOutcome.Value] 脚本已给出结论；
     *         [WebScriptOutcome.Timeout] 等满预算；
     *         [WebScriptOutcome.Unavailable] WebView 不可用或页面加载失败。
     */
    suspend fun run(request: WebScriptRequest): WebScriptOutcome {
        if (request.url.isBlank() || request.probeScript.isBlank()) {
            return WebScriptOutcome.Unavailable("捕获参数不完整")
        }
        val budget = request.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        // 超时后要被取消的内层协程拿不到返回值，所以结果载体放在外层
        val lastPayload = AtomicReference<String?>(null)
        val intercepted = CopyOnWriteArrayList<String>()

        val outcome = withTimeoutOrNull(budget) {
            // 排队等待也计入总预算：并发解析时后到的请求不能无限等下去
            gate.withLock { capture(request, lastPayload, intercepted) }
        }
        return outcome ?: WebScriptOutcome.Timeout(lastPayload.get(), intercepted.toList())
    }

    // ------------------------------------------------------------------ 主流程

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun capture(
        request: WebScriptRequest,
        lastPayload: AtomicReference<String?>,
        intercepted: CopyOnWriteArrayList<String>,
    ): WebScriptOutcome = withContext(mainDispatcher) {
        val web = try {
            createWebView(request)
        } catch (e: Throwable) {
            Timber.w(e, "无法创建捕获用 WebView")
            return@withContext WebScriptOutcome.Unavailable(
                "无法创建 WebView：${e.message ?: e.javaClass.simpleName}",
            )
        }

        val recorder = InterceptRecorder(request, clients, interceptExecutor, intercepted)
        val started = SystemClock.elapsedRealtime()
        var pageFinished = false
        var networkFailed = false
        var destroyed = false

        fun destroy() {
            if (destroyed) return
            destroyed = true
            // WebView 只能在主线程销毁。协程被取消时 finally 可能落在调用方线程上，
            // 所以这里再兜一次 —— 跨线程 destroy() 是必崩的，且崩因极难定位。
            if (Looper.myLooper() != Looper.getMainLooper()) {
                mainHandler.post { destroyOnMain(web) }
                return
            }
            destroyOnMain(web)
        }

        if (request.progressText.isNotBlank()) WebCaptureProgress.publish(request.progressText)
        try {
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    pageFinished = true
                }

                override fun onReceivedError(
                    view: WebView?,
                    req: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    if (req?.isForMainFrame == true) networkFailed = true
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    req: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    val code = errorResponse?.statusCode ?: 0
                    if (req?.isForMainFrame == true && code >= 400) networkFailed = true
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    req: WebResourceRequest?,
                ): Boolean {
                    val next = req?.url?.toString().orEmpty()
                    if (next.isBlank()) return false
                    return !isAllowedNavigation(next, req?.url?.host.orEmpty(), request.allowedHosts)
                }

                /**
                 * 一律返回 null（放行，由 WebView 自己请求）：我们只**旁听** URL，
                 * 再用页面 Cookie 后台重放一次拿正文，绝不改写页面拿到的响应 ——
                 * 返回自定义响应会让站点的校验逻辑出问题。
                 */
                override fun shouldInterceptRequest(
                    view: WebView?,
                    req: WebResourceRequest?,
                ): WebResourceResponse? {
                    if (req != null) recorder.maybeCapture(req)
                    return null
                }
            }

            val headers = if (request.referer.isNotBlank()) mapOf("Referer" to request.referer) else emptyMap()
            if (headers.isEmpty()) web.loadUrl(request.url) else web.loadUrl(request.url, headers)

            var outcome: WebScriptOutcome? = null
            while (outcome == null) {
                currentCoroutineContext().ensureActive()
                val elapsed = SystemClock.elapsedRealtime() - started

                // 主文档明确加载失败：不必再等满预算
                if (!pageFinished && networkFailed && elapsed > NETWORK_FAILURE_GRACE_MS) {
                    outcome = WebScriptOutcome.Unavailable("页面加载失败（网络错误），无法完成捕获")
                    break
                }

                // 页面完成，或已经等了一会儿（部分站点的 onPageFinished 晚于数据可用）：开始探测
                if (pageFinished || elapsed > PROBE_BEFORE_FINISH_MS) {
                    val raw = evaluate(web, request.probeScript)
                    if (raw != null) {
                        lastPayload.set(raw)
                        val verdict = WebCapturePolicy.verdictOf(raw)
                        // ok=true 立即成功；terminal=true 表示「再等也不会有」
                        if (verdict != null && verdict.isConclusive) {
                            outcome = WebScriptOutcome.Value(raw, intercepted.toList())
                            break
                        }
                    }
                }
                delay(request.pollIntervalMs.coerceIn(MIN_POLL_MS, MAX_POLL_MS))
            }
            outcome ?: WebScriptOutcome.Unavailable("捕获流程异常结束")
        } finally {
            destroy()
            if (request.progressText.isNotBlank()) WebCaptureProgress.publish(null)
        }
    }

    /**
     * 真正销毁 WebView（**必须在主线程**）。
     *
     * 每一步都独立容错：某一步失败（如 WebView 已被系统回收）不能拦住后续清理，
     * 否则会漏掉 `destroy()` 本身，留下一个永远不退出的渲染进程。
     */
    private fun destroyOnMain(web: WebView) {
        runCatching { web.stopLoading() }.onFailure { Timber.v(it, "stopLoading 失败") }
        // 先断开回调再销毁，避免回调里访问已销毁的 WebView
        runCatching { web.webViewClient = WebViewClient() }
            .onFailure { Timber.v(it, "重置 WebViewClient 失败") }
        runCatching { web.webChromeClient = null }
            .onFailure { Timber.v(it, "重置 WebChromeClient 失败") }
        runCatching { web.removeAllViews() }.onFailure { Timber.v(it, "removeAllViews 失败") }
        runCatching { web.destroy() }.onFailure { Timber.v(it, "destroy 失败") }
    }

    // ------------------------------------------------------------------ WebView 构造

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(request: WebScriptRequest): WebView {
        val web = WebView(context)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // 抖音的播放器与登录态都依赖 localStorage/IndexedDB
            @Suppress("DEPRECATION")
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            // 不允许自动播放：后台静默加载绝不能突然出声（也避免占满解码器）
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
            cacheMode = WebSettings.LOAD_DEFAULT
            if (request.userAgent.isNotBlank()) userAgentString = request.userAgent
        }
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        runCatching { cookies.setAcceptThirdPartyCookies(web, false) }
            .onFailure { Timber.v(it, "设置第三方 Cookie 策略失败") }
        web.setBackgroundColor(Color.TRANSPARENT)
        web.webChromeClient = QuietChromeClient

        // 不可见 ≠ 不布局。见类注释第 3 条：viewport 为 0 会让 DOM 兜底彻底失效。
        web.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        web.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
        // 未附着窗口的 WebView 会被当成后台页面节流定时器；这两个调用让它按前台节奏跑
        runCatching { web.onResume() }.onFailure { Timber.v(it, "WebView onResume 失败") }
        runCatching { web.resumeTimers() }.onFailure { Timber.v(it, "WebView resumeTimers 失败") }
        return web
    }

    // ------------------------------------------------------------------ 脚本执行

    /** 在主线程执行一段 JS 并把返回值原文取回来（`null` 表示没有可用的返回值） */
    private suspend fun evaluate(web: WebView, code: String): String? =
        suspendCancellableCoroutine { continuation ->
            val settled = AtomicBoolean(false)
            try {
                web.evaluateJavascript(code) { raw ->
                    if (!settled.compareAndSet(false, true)) return@evaluateJavascript
                    if (continuation.isActive) {
                        continuation.resume(WebCapturePolicy.normalizeProbeValue(raw, MAX_PROBE_CHARS))
                    }
                }
            } catch (e: Throwable) {
                Timber.w(e, "evaluateJavascript 调用失败")
                if (settled.compareAndSet(false, true) && continuation.isActive) continuation.resume(null)
            }
        }

    // ------------------------------------------------------------------ 导航白名单

    private fun isAllowedNavigation(url: String, host: String, allowedHosts: Set<String>): Boolean =
        WebCapturePolicy.isAllowedNavigation(url, host, allowedHosts)

    /**
     * 静默的 WebChromeClient：捕获过程**不允许**任何用户可见行为。
     *
     * JS 弹窗必须显式 `cancel()`（只 return true 会让页面永久卡在弹窗上），
     * 权限请求一律拒绝，不实现文件选择器。
     */
    private object QuietChromeClient : WebChromeClient() {
        override fun onJsAlert(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult?,
        ): Boolean {
            result?.cancel()
            return true
        }

        override fun onJsConfirm(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult?,
        ): Boolean {
            result?.cancel()
            return true
        }

        override fun onJsPrompt(
            view: WebView?,
            url: String?,
            message: String?,
            defaultValue: String?,
            result: JsPromptResult?,
        ): Boolean {
            result?.cancel()
            return true
        }

        override fun onJsBeforeUnload(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult?,
        ): Boolean {
            result?.confirm()
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest?) {
            request?.deny()
        }
    }

    // ------------------------------------------------------------------ 网络旁听

    /**
     * 旁听站点自己发起的接口请求。
     *
     * 只做一件事：命中 [WebScriptRequest.interceptPathPrefixes] 的同源 GET 请求，
     * 在后台线程用**页面 Cookie + 站点自己的请求头**原样重放一次，把正文存下来。
     * 为什么不直接改响应：`shouldInterceptRequest` 里返回自定义响应会让站点
     * 的登录态/风控校验看到不一致的数据，风险远大于收益。
     */
    private class InterceptRecorder(
        private val request: WebScriptRequest,
        private val clients: HttpClients,
        private val executor: ExecutorService,
        private val sink: CopyOnWriteArrayList<String>,
    ) {
        private val attempted = ConcurrentHashMap.newKeySet<String>()
        private val running = AtomicInteger(0)

        fun maybeCapture(webRequest: WebResourceRequest) {
            if (request.interceptPathPrefixes.isEmpty()) return
            if (!webRequest.method.equals("GET", ignoreCase = true)) return
            val url = webRequest.url?.toString().orEmpty()
            if (url.isBlank()) return
            if (!WebCapturePolicy.shouldIntercept(url, request.interceptPathPrefixes)) return
            if (sink.size >= MAX_BODIES || running.get() >= MAX_CONCURRENT) return
            if (!attempted.add(url)) return
            running.incrementAndGet()
            val headers = runCatching { webRequest.requestHeaders.orEmpty() }.getOrDefault(emptyMap())
            try {
                executor.execute {
                    try {
                        fetch(url, headers)?.let { body ->
                            if (sink.size < MAX_BODIES) sink.add(body)
                        }
                    } catch (e: Throwable) {
                        Timber.v(e, "抖音接口旁听失败：%s", url.take(120))
                    } finally {
                        running.decrementAndGet()
                    }
                }
            } catch (e: Throwable) {
                running.decrementAndGet()
                Timber.v(e, "旁听任务提交失败")
            }
        }

        private fun fetch(url: String, headers: Map<String, String>): String? {
            val builder = Request.Builder().url(url).get()
            if (request.userAgent.isNotBlank()) builder.header("User-Agent", request.userAgent)
            if (request.referer.isNotBlank()) builder.header("Referer", request.referer)
            builder.header("Accept", "application/json, text/plain, */*")
            builder.header("Accept-Language", "zh-CN,zh;q=0.9")
            for ((key, value) in headers) {
                // 这几个头重放会改变语义或直接导致 CDN 拒绝
                if (key.equals("Range", true) || key.equals("Cookie", true) ||
                    key.equals("Host", true) || key.equals("Accept-Encoding", true) ||
                    key.equals("Content-Length", true)
                ) {
                    continue
                }
                // 单个头非法（含中文/控制字符）时跳过它，不能让整条重放失败
                runCatching { builder.header(key, value) }
                    .onFailure { Timber.v(it, "重放请求头 %s 失败", key) }
            }
            // 页面 Cookie：这才是「同源会话」的关键，WebView 的登录态/msToken 都在这里
            val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)

            return clients.probe.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                val type = response.header("Content-Type").orEmpty()
                if (type.isNotBlank() && !type.contains("json", true) && !type.contains("text", true)) {
                    return null
                }
                val body = response.body.string()
                val head = body.trimStart()
                if (body.isBlank() || body.length > MAX_BODY_CHARS) return null
                if (!head.startsWith("{") && !head.startsWith("[")) return null
                body
            }
        }
    }

    // ------------------------------------------------------------------ 线程与常量

    /** 把主线程 Looper 包装成 CoroutineDispatcher：显式、可取消、不依赖 coroutines-android */
    private class HandlerDispatcher(private val handler: Handler) : CoroutineDispatcher() {
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            // 主线程 Looper 已退出（进程正在销毁）时兜底原地执行，避免协程永久挂起
            if (!handler.post(block)) block.run()
        }
    }

    private companion object {
        /** 未附着窗口时的布局尺寸：必须有非零 viewport，DOM 兜底才能拿到元素尺寸 */
        const val VIEWPORT_WIDTH = 1080
        const val VIEWPORT_HEIGHT = 1920

        /** 页面还没加载完也允许提前探测：有些网站的 onPageFinished 晚于数据可用 */
        const val PROBE_BEFORE_FINISH_MS = 1_500L

        /** 主文档网络错误后仍给一段宽限（有的站点首跳失败但会自动重试） */
        const val NETWORK_FAILURE_GRACE_MS = 3_000L

        const val MIN_TIMEOUT_MS = 2_000L
        const val MAX_TIMEOUT_MS = 60_000L
        const val MIN_POLL_MS = 250L
        const val MAX_POLL_MS = 2_000L

        /** 探测脚本返回值上限（超过这个量级的一定不是我们要的 JSON） */
        const val MAX_PROBE_CHARS = 8_000_000

        /** 最多旁听 3 条响应，单条 1.5MB */
        const val MAX_BODIES = 3
        const val MAX_CONCURRENT = 3
        const val MAX_BODY_CHARS = 1_500_000
    }
}
