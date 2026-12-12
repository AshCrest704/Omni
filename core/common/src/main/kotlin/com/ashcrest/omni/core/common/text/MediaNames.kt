package com.ashcrest.omni.core.common.text

/**
 * 下载产物文件名处理。
 *
 * ## 为什么需要专门处理
 *
 * 作品文案来自平台，几乎必然含有：
 * - 路径分隔符 `/` `\`（会直接导致落盘失败或被截断）
 * - Windows/macOS 不接受的 `: * ? " < > |`
 * - 换行、零宽字符、emoji 组合序列
 * - 超长文本（部分文件系统上限 255 字节，中文按 UTF-8 是 3 字节/字）
 *
 * 这里统一做「替换非法字符 + 按 UTF-8 字节数截断 + 兜底名」。
 */
object MediaNames {

    /** 单个文件名（不含扩展名）允许的最大 UTF-8 字节数 */
    private const val MAX_BASE_BYTES = 160

    private val ILLEGAL = charArrayOf(
        '/', '\\', ':', '*', '?', '"', '<', '>', '|',
        '\n', '\r', '\t', '\u0000',
    )

    /** 平台名兜底：文案为空时用它 */
    private const val FALLBACK = "Omni作品"

    /**
     * 把任意文本转成安全的文件名主体。
     *
     * @param raw 原始文案（通常取作品标题）
     * @return 非空、无非法字符、UTF-8 不超过 [MAX_BASE_BYTES] 字节的名字
     */
    fun baseName(raw: String): String {
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                when {
                    ch in ILLEGAL -> append('_')
                    // 零宽与方向控制符：文件名里不可见，去掉避免出现「同名不同字」
                    ch.isISOControl() -> Unit
                    ch == '\u200B' || ch == '\u200E' || ch == '\u200F' -> Unit
                    ch == '\uFEFF' -> Unit
                    else -> append(ch)
                }
            }
        }
            .trim()
            .trim('.', ' ')
            .replace(Regex("_{2,}"), "_")

        if (cleaned.isBlank()) return FALLBACK
        return truncateByUtf8Bytes(cleaned, MAX_BASE_BYTES)
    }

    /**
     * 按 UTF-8 字节数截断，**不会劈开代理对**。
     *
     * 直接 `substring(0, n)` 可能把 emoji 的代理对切成两半，
     * 落盘时变成乱码方块。这里按 codePoint 遍历累加字节数。
     */
    fun truncateByUtf8Bytes(text: String, maxBytes: Int): String {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        var used = 0
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val bytes = utf8Length(cp)
            if (used + bytes > maxBytes) break
            sb.appendCodePoint(cp)
            used += bytes
            i += charCount
        }
        val result = sb.toString().trim()
        return result.ifBlank { FALLBACK }
    }

    /**
     * 组合最终文件名。
     *
     * @param base 已处理的文件名主体
     * @param role 产物角色（`原图`/`视频`/`动图`/`音频`），为空则不加
     * @param index 序号，从 1 开始；为 null 则不加
     * @param extension 扩展名，不含点
     */
    fun fileName(
        base: String,
        extension: String,
        role: String? = null,
        index: Int? = null,
    ): String {
        val sb = StringBuilder(base)
        if (!role.isNullOrBlank()) sb.append('-').append(role)
        if (index != null) sb.append('-').append(index)
        val ext = extension.trimStart('.').lowercase()
        if (ext.isNotEmpty()) sb.append('.').append(ext)
        return sb.toString()
    }

    /** 从 MIME 推断扩展名，用于平台没给后缀的场景 */
    fun extensionFor(mime: String?): String = when {
        mime == null -> "bin"
        mime.contains("mp4", true) -> "mp4"
        mime.contains("webm", true) -> "webm"
        mime.contains("matroska", true) -> "mkv"
        mime.contains("mpeg", true) && mime.contains("audio", true) -> "mp3"
        mime.contains("audio", true) -> "m4a"
        mime.contains("jpeg", true) -> "jpg"
        mime.contains("png", true) -> "png"
        mime.contains("webp", true) -> "webp"
        mime.contains("gif", true) -> "gif"
        mime.contains("heic", true) -> "heic"
        mime.contains("json", true) -> "json"
        else -> "bin"
    }

    /** 从 URL 路径取扩展名（忽略 query），取不到返回 null */
    fun extensionFromUrl(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        val lastSegment = path.substringAfterLast('/')
        if (!lastSegment.contains('.')) return null
        val ext = lastSegment.substringAfterLast('.').lowercase()
        return ext.takeIf { it.length in 1..5 && it.all { c -> c.isLetterOrDigit() } }
    }

    private fun utf8Length(codePoint: Int): Int = when {
        codePoint < 0x80 -> 1
        codePoint < 0x800 -> 2
        codePoint < 0x10000 -> 3
        else -> 4
    }
}
