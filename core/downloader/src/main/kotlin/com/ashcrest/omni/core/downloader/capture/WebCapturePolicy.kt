package com.ashcrest.omni.core.downloader.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * 捕获过程中**与 Android 无关**的纯判定逻辑。
 *
 * ## 为什么单独抽出来
 *
 * 「哪些导航该拦」「探测脚本的返回值算不算有结论」「这个接口响应值不值得重放」
 * 这三件事全是最容易写错、也最容易被真机故障打脸的地方，
 * 但它们在逻辑上完全不需要 WebView。抽成纯函数后可以在 JVM 单测里
 * 用真实形态的输入逐条锁死（见 `WebCapturePolicyTest`），
 * 不必为了验证一个 host 判定去起模拟器。
 */
object WebCapturePolicy {

    private val lenientJson: Json = Json { isLenient = true; ignoreUnknownKeys = true }

    /**
     * 该导航是否允许。
     *
     * ## 为什么必须限制
     *
     * 抖音作品页会往 App 深链（`snssdk1128://`）、应用市场（`market://`）、
     * 广告落地页跳。一旦跳走，页面就再也拿不到目标作品的数据，
     * 20 秒预算会被白白烧掉，用户只看到一个「超时」。
     *
     * @param url 目标地址
     * @param host 目标 host（由调用方从 URL 解析，避免重复解析）
     * @param allowedHosts 允许的根域集合（含子域）；为空表示只校验协议
     */
    fun isAllowedNavigation(url: String, host: String, allowedHosts: Set<String>): Boolean {
        val scheme = url.substringBefore(':', "").lowercase()
        // 非 http(s) 一律拦下：App 深链、intent://、market://、javascript:
        if (scheme != "http" && scheme != "https") return false
        if (allowedHosts.isEmpty()) return true
        val target = host.lowercase().trimEnd('.')
        if (target.isBlank()) return false
        return allowedHosts.any { allowed ->
            val normalized = allowed.lowercase().trimEnd('.')
            if (normalized.isEmpty()) return@any false
            // 按标签比较：`evildouyin.com` 不属于 `douyin.com`
            target == normalized || target.endsWith(".$normalized")
        }
    }

    /**
     * 探测脚本的返回值是否已经给出结论。
     *
     * 协议：
     * - `ok:true` → 拿到数据，立即结束；
     * - `terminal:true` → 有结论（验证码/登录墙），再等也不会有；
     * - 其余（含解析失败）→ 继续轮询，直到超时。
     *
     * 解析失败必须返回 null（继续等）而不是 false：
     * 页面脚本报错、返回 `undefined` 都是常态，不能因此提前放弃。
     */
    fun verdictOf(raw: String?): ProbeVerdict? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null" || !text.startsWith("{")) return null
        val root = runCatching { lenientJson.parseToJsonElement(text) as? JsonObject }
            .getOrNull() ?: return null
        return ProbeVerdict(
            ok = isTrue(root["ok"]),
            terminal = isTrue(root["terminal"]),
        )
    }

    /**
     * `evaluateJavascript` 的回调值归一化。
     *
     * 它返回的是「JS 值的 JSON 序列化」：`null` / `undefined` 都变成字符串 `"null"`，
     * 过大的结果会被直接丢弃（返回空串）。这两种都不算「有产出」。
     */
    fun normalizeProbeValue(raw: String?, maxChars: Int): String? {
        val text = raw?.trim().orEmpty()
        return when {
            text.isEmpty() || text == "null" -> null
            text.length > maxChars -> null
            else -> text
        }
    }

    /**
     * 这个接口 URL 是否值得用页面 Cookie 重放。
     *
     * 只认同源的 GET 接口（调用方已保证 GET），且路径要命中 [prefixes] 之一。
     * 命中后仍会由调用方按条数/并发上限节流。
     */
    fun shouldIntercept(url: String, prefixes: List<String>): Boolean {
        if (prefixes.isEmpty()) return false
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return prefixes.any { prefix -> prefix.isNotBlank() && trimmed.contains(prefix) }
    }

    private fun isTrue(element: kotlinx.serialization.json.JsonElement?): Boolean {
        val text = element?.toString()?.trim() ?: return false
        return text == "true"
    }

    /** 探测脚本给出的结论 */
    data class ProbeVerdict(val ok: Boolean, val terminal: Boolean) {
        /** 是否应当立刻结束捕获 */
        val isConclusive: Boolean get() = ok || terminal
    }
}
