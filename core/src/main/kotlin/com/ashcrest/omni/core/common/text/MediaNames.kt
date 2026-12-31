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

    private val UNDERSCORE_RUN = Regex("_{2,}")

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
            .replace(UNDERSCORE_RUN, "_")

        if (cleaned.isBlank()) return FALLBACK
        return truncateByUtf8Bytes(cleaned, MAX_BASE_BYTES)
    }

    /**
     * 按 UTF-8 字节数截断文件名，**不会劈开代理对**，且**保证保留扩展名**。
     *
     * ## 为什么必须保留扩展名
     *
     * 旧实现是从头往后累加字节，达到上限就停 —— 标题很长时（抖音作品标题
     * 动辄几十字），`.mp4` / `.jpg` 这些后缀正好落在被截掉的部分里，
     * 落盘文件名就变成纯标题、没有后缀。
     *
     * 系统下载器路径尤其明显：它按文件名决定落盘名，没有后缀就认不出格式；
     * 自建引擎因为还会用响应 `Content-Type` 二次校正，所以问题被掩盖了。
     *
     * 现在改成：**先分离扩展名，截断主体，再把扩展名接回去**。
     * 扩展名本身通常只有 2~5 字节，从上限里预留出来即可。
     *
     * @param maxBytes 总字节数上限（含扩展名）
     */
    fun truncateByUtf8Bytes(text: String, maxBytes: Int): String {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text

        // 分离扩展名：只认「最后一个点之后是 1~8 个 ASCII 字母数字」的情况，
        // 避免把 `标题.第2集` 这种当扩展名。
        val dot = text.lastIndexOf('.')
        val rawExt = if (dot > 0 && dot < text.length - 1) text.substring(dot + 1) else ""
        val ext = rawExt.takeIf { it.length in 1..8 && it.all { ch -> ch.isLetterOrDigit() && ch.code < 128 } }
        val suffix = if (ext != null) ".$ext" else ""
        val base = if (ext != null) text.substring(0, dot) else text

        // 给扩展名预留字节，主体可用的上限相应减少
        val suffixBytes = suffix.toByteArray(Charsets.UTF_8).size
        val budget = (maxBytes - suffixBytes).coerceAtLeast(0)

        var used = 0
        val sb = StringBuilder(base.length)
        var i = 0
        while (i < base.length) {
            val cp = base.codePointAt(i)
            val charCount = Character.charCount(cp)
            val bytes = utf8Length(cp)
            if (used + bytes > budget) break
            sb.appendCodePoint(cp)
            used += bytes
            i += charCount
        }
        val truncated = sb.toString().trim().trimEnd('.')
        // 主体全被截空时用兜底名，但**仍要保留扩展名**
        return (truncated.ifBlank { FALLBACK }) + suffix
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

    /**
     * 从 MIME 推断扩展名，用于平台没给后缀的场景。
     *
     * ## 为什么 `fallback` 是**必填**参数
     *
     * 旧实现把兜底写死成 `"bin"`。抖音/快手的 CDN 直链是无扩展名哈希
     * （如 `https://v26-luna.douyinvod.com/xxx/video/tos/cn/...`），
     * 且 `mimeType` 常为 null 或 `application/octet-stream`，
     * 于是所有下载都落成了 `.bin`。而**调用方才知道自己在下载什么**
     * （视频 / 图片 / 音频），只有它能给出语义正确的兜底。
     *
     * 强制传入 `fallback` 后，编译器会把每个调用点逼到必须思考「拿不到
     * MIME 时该用什么扩展名」，避免再次出现无意义的二进制后缀。
     *
     * @param mime 响应头里的 MIME；null、空串、`application/octet-stream`
     *   这类通用值都视为「未知」，直接返回 [fallback]
     * @param fallback 未知时使用的扩展名（不含点），由调用方按媒体类型决定
     */
    fun extensionFor(mime: String?, fallback: String): String {
        val value = mime?.substringBefore(';')?.trim()?.lowercase()
        if (value.isNullOrEmpty() || isGenericMime(value)) return fallback
        return when {
            // 音频必须先判：`audio/mp4` 是 m4a，不能因为包含 "mp4" 就当成视频
            value.contains("audio/mp4") || value.contains("audio/x-m4a") -> "m4a"
            value.contains("mpeg") && value.contains("audio") -> "mp3"
            value.contains("audio/aac") || value.contains("audio/x-aac") -> "aac"
            value.contains("audio/flac") || value.contains("x-flac") -> "flac"
            value.contains("audio/wav") || value.contains("x-wav") -> "wav"
            value.contains("audio/ogg") -> "ogg"
            value.contains("audio/opus") -> "opus"
            value.contains("audio") -> "m4a"
            value.contains("mp4") || value.contains("m4v") -> "mp4"
            value.contains("quicktime") -> "mov"
            value.contains("webm") -> "webm"
            value.contains("matroska") -> "mkv"
            value.contains("mp2t") -> "ts"
            value.contains("x-msvideo") -> "avi"
            value.contains("jpeg") -> "jpg"
            value.contains("png") -> "png"
            value.contains("webp") -> "webp"
            value.contains("gif") -> "gif"
            value.contains("heic") -> "heic"
            value.contains("avif") -> "avif"
            value.contains("bmp") -> "bmp"
            value.contains("json") -> "json"
            else -> fallback
        }
    }

    /**
     * 通用二进制 MIME：只能说明「是字节流」，不能说明格式。
     *
     * 不少 CDN（尤其是抖音/快手）对所有文件都回 `application/octet-stream`，
     * 拿它推扩展名只会得到错误的结论，必须按未知处理。
     * AOSP 的 DownloadProvider 在「URL 无扩展名 + MIME 未知」时也会兜底成
     * `.bin`（DEFAULT_DL_BINARY_EXTENSION），所以系统下载器路径也必须先把
     * 扩展名算好再交给它，不能让系统自己去猜。
     */
    private val GENERIC_MIME_TYPES = setOf(
        "application/octet-stream",
        "binary/octet-stream",
        "application/binary",
        "application/download",
        "application/force-download",
        "application/unknown",
        "application/x-unknown",
    )

    /** MIME 是否为空或只是「通用二进制」——无法据此判断真实格式。 */
    fun isGenericMime(mime: String?): Boolean {
        val value = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return value.isEmpty() || value in GENERIC_MIME_TYPES
    }

    /** 取文件名里的扩展名（不含点）；没有扩展名返回空串 */
    fun extensionOf(fileName: String): String {
        val name = fileName.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase()
    }

    /**
     * 用响应头里的真实 `Content-Type` 校正文件名扩展名。
     *
     * ## 为什么需要
     *
     * 文件名在**入队时**就定了（DownloadTaskEntity.fileName），那时只能靠
     * URL 后缀或平台给的 MIME 猜。抖音/快手的 URL 是无扩展名哈希，猜出来的
     * `mp4` / `jpg` 不一定与真实内容一致（例如图集链接实际返回 `image/png`）。
     * 下载完成后 [com.ashcrest.omni.core.downloader.engine.ResumableTransfer]
     * 能拿到响应真实的 `Content-Type`，此时、写入 MediaStore 之前改
     * `DISPLAY_NAME` 是最后也是唯一的纠正机会。
     *
     * @param fileName 入队时定的文件名
     * @param actualMime 下载响应头的 Content-Type
     * @param allowCorrection 是否允许改写。**只有原扩展名是猜出来的**
     *   （URL 本身没有扩展名）时才应为 true；URL 自带扩展名时平台已经给出
     *   明确信息，不应被响应头覆盖（也避免把 `.jpeg` 改成 `.jpg`）
     * @return 校正后的文件名；无需校正时原样返回
     */
    fun correctedFileName(
        fileName: String,
        actualMime: String?,
        allowCorrection: Boolean,
    ): String {
        if (!allowCorrection) return fileName
        val actual = extensionFor(actualMime, fallback = "")
        if (actual.isEmpty()) return fileName
        val current = extensionOf(fileName)
        if (current == actual) return fileName
        val base = if (current.isEmpty()) fileName else fileName.dropLast(current.length + 1)
        return "$base.$actual"
    }

    /** 从 URL 路径取扩展名（忽略 query），取不到返回 null */
    fun extensionFromUrl(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        val lastSegment = path.substringAfterLast('/')
        if (!lastSegment.contains('.')) return null
        val ext = lastSegment.substringAfterLast('.').lowercase()
        return ext.takeIf { it.length in 1..5 && it.all { c -> c.isLetterOrDigit() } }
    }

    /**
     * 不作为产物格式的「扩展名」。
     *
     * - `m3u8`：HLS 播放列表，不是媒体文件（本项目不合并 HLS）
     * - `m4s`：DASH 分片容器名，真实音频仍是 m4a（B 站音频轨走这个）
     * - `ts`：MPEG-TS 切片；`xxx.ts` 多半是分片而非完整文件
     *
     * 命中这些后缀时按「URL 没有给出可用扩展名」处理，走媒体类型兜底，
     * 并允许下载完成后用响应 `Content-Type` 再校正。
     */
    private val NON_PRODUCT_EXTENSIONS = setOf("m3u8", "m4s", "ts")

    /**
     * URL 是否给出了**可信的**产物扩展名。
     *
     * 抖音/快手 CDN 的 path 末段是无扩展名哈希 → false；
     * `.m3u8` / `.m4s` / `.ts` 这类分片后缀 → false；
     * 正常的 `xxx.mp4` → true。
     *
     * 下载器用它决定能否在落盘前用响应头 `Content-Type` 改写文件名：
     * 只有扩展名本来就是推断出来的，才允许被真实 MIME 纠正。
     */
    fun hasConcreteExtension(url: String): Boolean {
        val ext = extensionFromUrl(url) ?: return false
        return ext !in NON_PRODUCT_EXTENSIONS
    }

    private fun utf8Length(codePoint: Int): Int = when {
        codePoint < 0x80 -> 1
        codePoint < 0x800 -> 2
        codePoint < 0x10000 -> 3
        else -> 4
    }
}
