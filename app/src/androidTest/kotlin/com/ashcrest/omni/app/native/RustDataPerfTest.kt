package com.ashcrest.omni.app.native

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ashcrest.omni.core.common.native.OmniNative
import com.ashcrest.omni.core.converter.engine.DataConverter
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 阶段 2 的性能对照（instrumented，真实设备）。
 *
 * 只打印数据、不做严格阈值断言（CI 机器差异大）。目的是得到
 * 「同一份输入、旧 Kotlin 全量实现 vs 新 Rust 流式实现」的真实耗时与内存量级。
 */
@RunWith(AndroidJUnit4::class)
class RustDataPerfTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun requireNative() {
        assumeTrue(
            "当前设备无法加载 arm64 原生库（${OmniNative.unavailableReason}），跳过性能测试",
            OmniNative.isAvailable,
        )
    }

    private fun makeJsonl(rows: Int): String = buildString {
        repeat(rows) { i ->
            append("{\"id\":").append(i)
                .append(",\"name\":\"item-").append(i)
                .append("\",\"size\":").append(i * 17)
                .append(",\"active\":").append(i % 2 == 0)
                .append("}\n")
        }
    }

    private fun measureKotlin(src: File, from: String, to: String, repeats: Int): Long {
        repeat(1) { DataConverter.convert(src, from, to) } // warmup
        val t0 = System.nanoTime()
        repeat(repeats) { DataConverter.convert(src, from, to) }
        return (System.nanoTime() - t0) / repeats
    }

    private fun measureRust(src: File, toJson: Boolean, repeats: Int): Long {
        val dir = File(context.cacheDir, "perf")
        dir.mkdirs()
        fun once(): Long {
            val out = File(dir, "rust-perf.out")
            val t0 = System.nanoTime()
            src.inputStream().use { ins ->
                out.outputStream().use { outs ->
                    OmniNative.convertData(ins, outs, toJson = toJson, pretty = toJson)
                }
            }
            val dt = System.nanoTime() - t0
            out.delete()
            return dt
        }
        once() // warmup
        var total = 0L
        repeat(repeats) { total += once() }
        return total / repeats
    }

    @Test
    fun jsonl转json_性能对照() {
        val rows = 20_000
        val dir = File(context.cacheDir, "perf").apply { mkdirs() }
        val src = File(dir, "perf.jsonl").apply { writeText(makeJsonl(rows), Charsets.UTF_8) }
        val mb = src.length() / 1024.0 / 1024.0
        println("[perf] 输入：$rows 条，${"%.2f".format(mb)} MB")

        try {
            val k = measureKotlin(src, "jsonl", "json", repeats = 3)
            val r = measureRust(src, toJson = true, repeats = 3)
            println("[perf] jsonl→json  Kotlin(全量): ${k / 1_000_000.0} ms")
            println("[perf] jsonl→json  Rust(流式):  ${r / 1_000_000.0} ms")
            println("[perf] 加速比: ${"%.2f".format(k.toDouble() / r.toDouble())}x")
            assertTrue("Rust 结果不应慢到离谱", r < k * 10)
        } finally {
            src.delete()
        }
    }

    @Test
    fun json转jsonl_性能对照() {
        // 构造一个 JSON 数组输入
        val rows = 20_000
        val arr = buildString {
            append('[')
            repeat(rows) { i ->
                if (i > 0) append(',')
                append("{\"id\":").append(i).append(",\"name\":\"item-").append(i).append("\"}")
            }
            append(']')
        }
        val dir = File(context.cacheDir, "perf").apply { mkdirs() }
        val src = File(dir, "perf.json").apply { writeText(arr, Charsets.UTF_8) }
        try {
            val k = measureKotlin(src, "json", "jsonl", repeats = 3)
            val r = measureRust(src, toJson = false, repeats = 3)
            println("[perf] json→jsonl  Kotlin(全量): ${k / 1_000_000.0} ms")
            println("[perf] json→jsonl  Rust(流式):  ${r / 1_000_000.0} ms")
            println("[perf] 加速比: ${"%.2f".format(k.toDouble() / r.toDouble())}x")
            assertTrue("Rust 结果不应慢到离谱", r < k * 10)
        } finally {
            src.delete()
        }
    }
}
