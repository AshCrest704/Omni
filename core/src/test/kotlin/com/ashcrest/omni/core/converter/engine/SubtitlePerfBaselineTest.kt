package com.ashcrest.omni.core.converter.engine

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 字幕转换的性能基线（JVM，非严格基准）。
 *
 * 目的：判断「字幕整文件读入」是否值得做流式改造。
 * 真实字幕文件通常 200 KB–5 MB；如果在这个量级上转换耗时是毫秒级，
 * 那么迁移 Rust 属于「为了用 Rust 而用」，按文档原则应放弃。
 */
class SubtitlePerfBaselineTest {

    private fun makeSrt(cues: Int): String = buildString {
        repeat(cues) { i ->
            append(i + 1).append('\n')
            val startSec = i * 3
            append(stamp(startSec)).append(" --> ").append(stamp(startSec + 2)).append('\n')
            append("第 ").append(i).append(" 句字幕，包含一些中文字符与 English words.\n\n")
        }
    }

    private fun stamp(totalSec: Int): String {
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return "%02d:%02d:%02d,000".format(h, m, s)
    }

    private fun measure(label: String, block: () -> Unit): Long {
        block() // warmup
        val t0 = System.nanoTime()
        repeat(3) { block() }
        val per = (System.nanoTime() - t0) / 3
        println("[perf] $label: ${per / 1_000_000.0} ms/run")
        return per
    }

    @Test
    fun `srt 解析转换性能（2000 条，典型电影字幕）`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "omni-sub-perf").apply { mkdirs() }
        val src = File(dir, "movie.srt").apply { writeText(makeSrt(2_000), Charsets.UTF_8) }
        val kb = src.length() / 1024.0
        println("[perf] 输入：2000 条，${"%.1f".format(kb)} KB")
        try {
            val ns = measure("srt→vtt") { SubtitleConverter.convert(src, "srt", "vtt") }
            assertTrue("应在合理范围", ns < 10_000_000_000L)
        } finally {
            src.delete()
        }
    }

    @Test
    fun `srt 解析转换性能（50000 条，超大字幕）`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "omni-sub-perf").apply { mkdirs() }
        val src = File(dir, "huge.srt").apply { writeText(makeSrt(50_000), Charsets.UTF_8) }
        val mb = src.length() / 1024.0 / 1024.0
        println("[perf] 输入：50000 条，${"%.1f".format(mb)} MB")
        try {
            val ns = measure("srt→ass") { SubtitleConverter.convert(src, "srt", "ass") }
            assertTrue("应在合理范围", ns < 30_000_000_000L)
        } finally {
            src.delete()
        }
    }

    @Test
    fun `ass 解析转换性能（5000 条）`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "omni-sub-perf").apply { mkdirs() }
        val ass = buildString {
            append("[Script Info]\nTitle: t\n\n[V4+ Styles]\nFormat: Name\nStyle: Default\n\n[Events]\n")
            append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
            repeat(5_000) { i ->
                val s = i * 3
                append("Dialogue: 0,").append(assStamp(s)).append(',').append(assStamp(s + 2))
                    .append(",Default,,0,0,0,,{\\i1}第 ").append(i).append(" 句{\\i0} with style\n")
            }
        }
        val src = File(dir, "movie.ass").apply { writeText(ass, Charsets.UTF_8) }
        println("[perf] 输入：5000 条 ASS，${"%.1f".format(src.length() / 1024.0)} KB")
        try {
            val ns = measure("ass→srt") { SubtitleConverter.convert(src, "ass", "srt") }
            assertTrue("应在合理范围", ns < 10_000_000_000L)
        } finally {
            src.delete()
        }
    }

    private fun assStamp(totalSec: Int): String {
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return "%d:%02d:%02d.00".format(h, m, s)
    }
}
