package com.ashcrest.omni.parser.douyin

import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.IParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 抖音解析器。
 *
 * 策略链见 [DouyinUrlResolver.locateItem]；HTTP 通道全部失败后，
 * 若注入了 [DouyinWebCapture]（app 层用 WebView 实现），再走一次页面捕获兜底。
 */
@Singleton
class DouyinParser @Inject constructor(
    private val fetcher: HttpFetcher,
    /**
     * WebView 兜底捕获（可选）。
     *
     * 默认实现直接返回「未注入」，这样：
     * - 纯 JVM 单测里可以只传 `fetcher`；
     * - 没接 WebView 的宿主（如只跑解析逻辑的工具）行为保持原样 —— 仍然是 HTTP 失败即失败。
     */
    private val webCapture: DouyinWebCapture = DouyinWebCapture {
        DouyinCaptureRaw(unavailableReason = "未注入 WebView 捕获实现")
    },
) : IParser {

    override val platform: Platform = Platform.DOUYIN

    /**
     * 能识别的域名。
     *
     * **必须包含抖音自家的 CDN 直链域名**，否则会出现这条真实故障：
     * 用户在下载页「复制下载链接」得到 `https://v26-luna.douyinvod.com/...`，
     * 粘回首页解析被判定为「暂不支持这个平台的链接」——
     * 明明是我们自己产出的链接却认不出来，用户完全无法理解。
     */
    override val hosts: List<String> = DouyinConstants.HOSTS

    private val resolver: DouyinUrlResolver = DouyinUrlResolver(fetcher)

    override suspend fun parse(url: String): ParseResult {
        // 直链模式：用户粘贴的是媒体 CDN 地址
        parseDirectMediaUrl(url)?.let { return it }

        val target = runCatching { resolver.resolve(url) }
            .onFailure { Timber.w(it, "抖音 URL 解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取作品 ID，请使用抖音 App 的分享链接",
            )

        val outcome = runCatching { resolver.locateItem(target) }
            .onFailure { Timber.w(it, "抖音作品定位失败") }
            .getOrNull()
            // 定位过程本身抛异常（网络栈炸了/解析崩了）不代表没救：
            // WebView 是另一条完全独立的通道，仍然值得试一次。
            ?: DouyinUrlResolver.Outcome(null, DouyinUrlResolver.Outcome.Failure.STRUCTURE_CHANGED)

        // 原实现把所有失败都压成「未能获取到作品数据，可能是私密作品、已删除，或平台接口已变更」——
        // 这三种情况的处置方式完全不同（去 App 里下 / 换链接 / 等更新），必须分开说。
        val httpFailure = httpFailure(outcome.failure)

        outcome.item?.let { return toMediaResult(it) }

        // ---- HTTP 通道全部失败：走 WebView 页面捕获兜底 ----
        //
        // 2026-12 实测所有免签名接口都已关闭，这一步是当前唯一还能拿到数据的通道。
        // 捕获不成功时用它自己的失败原因；捕获「什么都没说清楚」时退回 HTTP 的判断，
        // 因为 HTTP 那一路的 NEED_LOGIN / NOT_FOUND 往往更解释得通。
        //
        // 唯一的例外是「网络本身就不通」：WebView 一样加载不出页面，
        // 让它再等满 20 秒只是把「没网」拖成「超时」，对用户毫无价值。
        if (outcome.failure == DouyinUrlResolver.Outcome.Failure.NETWORK) return httpFailure

        val captured = captureViaWebView(target) ?: return httpFailure
        captured.item?.let { return toMediaResult(it) }

        return when (captured.failure) {
            DouyinCaptureFailure.AUTH_REQUIRED -> ParseResult.Failure(
                AppError.PARSE_NEED_LOGIN,
                "抖音要求登录后才能查看该作品。可以先在抖音 App 内打开作品再保存，或稍后重试",
            )

            DouyinCaptureFailure.CHALLENGE_REQUIRED -> ParseResult.Failure(
                AppError.PARSE_NEED_LOGIN,
                "抖音要求先完成验证（滑块/验证码）才能查看该作品，请稍后重试",
            )

            DouyinCaptureFailure.TIMEOUT -> ParseResult.Failure(
                AppError.TIMEOUT,
                "加载抖音作品页超时，请检查网络后重试",
            )

            DouyinCaptureFailure.UNAVAILABLE -> ParseResult.Failure(
                AppError.PARSE_STRUCTURE_CHANGED,
                "当前设备无法加载抖音页面（系统 WebView 不可用），请在应用商店更新 Android System WebView 后重试",
            )

            // EMPTY / null：页面打开了但没有数据，用 HTTP 那一路的结论更准确
            else -> httpFailure
        }
    }

    /** 作品节点 → 媒体信息（图集/实况/视频都由 [DouyinMapper] 统一处理） */
    private fun toMediaResult(item: JsonObject): ParseResult {
        val media = runCatching { DouyinMapper.toMedia(item) }
            .onFailure { Timber.w(it, "抖音媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NO_MEDIA,
                // 到这里说明数据拿到了、只是里面确实没有可下载地址（审核中 / 纯文字作品 / 直播回放占位）
                "已获取到作品数据，但其中没有可下载的媒体地址（可能正在审核，或该作品不含视频/图片）",
            )
        return ParseResult.Success(listOf(media))
    }

    /** HTTP 策略链全部失败时的用户文案 */
    private fun httpFailure(failure: DouyinUrlResolver.Outcome.Failure?): ParseResult.Failure =
        when (failure) {
            DouyinUrlResolver.Outcome.Failure.NEED_LOGIN -> ParseResult.Failure(
                AppError.PARSE_NEED_LOGIN,
                "抖音接口要求签名或登录校验，当前无法直接获取作品数据（平台风控）。可先在抖音 App 内保存，或稍后重试",
            )

            DouyinUrlResolver.Outcome.Failure.NOT_FOUND -> ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "该作品不存在、已删除，或仅作者本人可见",
            )

            DouyinUrlResolver.Outcome.Failure.NETWORK -> ParseResult.Failure(
                AppError.NETWORK_UNAVAILABLE,
                "网络请求失败，请检查网络后重试",
            )

            else -> ParseResult.Failure(
                AppError.PARSE_STRUCTURE_CHANGED,
                "抖音接口返回的数据结构已变更，暂时无法解析，请等待应用更新",
            )
        }

    /**
     * WebView 页面捕获兜底。
     *
     * @return 捕获判定结果；未注入实现或捕获本身抛异常时返回 null（调用方退回 HTTP 的失败文案）。
     *         **协程取消必须原样抛出**，否则用户点「清空」时页面还在后台加载。
     */
    private suspend fun captureViaWebView(target: DouyinUrlResolver.Target): DouyinCaptureOutcome? {
        val request = DouyinCaptureRequest(
            pageUrl = when (target.kind) {
                DouyinUrlResolver.Target.Kind.NOTE,
                DouyinUrlResolver.Target.Kind.SLIDES,
                -> DouyinConstants.NOTE_PAGE.format(target.id)

                else -> DouyinConstants.WATCH_PAGE.format(target.id)
            },
            targetId = target.id,
            probeScript = DouyinWebCaptureScript.probe(target.id),
            userAgent = DouyinConstants.CAPTURE_UA,
            referer = DouyinConstants.REFERER,
            timeoutMs = DouyinConstants.CAPTURE_TIMEOUT_MS,
            interceptPathPrefixes = DouyinConstants.CAPTURE_INTERCEPT_PATHS,
            allowedHosts = DouyinConstants.CAPTURE_PAGE_HOSTS,
        )

        val raw = try {
            webCapture.capture(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "抖音 WebView 捕获失败")
            return null
        }
        return interpretDouyinCapture(raw, target.id)
    }

    /**
     * 处理媒体 CDN 直链。
     *
     * 这类地址形如 `https://v26-luna.douyinvod.com/xxx/video/tos/cn/...`
     * 或 `https://p3-sign.douyinpic.com/...jpeg`。它不是作品页，
     * 无法反查 aweme_id，但**本身就是可直接下载的媒体地址**，
     * 因此直接构造一个最小可用的 [MediaInfo]。
     *
     * @return 命中直链时返回成功结果；否则 null（继续走正常作品解析）
     */
    private fun parseDirectMediaUrl(url: String): ParseResult.Success? {
        val host = com.ashcrest.omni.core.common.url.Urls.host(url)?.lowercase() ?: return null
        val isMediaHost = MEDIA_HOSTS.any { mediaHost ->
            host == mediaHost || host.endsWith(".$mediaHost")
        }
        if (!isMediaHost) return null

        val path = com.ashcrest.omni.core.common.url.Urls.path(url).lowercase()
        val full = url.lowercase()

        val isVideo = VIDEO_HINTS.any { full.contains(it) } ||
            path.endsWith(".mp4") || full.contains("mime_type=video")
        val isAudio = !isVideo && (
            path.endsWith(".mp3") || path.endsWith(".m4a") ||
                full.contains("ies-music") || full.contains("mime_type=audio")
            )
        val isImage = !isVideo && !isAudio && (
            path.endsWith(".jpeg") || path.endsWith(".jpg") ||
                path.endsWith(".webp") || path.endsWith(".png") ||
                host.contains("douyinpic")
            )

        if (!isVideo && !isAudio && !isImage) return null

        val fileName = url.substringBefore('?').substringAfterLast('/')
            .ifBlank { "抖音直链媒体" }
        val trackId = "dy-direct-" + Integer.toHexString(url.hashCode())

        val media = when {
            isVideo -> MediaInfo(
                platform = Platform.DOUYIN,
                type = com.ashcrest.omni.core.common.media.MediaType.VIDEO,
                workId = trackId,
                title = fileName,
                url = url,
                quality = "原始清晰度",
                variants = listOf(
                    com.ashcrest.omni.parser.core.TrackVariant(
                        id = trackId,
                        label = "原始清晰度",
                        detail = "直链",
                        url = url,
                        hasAudio = true,
                    ),
                ),
                referer = DouyinConstants.REFERER,
                userAgent = DouyinConstants.UA_MOBILE_ANDROID,
                note = "直链下载：地址自带签名，过期后需重新复制",
            )

            isAudio -> MediaInfo(
                platform = Platform.DOUYIN,
                type = com.ashcrest.omni.core.common.media.MediaType.AUDIO,
                workId = trackId,
                title = fileName,
                musicUrl = url,
                musicTitle = fileName,
                referer = DouyinConstants.REFERER,
                userAgent = DouyinConstants.UA_MOBILE_ANDROID,
                note = "直链下载：地址自带签名，过期后需重新复制",
            )

            else -> MediaInfo(
                platform = Platform.DOUYIN,
                type = com.ashcrest.omni.core.common.media.MediaType.IMAGE,
                workId = trackId,
                title = fileName,
                images = listOf(url),
                referer = DouyinConstants.REFERER,
                userAgent = DouyinConstants.UA_MOBILE_ANDROID,
                note = "直链下载：地址自带签名，过期后需重新复制",
            )
        }

        return ParseResult.Success(listOf(media))
    }

    private companion object {
        /** 媒体 CDN 直链域名 */
        val MEDIA_HOSTS = listOf(
            "douyinvod.com",
            "douyinpic.com",
            "douyinstatic.com",
            "snssdk.com",
            "byteimg.com",
        )

        /** 视频直链的路径特征 */
        val VIDEO_HINTS = listOf("/video/tos/", "/aweme/v1/play/", "mime_type=video_mp4")
    }
}
