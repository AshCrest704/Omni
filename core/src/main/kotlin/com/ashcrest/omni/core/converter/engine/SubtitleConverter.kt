package com.ashcrest.omni.core.converter.engine

import com.ashcrest.omni.core.common.native.OmniNative
import java.io.File

/**
 * 字幕 / 歌词互转：SRT、WebVTT、ASS、LRC。
 *
 * ## 统一模型：cue
 *
 * 四种格式内部结构差异很大（SRT 是序号+时间轴+文本，ASS 有样式头，
 * LRC 只有起始时间），但**语义完全一致**：一段有起止时间（LRC 只有起始）
 * 的文本。所以先全部解析成 [Cue] 列表，再按目标格式写出 —— 加一种新格式
 * 只需要多两个函数（parse / write），不必改 N×N 条转换路径。
 *
 * ## 能力边界（诚实说明）
 *
 * - **只搬文本与时间轴**。ASS 的特效标签（`{\pos(...)}`、卡拉 OK、
 *   字体样式）、VTT 的 cue 设置、SRT 的坐标全都不保留。
 * - LRC 没有结束时间，转出时按「下一句开始」补齐；最后一句给 5 秒。
 * - 格式识别靠扩展名，不看内容 —— 字幕文件扩展名普遍可信。
 */
object SubtitleConverter {

    /** 一段字幕：起止时间（毫秒）与文本（多行用 `\n` 分隔） */
    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    /** 支持的字幕扩展名 */
    val SUPPORTED = listOf("srt", "vtt", "ass", "ssa", "lrc")

    /**
     * 是否启用 Rust 字幕后端。
     *
     * 默认**开启**：字幕是纯文本 CPU 密集解析，实测收益明显（见 `docs/RUST_MIGRATION.md`）。
     * 与压缩包不同 —— 那个瓶颈在 IO，这个在 CPU，符合「只迁移有收益的部分」原则。
     *
     * 置为 false 可强制走 Kotlin 实现（用于 A/B 与紧急回退）。
     */
    @Volatile
    var useNativeBackend: Boolean = true


    /**
     * 转换字幕文件。
     *
     * ## 后端选择
     *
     * 原生可用时走 Rust（纯文本解析是 CPU 密集型，实测有明显收益）；
     * 原生不可用或返回 null 时**回退 Kotlin 实现**，语义完全一致。
     *
     * @param fromExt 源扩展名（小写、不含点）
     * @param toExt 目标扩展名
     * @return 转换后的文本内容（由调用方负责落盘）
     */
    fun convert(source: File, fromExt: String, toExt: String): String {
        val raw = source.readText(Charsets.UTF_8).removePrefix("\uFEFF")

        // 原生优先：失败或不可用时静默回退（两条路径输出一致，由差分测试保证）
        if (useNativeBackend) {
            OmniNative.convertSubtitle(raw, fromExt.lowercase(), toExt.lowercase())?.let { return it }
        }

        val cues = when (fromExt.lowercase()) {
            "srt", "vtt" -> parseSrtOrVtt(raw)
            "ass", "ssa" -> parseAss(raw)
            "lrc" -> parseLrc(raw)
            else -> throw IllegalArgumentException("不支持的字幕格式：$fromExt")
        }
        if (cues.isEmpty()) throw IllegalArgumentException("字幕里没有可识别的字幕段")

        return when (toExt.lowercase()) {
            "srt" -> writeSrt(cues, vtt = false)
            "vtt" -> writeSrt(cues, vtt = true)
            "ass", "ssa" -> writeAss(cues)
            "lrc" -> writeLrc(cues)
            "txt" -> cues.joinToString("\n") { it.text }
            else -> throw IllegalArgumentException("不支持的字幕目标：$toExt")
        }
    }

    // ------------------------------------------------------------------ 解析

    /**
     * SRT 与 WebVTT 共用一套解析。
     *
     * 两者差别只在：VTT 有 `WEBVTT` 头、时间用 `.` 作小数分隔、时间轴偶见
     * `MM:SS.mmm`（省略小时）。这里对三处都做兼容，因此一个函数够用。
     */
    private fun parseSrtOrVtt(text: String): List<Cue> {
        val cues = mutableListOf<Cue>()
        // 时间轴行：00:00:01,000 --> 00:00:04,000（或 VTT 的 . 与省略小时）
        val timeLine = Regex(
            """(\d{1,2}:)?(\d{1,2}):(\d{1,2})[.,](\d{1,3})\s*-->\s*(\d{1,2}:)?(\d{1,2}):(\d{1,2})[.,](\d{1,3})""",
        )
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val m = timeLine.find(lines[i])
            if (m == null) {
                i++
                continue
            }
            val g = m.groupValues
            val start = clock(g[1], g[2], g[3], g[4])
            val end = clock(g[5], g[6], g[7], g[8])
            // 时间轴之后的连续非空行是文本
            val body = StringBuilder()
            i++
            while (i < lines.size && lines[i].isNotBlank()) {
                if (body.isNotEmpty()) body.append('\n')
                body.append(lines[i].trimEnd())
                i++
            }
            if (body.isNotBlank()) cues += Cue(start, end, body.toString())
        }
        return cues
    }

    /** ASS/SSA：只取 `[Events]` 段的 `Dialogue:` 行 */
    private fun parseAss(text: String): List<Cue> {
        val cues = mutableListOf<Cue>()
        var inEvents = false
        // 默认字段顺序（Format 行会覆盖）
        var textIndex = 9
        for (line in text.lines()) {
            val trimmed = line.trim()
            when {
                trimmed.equals("[Events]", ignoreCase = true) -> inEvents = true
                trimmed.startsWith("[") -> inEvents = false
                inEvents && trimmed.startsWith("Format:", ignoreCase = true) -> {
                    val fields = trimmed.substringAfter(':').split(',').map { it.trim().lowercase() }
                    val idx = fields.indexOf("text")
                    if (idx >= 0) textIndex = idx
                }
                inEvents && trimmed.startsWith("Dialogue:", ignoreCase = true) -> {
                    // 只有前 9 个字段是固定的，Text 里可能含逗号 —— 必须限量分割
                    val payload = trimmed.substringAfter(':').trim()
                    val parts = payload.split(',', limit = textIndex + 1)
                    if (parts.size <= textIndex) continue
                    val start = assTime(parts[1].trim()) ?: continue
                    val end = assTime(parts[2].trim()) ?: continue
                    // 去掉 ASS 特效标签 {\...}
                    val body = parts[textIndex]
                        .replace(Regex("""\{[^}]*\}"""), "")
                        .replace("\\N", "\n")
                        .replace("\\n", "\n")
                        .trim()
                    if (body.isNotBlank()) cues += Cue(start, end, body)
                }
            }
        }
        return cues
    }

    /** LRC：每行 `[mm:ss.xx]歌词`，可多个时间标签；结束时间取下一句起始 */
    private fun parseLrc(text: String): List<Cue> {
        val tag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        val raw = mutableListOf<Pair<Long, String>>()
        for (line in text.lines()) {
            val times = tag.findAll(line).toList()
            if (times.isEmpty()) continue
            val body = line.substring(times.last().range.last + 1).trim()
            if (body.isEmpty()) continue
            for (t in times) {
                val g = t.groupValues
                val ms = g[1].toLong() * 60_000 + g[2].toLong() * 1_000 + fractionToMs(g[3])
                raw += ms to body
            }
        }
        raw.sortBy { it.first }
        return raw.mapIndexed { index, (start, body) ->
            // 最后一句没有「下一句」，给 5 秒
            val end = raw.getOrNull(index + 1)?.first ?: (start + 5_000)
            Cue(start, end, body)
        }
    }

    // ------------------------------------------------------------------ 写出

    private fun writeSrt(cues: List<Cue>, vtt: Boolean): String = buildString {
        if (vtt) append("WEBVTT\n\n")
        cues.forEachIndexed { index, cue ->
            // VTT 不需要序号，SRT 需要
            if (!vtt) append(index + 1).append('\n')
            append(stamp(cue.startMs, if (vtt) '.' else ',')).append(" --> ")
            append(stamp(cue.endMs, if (vtt) '.' else ',')).append('\n')
            append(cue.text).append('\n')
            append('\n')
        }
    }

    private fun writeAss(cues: List<Cue>): String = buildString {
        // 最小可用的 ASS 头：只需要 Script Info 与固定字段顺序的 Events
        append("[Script Info]\n")
        append("ScriptType: v4.00+\n")
        append("PlayResX: 1920\n")
        append("PlayResY: 1080\n")
        append("WrapStyle: 0\n\n")
        append("[V4+ Styles]\n")
        append("Format: Name, Fontname, Fontsize, PrimaryColour, BackColour, Bold, Italic, ")
        append("Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, ")
        append("Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n")
        append("Style: Default,Source Han Sans,64,&H00FFFFFF,&H00000000,0,0,0,0,100,100,0,0,")
        append("1,2,0,2,20,20,20,1\n\n")
        append("[Events]\n")
        append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
        cues.forEach { cue ->
            append("Dialogue: 0,")
            append(assStamp(cue.startMs)).append(',')
            append(assStamp(cue.endMs)).append(',')
            append("Default,,0,0,0,,")
            // 换行在 ASS 里是 \N
            append(cue.text.replace("\n", "\\N"))
            append('\n')
        }
    }

    private fun writeLrc(cues: List<Cue>): String = buildString {
        cues.forEach { cue ->
            append('[').append(lrcStamp(cue.startMs)).append(']')
            append(cue.text.replace("\n", " "))
            append('\n')
        }
    }

    // ------------------------------------------------------------------ 时间工具

    private fun clock(h: String?, m: String, s: String, frac: String): Long {
        // h 可为 null（VTT 允许省略小时段）
        val hours = h?.trimEnd(':')?.toLongOrNull() ?: 0L
        return hours * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1_000 + fractionToMs(frac)
    }

    /** `.` 后的数字按位数折算：`5` → 500ms，`05` → 50ms，`005` → 5ms */
    private fun fractionToMs(frac: String): Long {
        if (frac.isEmpty()) return 0L
        val padded = frac.padEnd(3, '0').take(3)
        return padded.toLongOrNull() ?: 0L
    }

    /** `01:23:45,678` */
    private fun stamp(ms: Long, sep: Char): String {
        val h = ms / 3_600_000
        val m = (ms % 3_600_000) / 60_000
        val s = (ms % 60_000) / 1_000
        val milli = ms % 1_000
        return "%02d:%02d:%02d%c%03d".format(h, m, s, sep, milli)
    }

    /** ASS 用 `H:MM:SS.cc`（百分秒） */
    private fun assStamp(ms: Long): String {
        val h = ms / 3_600_000
        val m = (ms % 3_600_000) / 60_000
        val s = (ms % 60_000) / 1_000
        val cs = (ms % 1_000) / 10
        return "%d:%02d:%02d.%02d".format(h, m, s, cs)
    }

    /** ASS 时间戳解析：`H:MM:SS.cc` */
    private fun assTime(s: String): Long? {
        val m = Regex("""(\d+):(\d{1,2}):(\d{1,2})[.:](\d{1,3})""").find(s) ?: return null
        val g = m.groupValues
        return g[1].toLong() * 3_600_000 + g[2].toLong() * 60_000 +
            g[3].toLong() * 1_000 + fractionToMs(g[4])
    }

    /** LRC 用 `mm:ss.xx` */
    private fun lrcStamp(ms: Long): String {
        val m = ms / 60_000
        val s = (ms % 60_000) / 1_000
        val cs = (ms % 1_000) / 10
        return "%02d:%02d.%02d".format(m, s, cs)
    }
}
