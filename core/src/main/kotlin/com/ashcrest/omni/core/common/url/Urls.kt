package com.ashcrest.omni.core.common.url

/**
 * URL 归一化与域名判定。
 *
 * ## 为什么需要「按标签比较」而不是 `endsWith`
 *
 * 常见写法 `host.endsWith("douyin.com")` 会把 `evil-douyin.com` 判定为
 * `douyin.com` 的子域 —— 攻击者只要注册这类域名就能让应用把请求
 * 发到自己的服务器，或让短链展开逻辑误判「已到终点」。
 *
 * 这里统一按**域名标签**比较：`v.douyin.com` 是 `douyin.com` 的子域，
 * `evil-douyin.com` 不是。
 */
object Urls {

    private val URL_IN_TEXT = Regex("""https?://[^\s"'<>()\[\]{}，。！？、；：（）【】《》]+""")
    private val BARE_DOMAIN = Regex("""(?<![A-Za-z0-9.-])(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?::\d+)?(?:/[^\s"'<>()\[\]{}，。！？、；：（）【】《》]*)?""")

    /**
     * 从一段文本里提取第一个 http(s) 链接。
     *
     * 平台分享文案形如「7.43 复制打开抖音，看看【xxx】 https://v.douyin.com/abc/ 」，
     * 直接 trim 会把前后中文一起带进 URL。
     */
    fun extractFirst(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        URL_IN_TEXT.find(trimmed)?.let { return it.value.trimEnd('.', ',', ';', ')', '）') }
        // 用户可能只粘贴了域名或带 www 的地址
        BARE_DOMAIN.find(trimmed)?.let { match ->
            val raw = match.value.trimEnd('.', ',', ';', ')', '）')
            if (raw.contains('.')) return "https://$raw"
        }
        return null
    }

    /** 补齐协议头：`//host/path` 或裸域名 */
    fun normalize(raw: String): String {
        val t = raw.trim()
        return when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            t.startsWith("//") -> "https:$t"
            else -> "https://$t"
        }
    }

    /** 取 host（小写，去端口），失败返回 null */
    fun host(url: String): String? = runCatching {
        java.net.URI(normalize(url)).host?.lowercase()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * 判断 [host] 是否等于 [domain] 或为其子域。
     *
     * 按标签比较，杜绝 `evil-douyin.com` 被误判为 `douyin.com`。
     */
    fun hostMatches(host: String?, domain: String): Boolean {
        if (host.isNullOrBlank()) return false
        val h = host.lowercase()
        val d = domain.lowercase()
        return h == d || h.endsWith(".$d")
    }

    /** [host] 是否命中 [domains] 中任意一个 */
    fun hostMatchesAny(host: String?, domains: Collection<String>): Boolean =
        domains.any { hostMatches(host, it) }

    /** 取 URL 的路径部分（不含 query），失败返回空串 */
    fun path(url: String): String = runCatching {
        java.net.URI(normalize(url)).path.orEmpty()
    }.getOrDefault("")

    /** 去掉 query 与 fragment，便于去重比较 */
    fun stripQuery(url: String): String {
        val noFragment = url.substringBefore('#')
        return noFragment.substringBefore('?')
    }

    /**
     * 协议相对 URL 补全。
     *
     * 微博的 `urls{}` 里全是 `//f.video.weibocdn.com/...`，
     * 直接交给 OkHttp 会抛 `IllegalArgumentException`。
     */
    fun withScheme(url: String): String = when {
        url.isBlank() -> url
        url.startsWith("//") -> "https:$url"
        url.startsWith("http://", true) || url.startsWith("https://", true) -> url
        else -> "https://$url"
    }
}
