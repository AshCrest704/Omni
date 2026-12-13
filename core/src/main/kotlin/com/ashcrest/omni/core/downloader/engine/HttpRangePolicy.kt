package com.ashcrest.omni.core.downloader.engine

import okhttp3.Response
import java.io.IOException

/**
 * HTTP Range 语义判定。
 *
 * ## 为什么抽成纯函数
 *
 * 断点续传的判定逻辑很容易写错，而一旦写错，表现是**文件静默损坏**
 * （用户打开才发现播放不了），不是崩溃。抽成无副作用的纯函数才能单测覆盖。
 */
object HttpRangePolicy {

    /** 服务器实际接受的区间 */
    data class Range(
        /** 是否真正接受了 Range 请求（false = 服务器忽略 Range，必须从 0 重下） */
        val accepted: Boolean,
        /** 文件总大小；未知为 -1 */
        val total: Long,
        /** 服务器认为「本地已下完」 */
        val complete: Boolean = false,
    )

    /**
     * 判定一次带 `Range: bytes=N-` 的响应。
     *
     * ## 四种情况
     *
     * | 状态码 | 含义 | 处理 |
     * |---|---|---|
     * | 200 | 服务器**忽略**了 Range，返回整个文件 | 从 0 重下（`accepted = false`） |
     * | 206 | 正常续传 | 校验区间起点是否等于本地已有字节数 |
     * | 416 | 本地已下完或超出范围 | 若 `total == existing` 视为完成 |
     * | 其它 | 异常 | 抛错 |
     *
     * @param existing 本地已下载的字节数
     */
    fun evaluate(response: Response, existing: Long): Range {
        val code = response.code

        // 服务器忽略 Range：返回整个文件。必须从头重下，否则会把整段
        // 内容追加到已有片段后面，文件直接损坏。
        if (code == 200) {
            val total = response.header("Content-Length")?.toLongOrNull() ?: -1L
            return Range(accepted = false, total = total)
        }

        // 416：本地已有字节数 >= 服务器上的文件大小
        if (code == 416) {
            val total = parseTotal(response.header("Content-Range"))
            if (existing > 0 && total != null && total == existing) {
                return Range(accepted = true, total = total, complete = true)
            }
            throw IOException("续传区间无效，需从头重新下载")
        }

        if (code != 206) {
            throw IOException("服务器返回异常状态（HTTP $code）")
        }

        val contentRange = response.header("Content-Range")
            ?: throw IOException("服务器未返回 Content-Range，无法校验续传区间")

        val match = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").matchEntire(contentRange.trim())
            ?: throw IOException("Content-Range 格式异常：$contentRange")

        val start = match.groupValues[1].toLongOrNull()
            ?: throw IOException("Content-Range 起始位置无法解析")
        val end = match.groupValues[2].toLongOrNull()
            ?: throw IOException("Content-Range 结束位置无法解析")
        val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()

        // 起点必须与本地已有字节数严格相等，否则拼出来的文件是错位的
        if (start != existing) {
            throw IOException("续传区间与本地片段不一致（期望 $existing，实际 $start），需从头重新下载")
        }
        if (end < start) {
            throw IOException("Content-Range 区间非法：$contentRange")
        }
        if (total != null && total <= end) {
            throw IOException("Content-Range 总长与区间矛盾：$contentRange")
        }

        // Content-Length 必须等于区间长度，否则说明中间有代理改写了内容
        val contentLength = response.header("Content-Length")?.toLongOrNull()
        if (contentLength != null && contentLength >= 0 && contentLength != end - start + 1) {
            throw IOException("响应长度与续传区间不符，需从头重新下载")
        }

        return Range(accepted = true, total = total ?: -1L)
    }

    private fun parseTotal(contentRange: String?): Long? {
        if (contentRange == null) return null
        val totalPart = contentRange.substringAfterLast('/', "").trim()
        return totalPart.takeIf { it.isNotEmpty() && it != "*" }?.toLongOrNull()
    }
}

/**
 * 传输实体校验。
 *
 * ## 为什么需要
 *
 * CDN 的直链可能在中途换了文件（重新转码、切片替换），
 * 此时续传拿到的是「新文件的后半段」，拼起来就是坏文件。
 * 用 ETag / Last-Modified 做实体指纹校验能挡住这类问题。
 */
object TransferPolicy {

    /** 强 ETag（非弱校验、带引号）才算可靠的实体指纹 */
    fun strongTag(value: String?): String? = value?.takeIf {
        it.length >= 2 && it.startsWith('"') && it.endsWith('"') && !it.startsWith("W/")
    }

    /** 取实体指纹：优先强 ETag，退回 Last-Modified */
    fun validatorOf(response: Response): String =
        strongTag(response.header("ETag"))
            ?: response.header("Last-Modified").orEmpty()

    /**
     * 续传前校验实体未变。
     *
     * @throws IOException 实体已改变
     */
    fun validateResume(existing: Long, expected: String?, actual: String?, code: Int) {
        if (existing <= 0) return
        if (code !in setOf(206, 416)) return
        if (expected.isNullOrBlank() || actual != expected) {
            throw IOException("媒体实体已改变或无法确认，需从头重新下载")
        }
    }

    /**
     * 判断响应体是不是「网页/错误信息」而不是媒体流。
     *
     * ## 这是最重要的一道防线
     *
     * CDN 在签名过期或风控时**不返回错误码**，而是返回 200 + 一段 HTML
     * （登录页、验证页）。不拦住的话，这段 HTML 会被原样写进 .mp4 文件，
     * 用户得到的是「能下载、能保存、打不开」的文件 —— 最差的用户体验。
     */
    fun looksLikeMarkup(contentType: String?): Boolean {
        val type = contentType?.lowercase().orEmpty()
        return type.contains("text/html") ||
            type.contains("application/json") ||
            type.contains("application/xml") ||
            type.contains("text/xml") ||
            type.contains("text/plain")
    }

    /** 文件头魔数校验：确认落盘内容真的是媒体，而不是错误页 */
    fun hasValidMediaHeader(head: ByteArray): Boolean {
        if (head.size < 12) return false

        // HTML / XML / JSON 的文本特征
        val prefix = String(head, 0, minOf(head.size, 64), Charsets.ISO_8859_1).trimStart().lowercase()
        if (prefix.startsWith("<!doctype") || prefix.startsWith("<html") ||
            prefix.startsWith("<?xml") || prefix.startsWith("{") || prefix.startsWith("[")
        ) {
            return false
        }
        if (prefix.startsWith("#extm3u")) return false // HLS 清单，不是媒体本体

        // MP4 / MOV: 第 4~7 字节是 'ftyp'
        if (head.size >= 8) {
            val ftyp = String(head, 4, 4, Charsets.ISO_8859_1)
            if (ftyp == "ftyp" || ftyp == "moov" || ftyp == "mdat") return true
        }

        // WebM / MKV: EBML 头 0x1A45DFA3
        if (head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
        ) {
            return true
        }

        // FLV
        if (head[0] == 'F'.code.toByte() && head[1] == 'L'.code.toByte() &&
            head[2] == 'V'.code.toByte()
        ) {
            return true
        }

        // JPEG
        if (head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte()) return true

        // PNG
        if (head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte()
        ) {
            return true
        }

        // GIF
        if (head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte()
        ) {
            return true
        }

        // WebP: "RIFF....WEBP"
        if (head.size >= 12 &&
            head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte() &&
            head[8] == 'W'.code.toByte() && head[9] == 'E'.code.toByte() &&
            head[10] == 'B'.code.toByte() && head[11] == 'P'.code.toByte()
        ) {
            return true
        }

        // MP3: ID3 头 或 帧同步
        if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() &&
            head[2] == '3'.code.toByte()
        ) {
            return true
        }
        if (head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0) return true

        // M4A/AAC: ftyp 已在上面覆盖；ADTS 同步字 0xFFF
        if (head[0] == 0xFF.toByte() && (head[1].toInt() and 0xF0) == 0xF0) return true

        // 无法识别：宁可放行也不误杀（部分平台用自定义容器）
        return true
    }
}

/**
 * 分片计划。
 *
 * 把 [total] 字节切成 [count] 段，每段左闭右闭。
 * 最后一段吸收余数，保证所有段长度之和严格等于 total。
 */
object ChunkPlanner {

    /** 单片最小字节数：小于 8 MiB 的文件分片得不偿失（建连开销 > 并行收益） */
    const val MIN_PARALLEL_BYTES = 8L * 1024 * 1024

    /**
     * 分片数上限。
     *
     * 设置页「单文件分片」的最高档就是 16，`DownloadManager.resolveThreads`
     * 直接引用这个常量，避免「UI 显示 16 片、实际只切 8 片」的两套上限。
     */
    const val MAX_PARTS = 16

    data class Part(val index: Int, val start: Long, val end: Long) {
        val length: Long get() = end - start + 1
    }

    /**
     * 生成分片计划。
     *
     * @return 空列表表示「不分片，走串行」
     */
    fun plan(total: Long, count: Int): List<Part> {
        if (total <= 0 || count <= 1) return emptyList()
        if (total < MIN_PARALLEL_BYTES) return emptyList()

        val n = count.coerceIn(1, MAX_PARTS)
        // 向上取整，保证 n 段能覆盖 total
        val chunk = (total - 1) / n + 1

        return (0 until n).map { i ->
            val start = i * chunk
            val end = minOf(total - 1, start + chunk - 1)
            Part(index = i, start = start, end = end)
        }.filter { it.start <= it.end }
    }
}
