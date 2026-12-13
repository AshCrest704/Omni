package com.ashcrest.omni.parser.douyin

import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.bool
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.ParseSupport.strings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 抖音 WebView 兜底捕获的**抽象契约**。
 *
 * ## 为什么需要它
 *
 * 2026-12 实测：抖音所有免签名 HTTP 通道都已关闭 ——
 * 详情接口回空正文 / `status_code=3004008`、iteminfo 正文 0 字节、
 * slidesinfo 的 `aweme_details` 为 null、web detail 403（要 a_bogus 签名）、
 * 分享页 SSR 只剩 itemId。纯 HTTP 路径已经拿不到作品数据。
 *
 * 唯一剩下的路是：**在 WebView 里用页面自己的同源会话打开作品页**，
 * 让站点自己把数据请求出来，再从页面全局对象 / `<video>` 元素 / 站点自己
 * 发起的接口响应里把数据捞出来（参考实现 OmniDownloader 的
 * `DouyinVideoBrowserScript` + `AndroidDouyinPageCapture`）。
 *
 * ## 为什么接口放在 parser 模块
 *
 * `parser/parser-douyin` 是**纯 JVM 可测**的（不依赖 Android framework），
 * 绝不能直接引用 `WebView`。所以这里只放契约，真实现在 `core/downloader`
 * （`WebViewScriptRunner`），由 app 层 DI 注入到 [DouyinParser]。
 * 这样：
 * - 脚本生成、结果判定、JSON → MediaInfo 映射仍然可以在 JVM 单测里跑；
 * - Android 侧只剩「把脚本塞进 WebView」这一件事，与平台无关。
 *
 * 实现方必须保证：
 * 1. WebView 在主线程创建/销毁，且用 `applicationContext`（不能泄漏 Activity）；
 * 2. 调用方（协程）被取消时立即 `destroy()`；
 * 3. 超过 [DouyinCaptureRequest.timeoutMs] 必须放弃并返回
 *    `timedOut = true` 的结果，而不是无限等待；
 * 4. 页面加载过程中**绝不弹窗**（JS alert / 权限请求 / 文件选择一律拒绝）。
 */
fun interface DouyinWebCapture {

    /** 在不可见 WebView 中加载 [DouyinCaptureRequest.pageUrl]，执行探测脚本并返回原始结果。 */
    suspend fun capture(request: DouyinCaptureRequest): DouyinCaptureRaw
}

/**
 * 一次捕获请求。
 *
 * [probeScript] 由 [DouyinWebCaptureScript.probe] 生成 **或** 任何遵守同一协议的脚本：
 * 页面加载后会被反复执行，返回值必须是 JSON 对象：
 *
 * | 返回 | 含义 |
 * |---|---|
 * | `{ok:true, item:{...}}` | 已拿到目标作品节点，结束捕获 |
 * | `{ok:false, reason:"CHALLENGE_REQUIRED", terminal:true}` | 出现滑块/验证码，结束捕获 |
 * | `{ok:false, reason:"AUTH_REQUIRED", terminal:true}` | 页面要求登录，结束捕获 |
 * | `{ok:false, reason:"EMPTY", terminal:false}` | 还没有数据，继续轮询 |
 * | `null` / 执行异常 | 继续轮询（直到超时） |
 */
data class DouyinCaptureRequest(
    /** 要加载的作品页，如 `https://www.douyin.com/video/{id}` */
    val pageUrl: String,
    /** 目标作品 ID（16~20 位数字） */
    val targetId: String,
    /** 页面加载后反复执行的探测脚本 */
    val probeScript: String,
    val userAgent: String,
    val referer: String,
    val timeoutMs: Long,
    /**
     * 命中这些路径前缀的同源 GET 请求，由实现方顺带用**页面 Cookie** 重放一次，
     * 把站点自己签好名的接口响应正文带回来。
     *
     * 这是本方案最可靠的一路数据：站点自己发起的 `/aweme/v1/...` 请求带着
     * a_bogus 等签名，而我们只做「原样重放 + 读取正文」，不伪造签名。
     */
    val interceptPathPrefixes: List<String> = emptyList(),
    /** 允许 WebView 导航的域名（含子域），防止站点把页面跳去 App / 广告页 */
    val allowedHosts: Set<String> = emptySet(),
)

/**
 * 捕获的原始结果。
 *
 * 刻意只带字符串与布尔，不带任何 JSON 类型：实现方（core 模块）
 * 完全不需要依赖 kotlinx.serialization 的理解，解析与判定都留在本模块。
 */
data class DouyinCaptureRaw(
    /** 探测脚本最后一次返回的 JSON 原文；`null` 表示脚本没有产出 */
    val payload: String? = null,
    /** 网络层截获到的同源接口响应正文（已去重、已限长） */
    val intercepted: List<String> = emptyList(),
    /** true 表示等待超时（此时 [payload] 可能是超时前最后一次分类结果） */
    val timedOut: Boolean = false,
    /** 非空表示 WebView 根本无法使用（无 WebView / 页面加载失败），值为中文原因 */
    val unavailableReason: String? = null,
)

/** 捕获失败的类型化原因（错误文案由 [DouyinParser] 负责措辞） */
internal enum class DouyinCaptureFailure {
    /** 页面要求登录后才能查看 */
    AUTH_REQUIRED,

    /** 出现滑块/验证码 */
    CHALLENGE_REQUIRED,

    /** 页面打开了，但既没有数据也没有明确拦截（多为作品已删除、或页面结构又变了） */
    EMPTY,

    /** 无法创建/使用 WebView，或页面根本加载失败 */
    UNAVAILABLE,

    /** 等满超时仍无结论 */
    TIMEOUT,
}

/** 捕获的判定结果：要么拿到作品节点，要么给出失败类型 */
internal data class DouyinCaptureOutcome(
    val item: JsonObject?,
    val failure: DouyinCaptureFailure?,
) {
    val isSuccess: Boolean get() = item != null
}

/**
 * 把原始捕获结果判定成「作品节点 / 失败类型」。
 *
 * 判定顺序即可信度顺序：
 * 1. **网络层截获的接口响应** —— 站点自己签名请求回来的原始 JSON，
 *    直接交给 [DouyinMapper] 即可，最可信；
 * 2. 探测脚本给出的结论（`{ok:true,item}`）；
 * 3. 超时前最后一次分类结果（验证码/登录比「超时」更能解释现状）。
 */
internal fun interpretDouyinCapture(raw: DouyinCaptureRaw, targetId: String): DouyinCaptureOutcome {
    if (!raw.unavailableReason.isNullOrBlank()) {
        return DouyinCaptureOutcome(null, DouyinCaptureFailure.UNAVAILABLE)
    }

    // 1) 站点自己发起的接口响应
    for (body in raw.intercepted) {
        findAwemeItem(body, targetId)?.let { return DouyinCaptureOutcome(it, null) }
    }

    // 2) 探测脚本结论
    val verdict = raw.payload?.takeIf { it.isNotBlank() }.let { payload ->
        payload?.let { parseVerdict(it, targetId) }
    }
    verdict?.item?.let { return DouyinCaptureOutcome(it, null) }

    if (raw.timedOut) {
        val classified = verdict?.failure
        // 超时前若已经看到验证码/登录墙，那才是用户该看到的原因；否则才是「超时」
        val failure = when (classified) {
            DouyinCaptureFailure.AUTH_REQUIRED,
            DouyinCaptureFailure.CHALLENGE_REQUIRED,
            -> classified

            else -> DouyinCaptureFailure.TIMEOUT
        }
        return DouyinCaptureOutcome(null, failure)
    }

    return DouyinCaptureOutcome(null, verdict?.failure ?: DouyinCaptureFailure.EMPTY)
}

// ---------------------------------------------------------------------- 内部实现

private data class CaptureVerdict(val item: JsonObject?, val failure: DouyinCaptureFailure?)

/** 解析探测脚本返回值（同时兼容 `evaluateJavascript` 把字符串再包一层引号的形态） */
private fun parseVerdict(raw: String, targetId: String): CaptureVerdict? {
    val root = decodeJsonObject(raw) ?: return null
    // `ok` 只有 true 才算成功：脚本写错字段名时宁可继续等，也不能把空数据当作品
    if (root["ok"].bool()) {
        val item = root.at("item").obj()
        // 页面可能把别的作品塞进来（推荐位/上一个视频），必须校验 aweme_id
        val matches = item != null && item.str("aweme_id", "awemeId") == targetId
        return CaptureVerdict(item.takeIf { matches }, if (matches) null else DouyinCaptureFailure.EMPTY)
    }
    val failure = when (root.str("reason").uppercase()) {
        "AUTH_REQUIRED" -> DouyinCaptureFailure.AUTH_REQUIRED
        "CHALLENGE_REQUIRED" -> DouyinCaptureFailure.CHALLENGE_REQUIRED
        "UNAVAILABLE" -> DouyinCaptureFailure.UNAVAILABLE
        else -> DouyinCaptureFailure.EMPTY
    }
    return CaptureVerdict(null, failure)
}

/** 把一段可能是「JSON 对象」或「被引号包住的 JSON 对象」的文本解析成对象 */
private fun decodeJsonObject(raw: String): JsonObject? {
    val element = runCatching { ParseSupport.lenientJson.parseToJsonElement(raw.trim()) }.getOrNull()
        ?: return null
    if (element is JsonObject) return element
    if (element is JsonPrimitive) {
        val inner = element.content
        if (inner.isNotBlank() && inner.trimStart().startsWith("{")) {
            return runCatching { ParseSupport.lenientJson.parseToJsonElement(inner) }.getOrNull() as? JsonObject
        }
    }
    return null
}

/**
 * 从站点接口响应里找出目标作品的节点。
 *
 * 先试常见位置（`aweme_detail` / `item_list[]` / `aweme_details[]`），
 * 再做一次有访问上限的全树搜索 —— 抖音把同一份数据放在哪一层是经常变的，
 * 写死路径必然随改版失效。
 */
internal fun findAwemeItem(json: String, targetId: String): JsonObject? {
    val trimmed = json.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_RESPONSE_CHARS) return null
    val root = runCatching { ParseSupport.lenientJson.parseToJsonElement(trimmed) }.getOrNull()
        ?: return null

    root.at("aweme_detail").obj()?.let { if (isTargetItem(it, targetId)) return it }
    for (container in listOf("item_list", "aweme_details", "itemList")) {
        root.at(container).arr().forEach { element ->
            element.obj()?.let { if (isTargetItem(it, targetId)) return it }
        }
    }
    return ParseSupport.findFirst(root) { node -> isTargetItem(node, targetId) }
}

/** 该节点是否就是目标作品，且带可下载内容 */
private fun isTargetItem(node: JsonObject, targetId: String): Boolean {
    if (node.str("aweme_id", "awemeId") != targetId) return false
    val video = node.objectFrom("video", "videoInfoRes")
    if (video != null && hasPlayableAddress(video)) return true
    return node.at("images").arr().isNotEmpty() ||
        node.at("image_post_info").obj()?.at("images").arr().isNotEmpty() == true
}

/** `video` 节点里是否存在 http(s) 可用的播放地址 */
private fun hasPlayableAddress(video: JsonObject): Boolean {
    for (key in PLAY_ADDRESS_KEYS) {
        val urls = video.objectFrom(key)?.at("url_list").strings()
        if (urls.isNotEmpty()) return true
    }
    for (variant in video.arrayFrom("bitRateList", "bit_rate", "bitRate")) {
        val node = variant.obj() ?: continue
        if (node.at("url_list").strings().isNotEmpty()) return true
        if (node.objectFrom("play_addr", "playAddr")?.at("url_list").strings().isNotEmpty() == true) {
            return true
        }
    }
    return false
}

/** 与 [DouyinMapper] 的候选 key 保持一致（顺序也一致） */
private val PLAY_ADDRESS_KEYS = listOf(
    "play_addr",
    "playAddr",
    "play_addr_h264",
    "playAddrH264",
    "play_addr_265",
    "playAddrH265",
    "play_addr_bytevc1",
    "playAddrBytevc1",
)

/** 单条响应正文的长度上限：超过这个量级的一定不是详情接口（多半是推荐流/注释） */
private const val MAX_RESPONSE_CHARS = 2_000_000
