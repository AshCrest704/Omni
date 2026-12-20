package com.ashcrest.omni.app.native

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ashcrest.omni.core.common.native.OmniNative
import com.ashcrest.omni.core.converter.engine.DataConverter
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rust 流式数据引擎的**差分测试**（instrumented，需真机/模拟器）。
 *
 * 对同一份输入，比较：
 * - 旧实现：`DataConverter.convert(source, from, to)`（整文件进内存）
 * - 新实现：`OmniNative.convertData`（逐记录流式，Rust）
 *
 * 两者输出必须**字节级一致**。这是阶段 2 的核心验收：性能提升不能改变
 * 任何一个字节的结果（开发文档 6.6 / 14.3）。
 *
 * 原型库只打 arm64；无翻译层的 x86_64 模拟器上自动跳过。
 */
@RunWith(AndroidJUnit4::class)
class RustDataDiffTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun requireNative() {
        assumeTrue(
            "当前设备无法加载 arm64 原生库（${OmniNative.unavailableReason}），跳过差分测试",
            OmniNative.isAvailable,
        )
    }

    private fun dir(): File = File(context.cacheDir, "rust-diff").apply { mkdirs() }

    private fun checkDiff(name: String, input: String, from: String, to: String, pretty: Boolean) {
        val src = File(dir(), "$name.in").apply { writeText(input, Charsets.UTF_8) }
        val kotlinOut = DataConverter.convert(src, from, to)

        val rustOut = File(dir(), "$name.rust.out")
        src.inputStream().use { ins ->
            rustOut.outputStream().use { outs ->
                val n = OmniNative.convertData(
                    input = ins,
                    output = outs,
                    toJson = (to == "json"),
                    pretty = pretty,
                )
                assertTrue("处理记录数应 > 0：$name", n > 0)
            }
        }
        try {
            assertEquals("Rust 与 Kotlin 输出不一致：$name", kotlinOut, rustOut.readText(Charsets.UTF_8))
        } finally {
            listOf(src, rustOut).forEach { runCatching { it.delete() } }
        }
    }

    @Test
    fun jsonl转json_紧凑() {
        checkDiff(
            "jsonl-compact",
            "{\"id\":1,\"name\":\"a\"}\n{\"id\":2,\"tags\":[1,2],\"nested\":{\"x\":true}}\n",
            from = "jsonl", to = "json", pretty = true,
        )
    }

    @Test
    fun jsonl转json_美化() {
        checkDiff(
            "jsonl-pretty",
            "{\"id\":1,\"name\":\"a\"}\n\n{\"id\":2,\"tags\":[1,2]}\n",
            from = "jsonl", to = "json", pretty = true,
        )
    }

    @Test
    fun jsonl转json_含转义与Unicode() {
        checkDiff(
            "jsonl-escapes",
            "{\"s\":\"a\\/b\",\"u\":\"\\u4e2d\\u6587\",\"q\":\"x\\\"y\\\\z\",\"emoji\":\"\\ud83d\\ude00\"}\n",
            from = "jsonl", to = "json", pretty = true,
        )
    }

    @Test
    fun jsonl转json_保留数字字面量() {
        checkDiff(
            "jsonl-numbers",
            "{\"a\":1.50,\"e\":1e3,\"neg\":-0.0,\"big\":12345678901234567890}\n",
            from = "jsonl", to = "json", pretty = true,
        )
    }

    @Test
    fun jsonl转json_顶层标量行() {
        checkDiff(
            "jsonl-scalars",
            "1\n\"two\"\ntrue\nnull\n[1,2]\n",
            from = "jsonl", to = "json", pretty = true,
        )
    }

    @Test
    fun jsonl转json_NDJSON别名() {
        checkDiff(
            "ndjson-alias",
            "{\"a\":1}\n{\"b\":2}\n",
            from = "ndjson", to = "json", pretty = true,
        )
    }

    @Test
    fun json转jsonl_数组展开() {
        checkDiff(
            "json-to-jsonl",
            "[ {\"a\": 1}, {\"b\": [1, 2]} ]",
            from = "json", to = "jsonl", pretty = false,
        )
    }

    @Test
    fun json转jsonl_标量元素与字符串() {
        checkDiff(
            "json-to-jsonl-scalars",
            "[1, \"two,three\", true, null, \"x]y\"]",
            from = "json", to = "jsonl", pretty = false,
        )
    }

    @Test
    fun json转jsonl_对象保持单行() {
        checkDiff(
            "json-to-jsonl-obj",
            "{\"a\": 1}",
            from = "json", to = "jsonl", pretty = false,
        )
    }

    @Test
    fun json转jsonl_空数组() {
        val src = File(dir(), "empty.in").apply { writeText("[]") }
        val kotlinOut = DataConverter.convert(src, "json", "jsonl")
        val rustOut = File(dir(), "empty.rust.out")
        src.inputStream().use { ins ->
            rustOut.outputStream().use { outs ->
                val n = OmniNative.convertData(ins, outs, toJson = false)
                assertEquals(0, n)
            }
        }
        try {
            assertEquals("空数组两边都产空串", kotlinOut, rustOut.readText(Charsets.UTF_8))
        } finally {
            listOf(src, rustOut).forEach { runCatching { it.delete() } }
        }
    }

    @Test
    fun 大文件差分_万条记录() {
        val sb = StringBuilder()
        repeat(10_000) { i ->
            sb.append("{\"id\":").append(i).append(",\"name\":\"item-").append(i)
                .append("\",\"ok\":").append(i % 2 == 0).append("}\n")
        }
        checkDiff("large-jsonl", sb.toString(), from = "jsonl", to = "json", pretty = true)
    }
}
