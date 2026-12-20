package com.ashcrest.omni.core.converter.engine

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 数据转换的性能基线（非严格基准，仅用于 Rust 迁移前后的量级对照）。
 *
 * 不强制断言绝对耗时（CI 机器差异大），只在明显异常时失败；
 * 实际数据通过 `println` 输出，供记录到性能报告。
 */
class DataConverterPerfBaselineTest {

    private fun makeJson(rows: Int): String =
        buildString {
            append('[')
            repeat(rows) { i ->
                if (i > 0) append(',')
                append("""{"id":$i,"name":"item-$i","size":${i * 17},"active":${i % 2 == 0}}""")
            }
            append(']')
        }

    private fun measure(label: String, block: () -> Unit): Long {
        // 预热一次，降低 JIT 干扰
        block()
        val start = System.nanoTime()
        val repeats = 3
        repeat(repeats) { block() }
        val perRun = (System.nanoTime() - start) / repeats
        println("[perf] $label: ${perRun / 1_000_000.0} ms/run")
        return perRun
    }

    @Test
    fun `json 转 csv 大文件基线`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "omni-perf").apply { mkdirs() }
        val rows = 20_000
        val src = File(dir, "big.json").apply { writeText(makeJson(rows), Charsets.UTF_8) }
        val sizeMb = src.length() / 1024.0 / 1024.0
        println("[perf] 输入：$rows 行，${"%.2f".format(sizeMb)} MB")

        try {
            val ns = measure("json→csv") { DataConverter.convert(src, "json", "csv") }
            // 明显异常保护：20k 行超过 30 秒说明退化
            assertTrue("json→csv 耗时异常：${ns / 1_000_000} ms", ns < 30_000_000_000L)
        } finally {
            src.delete()
        }
    }

    @Test
    fun `jsonl 转 json 基线`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "omni-perf").apply { mkdirs() }
        val rows = 20_000
        val lines = (0 until rows).joinToString("\n") {
            """{"id":$it,"name":"item-$it"}"""
        }
        val src = File(dir, "big.jsonl").apply { writeText(lines, Charsets.UTF_8) }
        try {
            val ns = measure("jsonl→json") { DataConverter.convert(src, "jsonl", "json") }
            assertTrue("jsonl→json 耗时异常：${ns / 1_000_000} ms", ns < 30_000_000_000L)
        } finally {
            src.delete()
        }
    }
}
