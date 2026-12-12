package com.ashcrest.omni.app.di

import com.ashcrest.omni.core.downloader.capture.WebScriptOutcome
import com.ashcrest.omni.core.downloader.capture.WebScriptRequest
import com.ashcrest.omni.core.downloader.capture.WebViewScriptRunner
import com.ashcrest.omni.parser.douyin.DouyinCaptureRaw
import com.ashcrest.omni.parser.douyin.DouyinCaptureRequest
import com.ashcrest.omni.parser.douyin.DouyinWebCapture
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [DouyinWebCapture] 的 Android 实现：把抖音的捕获请求翻译成通用的
 * [WebViewScriptRunner] 调用。
 *
 * ## 为什么放在 app 层
 *
 * 依赖方向必须是单向的：
 *
 * ```
 * parser-douyin（纯 JVM，定义契约 + 脚本 + 结果判定）
 *        ↑                    ↑
 *        │                    │
 * core/downloader（通用 WebView 执行器，不认识任何平台）
 *        ↑                    │
 *        └──── app（唯一同时依赖两者的地方，负责接线）
 * ```
 *
 * 如果让 `core/downloader` 直接实现 `DouyinWebCapture`，下载引擎就得反向依赖
 * 某个具体平台模块；如果让 `parser-douyin` 引用 WebView，它就再也不能在 JVM
 * 单测里跑了。所以这层薄适配必须放在 app。
 *
 * 这里**不含任何解析逻辑**：脚本由 [DouyinCaptureRequest.probeScript] 带进来，
 * 结果判定由 parser 模块的 `interpretDouyinCapture` 负责。
 */
@Singleton
class DouyinWebCaptureAdapter @Inject constructor(
    private val runner: WebViewScriptRunner,
) : DouyinWebCapture {

    override suspend fun capture(request: DouyinCaptureRequest): DouyinCaptureRaw {
        val outcome = runner.run(
            WebScriptRequest(
                url = request.pageUrl,
                probeScript = request.probeScript,
                timeoutMs = request.timeoutMs,
                userAgent = request.userAgent,
                referer = request.referer,
                interceptPathPrefixes = request.interceptPathPrefixes,
                allowedHosts = request.allowedHosts,
                progressText = PROGRESS_TEXT,
            ),
        )
        return when (outcome) {
            is WebScriptOutcome.Value -> DouyinCaptureRaw(
                payload = outcome.payload,
                intercepted = outcome.intercepted,
            )

            is WebScriptOutcome.Timeout -> DouyinCaptureRaw(
                payload = outcome.lastPayload,
                intercepted = outcome.intercepted,
                timedOut = true,
            )

            is WebScriptOutcome.Unavailable -> DouyinCaptureRaw(
                unavailableReason = outcome.reason,
            )
        }
    }

    private companion object {
        /** 捕获期间唯一的用户可见文案；UI 通过 `WebCaptureProgress.message` 读取 */
        const val PROGRESS_TEXT = "正在加载抖音页面，请稍候…"
    }
}
