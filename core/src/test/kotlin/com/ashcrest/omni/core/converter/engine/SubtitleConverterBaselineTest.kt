package com.ashcrest.omni.core.converter.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 字幕转换的正确性基线。
 *
 * 迁移 Rust 或修改实现时，这些语义必须保持不变。
 */
class SubtitleConverterBaselineTest {

    private fun temp(name: String, content: String, block: (File) -> Unit) {
        val dir = File(System.getProperty("java.io.tmpdir"), "omni-sub-test").apply { mkdirs() }
        val f = File(dir, name)
        f.writeText(content, Charsets.UTF_8)
        try {
            block(f)
        } finally {
            f.delete()
        }
    }

    @Test
    fun `srt 转 vtt 保留时间轴与文本`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,500
            Hello world

            2
            00:00:05,000 --> 00:00:08,000
            第二句
        """.trimIndent()
        temp("a.srt", srt) { f ->
            val vtt = SubtitleConverter.convert(f, "srt", "vtt")
            assertTrue("应有 WEBVTT 头", vtt.startsWith("WEBVTT"))
            assertTrue("应有 . 分隔毫秒", vtt.contains("00:00:01.000 --> 00:00:04.500"))
            assertTrue(vtt.contains("Hello world"))
            assertTrue(vtt.contains("第二句"))
        }
    }

    @Test
    fun `srt 转 ass 保留时间精度`() {
        val srt = "1\n00:00:01,230 --> 00:00:04,560\nText\n"
        temp("b.srt", srt) { f ->
            val ass = SubtitleConverter.convert(f, "srt", "ass")
            assertTrue(ass.contains("[Events]"))
            // ASS 用百分秒：1.230s → 0:00:01.23
            assertTrue("应保留到百分秒：$ass", ass.contains("0:00:01.23"))
            assertTrue(ass.contains("0:00:04.56"))
        }
    }

    @Test
    fun `vtt 省略小时段也能解析`() {
        val vtt = """
            WEBVTT

            01:30.000 --> 01:33.000
            短格式时间
        """.trimIndent()
        temp("c.vtt", vtt) { f ->
            val srt = SubtitleConverter.convert(f, "vtt", "srt")
            assertTrue("应补全小时位：$srt", srt.contains("00:01:30,000"))
            assertTrue(srt.contains("短格式时间"))
        }
    }

    @Test
    fun `lrc 转 srt 用下一句起始补齐结束时间`() {
        val lrc = """
            [00:01.00]第一句
            [00:05.00]第二句
            [00:09.00]最后一句
        """.trimIndent()
        temp("d.lrc", lrc) { f ->
            val srt = SubtitleConverter.convert(f, "lrc", "srt")
            assertTrue("第一句结束应为 00:05", srt.contains("00:00:01,000 --> 00:00:05,000"))
            // 最后一句补 5 秒
            assertTrue("最后一句应补 5 秒：$srt", srt.contains("00:00:09,000 --> 00:00:14,000"))
        }
    }

    @Test
    fun `ass 多行文本用 N 换行`() {
        val ass = """
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,第一行\N第二行
        """.trimIndent()
        temp("e.ass", ass) { f ->
            val srt = SubtitleConverter.convert(f, "ass", "srt")
            assertTrue("应转换为真实换行：$srt", srt.contains("第一行\n第二行"))
        }
    }

    @Test
    fun `空字幕明确报错`() {
        temp("f.srt", "   \n\n") { f ->
            val e = runCatching { SubtitleConverter.convert(f, "srt", "vtt") }.exceptionOrNull()
            assertTrue("应报错", e is IllegalArgumentException)
            assertTrue(e!!.message!!.contains("没有可识别"))
        }
    }

    @Test
    fun `未知格式明确报错`() {
        temp("g.srt", "1\n00:00:01,000 --> 00:00:02,000\nx\n") { f ->
            val e = runCatching { SubtitleConverter.convert(f, "srt", "docx") }.exceptionOrNull()
            assertTrue(e is IllegalArgumentException)
        }
    }

    @Test
    fun `txt 输出只保留文本`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nA\n\n2\n00:00:03,000 --> 00:00:04,000\nB\n"
        temp("h.srt", srt) { f ->
            assertEquals("A\nB", SubtitleConverter.convert(f, "srt", "txt"))
        }
    }
}
