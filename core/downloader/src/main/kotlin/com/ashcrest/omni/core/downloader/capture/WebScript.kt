package com.ashcrest.omni.core.downloader.capture

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 一次「不可见 WebView 打开页面 + 注入脚本取数据」请求。
 *
 * 与具体平台无关：目标地址、探测脚本、要截获的接口路径全部由调用方给出
 * （抖音由 `parser/parser-douyin` 生成），本模块只负责「把脚本跑进去、把结果带回来」。
 *
 * ## 为什么参数里没有任何平台枚举
 *
 * 平台判定逻辑留在 parser 模块（纯 JVM 可测），这里只认「脚本返回值」这一个协议。
 * 换一个平台（快手、小红书以后要走同样路线）时，本模块一行都不用改。
 */
data class WebScriptRequest(
    /** 要加载的页面地址 */
    val url: String,
    /**
     * 页面加载后反复执行的探测脚本。
     *
     * 协议：返回 JSON 对象
     * - `{ok:true, ...}` → 拿到数据，立即结束并原样返回；
     * - `{ok:false, terminal:true, ...}` → 已经有结论（如需要验证码），立即结束；
     * - `{ok:false, terminal:false, ...}` 或 `null` → 继续轮询，直到超时。
     */
    val probeScript: String,
    /** 总超时（含排队等待与页面加载） */
    val timeoutMs: Long,
    /** WebView 的 UA。必须显式给：WebView 默认 UA 带包名与 `wv` 标记，容易被风控 */
    val userAgent: String,
    /** 页面请求的 Referer */
    val referer: String = "",
    /**
     * 命中这些路径前缀的同源 GET 请求，会顺带用**页面 Cookie** 原样重放一次，
     * 把站点自己签好名的接口响应正文带回来。
     *
     * 只重放、不改写、不拦截原请求（`shouldInterceptRequest` 一律返回 null），
     * 所以对页面本身的加载没有任何影响。
     */
    val interceptPathPrefixes: List<String> = emptyList(),
    /** 允许 WebView 导航的域名（含子域）；为空表示只允许 http(s) */
    val allowedHosts: Set<String> = emptySet(),
    /** 轮询探测脚本的间隔 */
    val pollIntervalMs: Long = 500,
    /** 捕获期间发布的用户可见提示（为空表示不发布） */
    val progressText: String = "",
)

/** 一次脚本执行的结果 */
sealed interface WebScriptOutcome {

    /** 探测脚本给出了结论；[payload] 为脚本返回值原文（可能为 null） */
    data class Value(
        val payload: String?,
        val intercepted: List<String> = emptyList(),
    ) : WebScriptOutcome

    /** 超时；[lastPayload] 是超时前最后一次探测结果（可能是验证码/登录墙的分类） */
    data class Timeout(
        val lastPayload: String?,
        val intercepted: List<String> = emptyList(),
    ) : WebScriptOutcome

    /** WebView 无法使用 / 页面加载失败 / 参数不合法；[reason] 为中文原因 */
    data class Unavailable(val reason: String) : WebScriptOutcome
}

/**
 * 页面捕获的进行中状态（供 UI 显示「正在加载抖音页面，请稍候」）。
 *
 * ## 用法
 *
 * 解析期间 UI 可以观察 [message]：非空即在捕获中。当前版本解析入口在
 * `feature-home`，本模块只暴露状态、不依赖 UI；接线方（feature 层）只需：
 *
 * ```kotlin
 * val captureMessage by WebCaptureProgress.message.collectAsStateWithLifecycle()
 * // captureMessage != null 时把「正在解析，请稍候…」换成 captureMessage
 * ```
 *
 * 未接线时行为不变（仍然有首页既有的「正在解析，请稍候…」卡片兜底提示），
 * 绝不会因为捕获而弹窗或显示任何悬浮窗。
 */
object WebCaptureProgress {

    private val _message = MutableStateFlow<String?>(null)

    /** 当前捕获提示；null 表示没有捕获在进行 */
    val message: StateFlow<String?> = _message.asStateFlow()

    internal fun publish(text: String?) {
        _message.value = text
    }
}
