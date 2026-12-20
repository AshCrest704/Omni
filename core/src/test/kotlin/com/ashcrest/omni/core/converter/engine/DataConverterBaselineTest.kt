package com.ashcrest.omni.core.converter.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 数据转换的正确性基线。
 *
 * 这些用例同时作为 Rust 实现（阶段 2）的对照基准：两种实现必须产出
 * 语义一致的结果，性能才有比较意义。
 */
class DataConverterBaselineTest {

    private fun withTemp(name: String, content: String, block: (File) -> Unit) {
        val dir = File(System.getProperty("java.io.tmpdir"), "omni-dataconv-test").apply { mkdirs() }
        val file = File(dir, name)
        file.writeText(content, Charsets.UTF_8)
        try {
            block(file)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `json 转 csv 保留表头与行数`() {
        withTemp(
            "in.json",
            """[{"name":"a","size":1},{"name":"b","size":2}]""",
        ) { src ->
            val csv = DataConverter.convert(src, "json", "csv")
            val lines = csv.trim().lines()
            assertEquals("name,size", lines[0])
            assertEquals(3, lines.size)
            assertTrue(csv.contains("a,1"))
            assertTrue(csv.contains("b,2"))
        }
    }

    @Test
    fun `jsonl 转 json 合成为数组`() {
        withTemp(
            "in.jsonl",
            """
            {"id":1}
            {"id":2}
            """.trimIndent(),
        ) { src ->
            val json = DataConverter.convert(src, "jsonl", "json")
            assertTrue(json.trimStart().startsWith("["))
            assertTrue(json.contains("\"id\": 1"))
            assertTrue(json.contains("\"id\": 2"))
        }
    }

    @Test
    fun `csv 转 json 生成对象数组`() {
        withTemp(
            "in.csv",
            """
            name,size
            a,1
            b,2
            """.trimIndent(),
        ) { src ->
            val json = DataConverter.convert(src, "csv", "json")
            assertTrue(json.contains("\"name\""))
            assertTrue(json.contains("\"a\""))
            assertTrue(json.contains("\"size\""))
        }
    }

    @Test
    fun `UTF-8 BOM 被剥离`() {
        withTemp("in.json", "\uFEFF{\"k\":\"v\"}") { src ->
            val out = DataConverter.convert(src, "json", "json")
            assertTrue(out.trimStart().startsWith("{"))
            assertTrue(out.contains("\"k\""))
        }
    }

    @Test
    fun `xml 转 json 保留嵌套结构`() {
        withTemp(
            "in.xml",
            """<?xml version="1.0"?><root><item id="1">a</item></root>""",
        ) { src ->
            val json = DataConverter.convert(src, "xml", "json")
            assertTrue(json.contains("item"))
            assertTrue(json.contains("\"1\"") || json.contains("1"))
        }
    }

    @Test
    fun `yaml 转 json 保留标量与列表`() {
        withTemp(
            "in.yaml",
            """
            name: omni
            tags:
              - a
              - b
            """.trimIndent(),
        ) { src ->
            val json = DataConverter.convert(src, "yaml", "json")
            assertTrue(json.contains("\"omni\""))
            assertTrue(json.contains("\"a\""))
            assertTrue(json.contains("\"b\""))
        }
    }

    @Test
    fun `非法输入抛出异常而不是静默产空`() {
        withTemp("in.json", "{ this is not json }") { src ->
            val failed = runCatching { DataConverter.convert(src, "json", "json") }.isFailure
            assertTrue("非法 JSON 应当失败", failed)
        }
    }
}
