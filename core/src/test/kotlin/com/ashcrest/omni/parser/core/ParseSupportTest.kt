package com.ashcrest.omni.parser.core

import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.int
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.ParseSupport.strings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JSON 解析容错测试。
 *
 * 平台返回的 JSON 极不规范：含裸 `undefined`、函数体、尾逗号、
 * 大括号出现在字符串字面量里。这些工具函数是解析器的地基，
 * 出错会让整条取值链崩掉。
 */
class ParseSupportTest {

    @Test
    fun `balancedObject handles nested braces`() {
        val text = """prefix {"a":{"b":{"c":1}}} suffix"""
        val start = text.indexOf('{')
        val result = ParseSupport.balancedObject(text, start)
        assertEquals("""{"a":{"b":{"c":1}}}""", result)
    }

    @Test
    fun `balancedObject ignores braces inside strings`() {
        // 平台文案里含大括号是常态，不处理会提前截断
        val text = """{"desc":"标题里有{大括号}和\"引号\"","x":1}"""
        val result = ParseSupport.balancedObject(text, 0)
        assertEquals(text, result)
    }

    @Test
    fun `balancedObject handles escaped quotes`() {
        val text = """{"a":"say \"hi\"","b":2}"""
        val result = ParseSupport.balancedObject(text, 0)
        assertEquals(text, result)
    }

    @Test
    fun `balancedObject returns null for unclosed`() {
        assertNull(ParseSupport.balancedObject("""{"a":1""", 0))
    }

    @Test
    fun `extractJsonAssignment finds marked object`() {
        val html = """
            <html><script>
            window._ROUTER_DATA = {"loaderData":{"page":{"id":"123"}}};
            </script></html>
        """.trimIndent()

        val json = ParseSupport.extractJsonAssignment(html, "window._ROUTER_DATA")
        assertNotNull(json)
        assertTrue(json!!.contains("\"id\":\"123\""))
    }

    @Test
    fun `extractJsonAssignment returns null when marker absent`() {
        assertNull(ParseSupport.extractJsonAssignment("<html></html>", "window.NOPE"))
    }

    @Test
    fun `sanitizeJson replaces bare undefined`() {
        // 小红书 __INITIAL_STATE__ 必踩：裸 undefined 不是合法 JSON
        val raw = """{"a":undefined,"b":1}"""
        val cleaned = ParseSupport.sanitizeJson(raw)
        assertTrue(cleaned.contains("null"))
        // 清洗后应能解析
        val parsed = ParseSupport.lenientJson.parseToJsonElement(cleaned)
        assertNotNull(parsed)
    }

    @Test
    fun `sanitizeJson removes trailing commas`() {
        val raw = """{"a":1,"b":2,}"""
        val cleaned = ParseSupport.sanitizeJson(raw)
        val parsed = ParseSupport.lenientJson.parseToJsonElement(cleaned).obj()
        assertEquals(2, parsed?.size)
    }

    @Test
    fun `sanitizeJson removes array trailing comma`() {
        val raw = """{"list":[1,2,3,]}"""
        val cleaned = ParseSupport.sanitizeJson(raw)
        val parsed = ParseSupport.lenientJson.parseToJsonElement(cleaned)
        assertNotNull(parsed)
    }

    @Test
    fun `sanitizeJson strips apollo state residue`() {
        // 快手 APOLLO_STATE 的 `;(:());` 残渣
        val raw = """{"a":1};(:());"""
        val cleaned = ParseSupport.sanitizeJson(raw)
        assertTrue(!cleaned.contains(";(:());"))
    }

    @Test
    fun `findFirst locates deeply nested node`() {
        val json = """
            {"l1":{"l2":{"l3":{"aweme_id":"999","images":[]}}}}
        """.trimIndent()
        val root = ParseSupport.lenientJson.parseToJsonElement(json)
        val found = ParseSupport.findFirst(root) { obj ->
            obj["aweme_id"]?.let { (it as? JsonPrimitive)?.content } == "999"
        }
        assertNotNull(found)
    }

    @Test
    fun `findFirst returns null when no match`() {
        val root = ParseSupport.lenientJson.parseToJsonElement("""{"a":1}""")
        assertNull(ParseSupport.findFirst(root) { it.containsKey("nope") })
    }

    @Test
    fun `findFirst does not blow up on cycles`() {
        // 防御性：深度搜索必须有 guard，否则遇到超大响应会卡死
        val deep = buildString {
            append("{\"a\":")
            repeat(50) { append("{\"a\":") }
            append("1")
            repeat(50) { append("}") }
            append("}")
        }
        val root = ParseSupport.lenientJson.parseToJsonElement(deep)
        // 不应超时或抛异常
        ParseSupport.findFirst(root) { false }
    }

    @Test
    fun `at walks path safely`() {
        val root = ParseSupport.lenientJson.parseToJsonElement(
            """{"a":{"b":{"c":"value"}}}""",
        )
        assertEquals("value", root.at("a", "b", "c").str())
        // 任一层缺失返回 null 而不是抛异常
        assertNull(root.at("a", "x", "c"))
        assertNull(root.at("nope"))
    }

    @Test
    fun `str vararg returns first non blank`() {
        val obj = ParseSupport.lenientJson.parseToJsonElement(
            """{"a":"","b":"second","c":"third"}""",
        ).obj() as JsonObject

        assertEquals("second", obj.str("a", "b", "c"))
        assertEquals("", obj.str("x", "y"))
    }

    @Test
    fun `int vararg returns first non zero`() {
        val obj = ParseSupport.lenientJson.parseToJsonElement(
            """{"a":0,"b":42}""",
        ).obj() as JsonObject

        assertEquals(42, obj.int("a", "b"))
        assertEquals(0, obj.int("x", "y"))
    }

    @Test
    fun `strings filters nulls and blanks`() {
        val arr = ParseSupport.lenientJson.parseToJsonElement(
            """["a",null,"","b"]""",
        )
        assertEquals(listOf("a", "b"), arr.strings())
    }

    @Test
    fun `strings works on pre-mapped list`() {
        // 链式写法 node.at("x").arr().strings() 的接收者是 List<JsonElement>
        val root = ParseSupport.lenientJson.parseToJsonElement(
            """{"url_list":["https://a.com/1","https://a.com/2"]}""",
        )
        val list = root.at("url_list").arr()
        assertEquals(
            listOf("https://a.com/1", "https://a.com/2"),
            list.strings(),
        )
    }
}
