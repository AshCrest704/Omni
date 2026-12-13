package com.ashcrest.omni.core.common.media

import java.io.ByteArrayOutputStream

/**
 * 产物落盘路径约定（下载与转换共用）。
 *
 * ## 为什么 `RELATIVE_PATH` 直接写 `Omni/Download`，而不是 `Download/Omni`
 *
 * `MediaStore.MediaColumns.RELATIVE_PATH` 的语义是
 * **「相对于所属存储卷根目录」**，而不是相对于集合的默认目录：
 *
 * - `MediaStore.Downloads` 集合的默认目录是 `Download/`
 * - 但 `RELATIVE_PATH` 仍然相对 `/storage/emulated/0/`（外部主存储根）
 *
 * 所以 `RELATIVE_PATH = "Omni/Download"` 落到
 * `/storage/emulated/0/Omni/Download/` —— 正是产品要求的路径。
 *
 * 官方文档原文（`MediaStore.MediaColumns.RELATIVE_PATH`）：
 * > Relative path of this media item within the storage device where it is
 * > persisted. For example, an item stored at
 * > `/storage/0000-0000/DCIM/Vacation/IMG1024.JPG` would have a path of
 * > `DCIM/Vacation/`.
 *
 * 例子里的 `DCIM/Vacation/` 也证明了这一点：路径从卷根开始，
 * 而不是从 `DCIM/` 这个集合目录「再往下」开始。
 *
 * ## 唯一需要绕开的限制：受保护的顶级目录
 *
 * MediaProvider 对**媒体集合专属的顶级目录**做了白名单校验/重定向：
 * `DCIM`、`Pictures`、`Movies`、`Music`、`Ringtones`、`Podcasts`、
 * `Alarms`、`Notifications` 等。若 `RELATIVE_PATH` 落在这些顶级目录下，
 * 请求会被重定向到对应的 Images / Video / Audio 集合，
 * 此时若 MIME 不匹配就抛
 * `IllegalArgumentException: Primary directory ... not allowed`。
 *
 * `Omni` **不在**上述受保护目录内，因此走 Downloads 集合是安全的：
 * Downloads 接受任意 MIME，且不限制非受保护的顶级目录。
 *
 * ## 仍然保留回退路径
 *
 * 少数 ROM 的 MediaProvider 对 Downloads 的 `RELATIVE_PATH` 校验更严
 * （例如强制要求以 `Download/` 开头）。为了不因为一次 insert 失败就让
 * 用户丢掉整个产物，[fallbackOf] 作为二次尝试：
 * 主路径 insert 抛异常时自动降级到 `Download/<子目录>`。
 * 降级只影响落盘位置，UI 文案仍按主路径展示。
 */
object OmniPaths {

    /** 外部主存储根，用于把绝对路径折叠成用户可读的展示路径 */
    const val EXTERNAL_STORAGE_ROOT: String = "/storage/emulated/0"

    // ---------------------------------------------------------------- 下载

    /** 下载产物的相对路径（相对 `/storage/emulated/0/`） */
    const val DOWNLOAD_RELATIVE_DIR: String = "Omni/OmniDownload"

    /** 下载产物的回退相对路径 */
    const val DOWNLOAD_FALLBACK_RELATIVE_DIR: String = "Download/Omni/OmniDownload"

    /**
     * 下载产物的默认展示路径。
     *
     * ## 为什么显示 `Download/Omni/OmniDownload` 而不是 `Omni/OmniDownload`
     *
     * **实际落盘位置就是前者**。`MediaStore.Downloads` 集合的 `RELATIVE_PATH`
     * 必须落在 `Download/` 之下（targetSdk ≥ Q 的限制，见 [DOWNLOAD_FALLBACK_RELATIVE_DIR]），
     * 所以文件真实路径是 `/storage/emulated/0/Download/Omni/OmniDownload/`。
     *
     * 展示 `Omni/OmniDownload` 会让用户在文件管理器里按这个路径找、然后找不到 ——
     * 展示值与真实位置必须一致。
     *
     * ## 为什么省略 `/storage/emulated/0` 前缀
     *
     * 用户明确要求：**只省略 `/storage/emulated/0`，`Download` 要保留**。
     * 因为在文件管理器里 `Download` 是用户能直接看到的顶级目录，
     * 而 `/storage/emulated/0` 是 Android 的内部挂载点，对用户无意义。
     */
    const val DOWNLOAD_DISPLAY_PATH: String = DOWNLOAD_FALLBACK_RELATIVE_DIR

    // ---------------------------------------------------------------- 转换

    /** 转换产物的相对路径 */
    const val CONVERT_RELATIVE_DIR: String = "Omni/格式转换"

    /** 转换产物的回退相对路径 */
    const val CONVERT_FALLBACK_RELATIVE_DIR: String = "Download/Omni/格式转换"

    /**
     * 转换产物的默认展示路径。
     *
     * 与 [DOWNLOAD_DISPLAY_PATH] 同理：展示真实落盘位置（`Download/Omni/格式转换`），
     * 省掉 `/storage/emulated/0` 前缀但保留 `Download` —— 用户要能在文件管理器里按图索骥。
     */
    const val CONVERT_DISPLAY_PATH: String = CONVERT_FALLBACK_RELATIVE_DIR

    /**
     * 给定主相对路径，推导回退相对路径。
     *
     * 把 `Omni/X` 变成 `Download/Omni/X`；已经是 `Download/` 开头则原样返回。
     */
    fun fallbackOf(relativeDir: String): String =
        if (relativeDir.startsWith("Download/") || relativeDir == "Download") {
            relativeDir
        } else {
            "Download/$relativeDir"
        }

    // ---------------------------------------------------------------- 展示

    /**
     * 输出目录的展示文案。
     *
     * - 未选自定义目录 → 返回 [defaultDisplay]
     * - 选了自定义目录 → 从 SAF tree uri 解析出的可读路径
     *
     * 两种情况都**省略 `/storage/emulated/0/` 前缀**：
     * 手机上这个前缀恒长 19 个字符，对用户没有信息量。
     *
     * @param treeUri 用户选择的 SAF 目录 uri；空串表示用默认目录
     * @param defaultDisplay 默认目录的展示路径（**不带前导 `/`**）
     * @param maxLength 最大展示长度，超出时中间省略；<= 0 表示不截断
     */
    fun displayPath(
        treeUri: String,
        defaultDisplay: String,
        maxLength: Int = 0,
    ): String {
        if (treeUri.isBlank()) return defaultDisplay
        // 自定义目录同样去掉前导 `/`，与默认路径的展示风格保持一致
        val parsed = treeUriToDisplayPath(treeUri).trimStart('/')
        return if (maxLength > 0) ellipsizeMiddle(parsed, maxLength) else parsed
    }

    /**
     * 把 SAF tree uri 解析成可读的绝对路径。
     *
     * ExternalStorageProvider 的 tree uri 形如
     * `content://com.android.externalstorage.documents/tree/primary%3AOmni%2FDownload`，
     * 其中 documentId 是 `primary:Omni/Download`。
     * 把 `primary:` 换成 `/` 即得 `/Omni/Download`。
     *
     * 解析不出来时退回原 uri，**不要**抛异常 —— 展示层不该因为
     * 一个第三方 provider 的奇怪 uri 而崩掉。
     */
    fun treeUriToDisplayPath(treeUri: String): String {
        val decoded = percentDecode(treeUri)

        val marker = "/tree/"
        val index = decoded.indexOf(marker)
        if (index < 0) return stripStorageRoot(decoded)

        val documentId = decoded.substring(index + marker.length)
        if (documentId.isBlank()) return "/"

        // 去掉可能存在的子路径（DownloadsProvider 会带 /document/... 尾巴）
        val clean = documentId.substringBefore("/document/")

        val colon = clean.indexOf(':')
        if (colon < 0) {
            // 没有卷前缀，例如 downloads provider 的 tree/downloads
            return "/$clean"
        }

        val volume = clean.substring(0, colon)
        val relative = clean.substring(colon + 1).trim('/')

        return when {
            volume.equals("primary", ignoreCase = true) ->
                if (relative.isEmpty()) "/" else "/$relative"

            // 可移动存储（SD 卡）的卷 id 是 UUID，没有可读的挂载名
            else -> if (relative.isEmpty()) "/$volume" else "/$volume/$relative"
        }
    }

    /** 去掉 `/storage/emulated/0` 前缀，让展示路径保持简短 */
    fun stripStorageRoot(path: String): String = when {
        path.startsWith("$EXTERNAL_STORAGE_ROOT/") ->
            path.removePrefix(EXTERNAL_STORAGE_ROOT)

        path == EXTERNAL_STORAGE_ROOT -> "/"

        else -> path
    }

    /**
     * 百分号解码（`%3A` → `:`，`%2F` → `/`）。
     *
     * 刻意**不用** `android.net.Uri.decode`：
     * - 它会把 `+` 当空格，语义不适合 document id
     * - 更重要：这里是纯字符串处理，不依赖 Android 框架，
     *   才能在 JVM 单元测试里直接跑（见 OmniPathsTest）
     *
     * 非法转义原样保留，不抛异常 —— 展示层不该因为奇怪 uri 而崩。
     */
    internal fun percentDecode(input: String): String {
        if (!input.contains('%')) return input

        val out = ByteArrayOutputStream(input.length)
        var index = 0
        while (index < input.length) {
            val ch = input[index]
            if (ch == '%' && index + 2 < input.length) {
                val hex = input.substring(index + 1, index + 3)
                val value = hex.toIntOrNull(radix = 16)
                if (value != null) {
                    out.write(value)
                    index += 3
                    continue
                }
            }
            // 非转义字符：按 UTF-8 写回
            out.write(ch.toString().toByteArray(Charsets.UTF_8))
            index++
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /**
     * 中间省略。
     *
     * 长路径的尾部（目录名）才是用户真正关心的信息，
     * 所以省略中间而不是结尾。
     *
     * 输出长度严格等于 [maxLength]（当原文更长时）：
     * 省略号占 1 个字符，剩下的预算前后平分。
     */
    fun ellipsizeMiddle(text: String, maxLength: Int): String {
        if (maxLength <= 0 || text.length <= maxLength) return text
        if (maxLength <= 1) return "…"

        val budget = maxLength - 1
        val head = budget / 2
        val tail = budget - head
        return text.take(head) + "…" + text.takeLast(tail)
    }
}
