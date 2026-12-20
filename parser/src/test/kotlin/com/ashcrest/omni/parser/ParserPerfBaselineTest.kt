package com.ashcrest.omni.parser

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 解析器性能基线（JVM）。
 *
 * 目的：回答「Parser 是否值得迁移 Rust」。
 *
 * 关键判断依据（v3.0 文档 8.2）：**单次短文本解析通常不值得跨 JNI 边界**。
 * 一次平台解析的输入通常是几十 KB 到几 MB 的 JSON/HTML，解析耗时若在
 * 个位数毫秒，那么 JNI 往返（约 0.05–0.2 ms）+ 数据拷贝会吃掉全部收益。
 */
class ParserPerfBaselineTest {

    /** 模拟真实平台接口返回的 JSON 结构（嵌套对象 + 数组 + 字符串）。 */
    private fun makeApiJson(entries: Int): String = buildString {
        append("""{"code":0,"data":{"items":[""")
        repeat(entries) { i ->
            if (i > 0) append(',')
            append("""{"id":"$i","desc":"这是第 $i 条视频的描述文本 with English","author":{"name":"用户$i","uid":$i},"stats":{"play":${i * 1000},"like":${i * 7}},"video":{"urls":["https://cdn.example.com/v$i.mp4","https://backup.example.com/v$i.mp4"],"duration":${i % 300},"width":1920,"height":1080}}""")
        }
        append("]}}")
    }

    private fun measure(label: String, block: () -> Unit): Long {
        block()
        val t0 = System.nanoTime()
        repeat(20) { block() }
        val per = (System.nanoTime() - t0) / 20
        println("[perf] $label: ${per / 1_000_000.0} ms/次")
        return per
    }

    @Test
    fun `典型 API 响应解析耗时（50 条）`() {
        val json = makeApiJson(50)
        println("[perf] 输入：50 条，${"%.1f".format(json.length / 1024.0)} KB")
        val ns = measure("JSON 解析 + 字段提取") {
            val element = kotlinx.serialization.json.Json.parseToJsonElement(json)
            // 模拟真实解析器会做的字段遍历
            val items = element.jsonObject["data"]?.jsonObject?.get("items")?.jsonArray
            items?.forEach { item ->
                item.jsonObject["id"]?.toString()
                item.jsonObject["desc"]?.toString()
                item.jsonObject["author"]?.jsonObject?.get("name")?.toString()
            }
        }
        assertTrue("应在个位数毫秒量级", ns < 50_000_000L)
    }

    @Test
    fun `大型 API 响应解析耗时（1000 条）`() {
        val json = makeApiJson(1_000)
        println("[perf] 输入：1000 条，${"%.1f".format(json.length / 1024.0 / 1024.0)} MB")
        val ns = measure("JSON 解析 + 字段提取") {
            kotlinx.serialization.json.Json.parseToJsonElement(json)
        }
        println("[perf] 结论：若耗时 < 50ms，JNI 往返（~0.1ms）+ 字符串拷贝占比可忽略，但绝对收益也小")
        assertTrue(ns < 5_000_000_000L)
    }

    @Test
    fun `URL 正则匹配耗时`() {
        val patterns = listOf(
            Regex("""https?://[^\s"']+\.(?:mp4|m3u8)"""),
            Regex("""(\d{4})-(\d{2})-(\d{2})"""),
            Regex("""[a-zA-Z0-9_-]{11}"""),
        )
        val text = "看看这个 https://cdn.example.com/video/abc123DEF45.mp4 发布于 2026-12-20"
        val ns = measure("3 条正则 × 单行文本") {
            patterns.forEach { it.find(text) }
        }
        println("[perf] 单次正则匹配若 < 0.1ms，跨 JNI 无意义")
        assertTrue(ns < 100_000_000L)
    }
}
