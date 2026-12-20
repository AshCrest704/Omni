package com.ashcrest.omni.app.native

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ashcrest.omni.core.common.native.OmniNative
import com.ashcrest.omni.core.converter.engine.SubtitleConverter
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 字幕转换的设备端差分测试与性能对照。
 *
 * 用 `SubtitleConverter.useNativeBackend` 开关，对**同一份输入**分别走
 * Rust 与 Kotlin 两条真实生产路径，比较输出与耗时。
 */
@RunWith(AndroidJUnit4::class)
class SubtitleNativeTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var savedFlag = true

    @Before
    fun setUp() {
        assumeTrue(
            "当前设备无法加载 arm64 原生库（${OmniNative.unavailableReason}），跳过字幕测试",
            OmniNative.isAvailable,
        )
        savedFlag = SubtitleConverter.useNativeBackend
    }

    @After
    fun tearDown() {
        SubtitleConverter.useNativeBackend = savedFlag
    }

    private fun dir(): File = File(context.cacheDir, "sub-test").apply { mkdirs() }

    private fun srt(cues: Int): String = buildString {
        repeat(cues) { i ->
            append(i + 1).append('\n')
            val s = i * 3
            append("%02d:%02d:%02d,000 --> %02d:%02d:%02d,500\n".format(
                s / 3600, (s % 3600) / 60, s % 60,
                (s + 2) / 3600, ((s + 2) % 3600) / 60, (s + 2) % 60,
            ))
            append("第 ").append(i).append(" 句字幕 with English\n\n")
        }
    }

    /** 用给定后端转换文本（写入临时文件，走真实生产入口）。 */
    private fun convertWith(text: String, from: String, to: String, native: Boolean): String {
        SubtitleConverter.useNativeBackend = native
        val f = File(dir(), "s-${System.nanoTime()}.$from").apply { writeText(text) }
        try {
            return SubtitleConverter.convert(f, from, to)
        } finally {
            f.delete()
        }
    }

    private fun assertSame(name: String, input: String, from: String, to: String) {
        val kotlinOut = convertWith(input, from, to, native = false)
        val rustOut = convertWith(input, from, to, native = true)
        assertEquals("$name：Rust 与 Kotlin 输出应逐字节一致", kotlinOut, rustOut)
    }

    // ---------------------------------------------------------------- 差分

    @Test
    fun srt转vtt一致() {
        assertSame(
            "srt→vtt",
            "1\n00:00:01,000 --> 00:00:04,500\nHello\n\n2\n00:00:05,000 --> 00:00:08,000\nWorld\n",
            "srt", "vtt",
        )
    }

    @Test
    fun srt转ass一致() {
        assertSame("srt→ass", "1\n00:00:01,230 --> 00:00:04,560\nText\n", "srt", "ass")
    }

    @Test
    fun vtt省略小时一致() {
        assertSame("vtt→srt", "WEBVTT\n\n01:30.000 --> 01:33.000\nShort\n", "vtt", "srt")
    }

    @Test
    fun lrc转srt一致() {
        assertSame("lrc→srt", "[00:01.00]A\n[00:05.00]B\n[00:09.00]C\n", "lrc", "srt")
    }

    @Test
    fun ass转srt一致() {
        assertSame(
            "ass→srt",
            "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
                "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,L1\\NL2\n",
            "ass", "srt",
        )
    }

    @Test
    fun txt输出一致() {
        assertSame(
            "srt→txt",
            "1\n00:00:01,000 --> 00:00:02,000\nA\n\n2\n00:00:03,000 --> 00:00:04,000\nB\n",
            "srt", "txt",
        )
    }

    @Test
    fun 大文件差分() {
        assertSame("大文件 srt→ass", srt(5_000), "srt", "ass")
    }

    @Test
    fun 带样式标签的ass转换一致() {
        assertSame(
            "ass with tags",
            "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
                "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\\i1}styled{\\i0} text\n",
            "ass", "srt",
        )
    }

    // ---------------------------------------------------------------- 错误语义

    @Test
    fun 空字幕两条路径都报错() {
        val k = runCatching { convertWith("   \n\n", "srt", "vtt", native = false) }.exceptionOrNull()
        val r = runCatching { convertWith("   \n\n", "srt", "vtt", native = true) }.exceptionOrNull()
        assertTrue("Kotlin 应报错", k is IllegalArgumentException)
        assertTrue("Rust 路径失败后回退 Kotlin，也应报错", r is IllegalArgumentException)
    }

    // ---------------------------------------------------------------- 性能

    @Test
    fun 字幕转换性能对照() {
        val text = srt(5_000)
        println("[perf] 字幕输入：5000 条，${"%.1f".format(text.length / 1024.0 / 1024.0)} MB")

        fun bench(native: Boolean, label: String): Long {
            // warmup
            convertWith(text, "srt", "ass", native)
            val t0 = System.nanoTime()
            repeat(2) { convertWith(text, "srt", "ass", native) }
            val per = (System.nanoTime() - t0) / 2
            println("[perf] srt→ass $label: ${per / 1_000_000.0} ms")
            return per
        }

        val k = bench(false, "Kotlin")
        val r = bench(true, "Rust")
        println("[perf] 加速比: ${"%.2f".format(k.toDouble() / r.toDouble())}x")
        assertTrue("Rust 不应离谱慢", r < k * 10)
    }
}
