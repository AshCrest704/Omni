package com.ashcrest.omni.core.converter.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `HtmlMarkdown` 的单元测试。
 *
 * 这些测试覆盖文档转换的**纯逻辑部分**（文本层面），
 * 不涉及 Android framework（`PdfDocument` / `PdfRenderer`），
 * 因此可以在 JVM 上直接跑。
 *
 * PDF 相关的渲染路径只能在设备上验证 —— 那部分是 framework API，
 * 单测环境没有实现。
 */
class HtmlMarkdownTest {

    // ------------------------------------------------------------------ Markdown → HTML

    @Test
    fun `markdown 标题转换成 h 标签`() {
        val html = HtmlMarkdown.markdownToHtml("# 一级标题\n\n## 二级标题")
        assertTrue("应包含 h1", html.contains("<h1>一级标题</h1>"))
        assertTrue("应包含 h2", html.contains("<h2>二级标题</h2>"))
    }

    @Test
    fun `markdown 段落与列表`() {
        val html = HtmlMarkdown.markdownToHtml("第一段\n\n- 项目一\n- 项目二")
        assertTrue("应包含段落", html.contains("<p>第一段</p>"))
        assertTrue("应包含 ul", html.contains("<ul>"))
        assertTrue("应包含 li", html.contains("<li>项目一</li>"))
    }

    @Test
    fun `markdown 有序列表`() {
        val html = HtmlMarkdown.markdownToHtml("1. 第一\n2. 第二")
        assertTrue("应包含 ol", html.contains("<ol>"))
        assertTrue(html.contains("<li>第一</li>"))
    }

    @Test
    fun `markdown 行内格式`() {
        val html = HtmlMarkdown.markdownToHtml("**粗体** 和 *斜体* 和 `code`")
        assertTrue("粗体", html.contains("<strong>粗体</strong>"))
        assertTrue("斜体", html.contains("<em>斜体</em>"))
        assertTrue("行内代码", html.contains("<code>code</code>"))
    }

    @Test
    fun `markdown 代码块`() {
        val html = HtmlMarkdown.markdownToHtml("```kotlin\nval x = 1\n```")
        assertTrue("应有 pre/code", html.contains("<pre><code"))
        assertTrue("应保留代码内容", html.contains("val x = 1"))
    }

    @Test
    fun `markdown 引用与水平线`() {
        val html = HtmlMarkdown.markdownToHtml("> 引用内容\n\n---")
        assertTrue("引用", html.contains("<blockquote>"))
        assertTrue("水平线", html.contains("<hr>"))
    }

    @Test
    fun `markdown 链接`() {
        val html = HtmlMarkdown.markdownToHtml("[Omni](https://example.com)")
        assertTrue("链接", html.contains("<a href=\"https://example.com\">Omni</a>"))
    }

    @Test
    fun `markdown 转义 html 特殊字符`() {
        val html = HtmlMarkdown.markdownToHtml("a < b && c > d")
        assertTrue("应转义 <", html.contains("&lt;"))
        assertTrue("应转义 &", html.contains("&amp;"))
        assertTrue("应转义 >", html.contains("&gt;"))
    }

    // ------------------------------------------------------------------ HTML → Markdown

    @Test
    fun `html 标题转 markdown`() {
        val md = HtmlMarkdown.htmlToMarkdown("<h2>标题</h2>")
        assertTrue("应有 ##", md.contains("## 标题"))
    }

    @Test
    fun `html 列表转 markdown`() {
        val md = HtmlMarkdown.htmlToMarkdown("<ul><li>条目一</li><li>条目二</li></ul>")
        assertTrue("应有 - 前缀", md.contains("- 条目一"))
        assertTrue(md.contains("- 条目二"))
    }

    @Test
    fun `html 粗体与链接转 markdown`() {
        val md = HtmlMarkdown.htmlToMarkdown("<p><strong>重点</strong> 与 <a href=\"https://x.com\">链接</a></p>")
        assertTrue("粗体", md.contains("**重点**"))
        assertTrue("链接", md.contains("[链接](https://x.com)"))
    }

    // ------------------------------------------------------------------ HTML → 纯文本

    @Test
    fun `html 转纯文本去掉所有标签`() {
        val text = HtmlMarkdown.htmlToText("<h1>标题</h1><p>段落<strong>粗</strong></p>")
        assertTrue("应保留文字", text.contains("标题"))
        assertTrue(text.contains("段落粗"))
        assertTrue("不应有标签", !text.contains("<"))
    }

    @Test
    fun `html 转文本保留换行语义`() {
        val text = HtmlMarkdown.htmlToText("<p>第一段</p><p>第二段</p>")
        assertTrue("两段之间应换行", text.contains("第一段") && text.contains("第二段"))
        assertTrue("不应挤成一行", text.lines().size >= 2)
    }

    // ------------------------------------------------------------------ 纯文本 → Markdown

    @Test
    fun `纯文本转 markdown 按空行分段`() {
        val md = HtmlMarkdown.textToMarkdown("段落一\n\n段落二")
        assertTrue("应保留空行分段", md.contains("\n\n"))
        assertTrue(md.contains("段落一"))
        assertTrue(md.contains("段落二"))
    }

    // ------------------------------------------------------------------ 页面模板

    @Test
    fun `页面模板包含标题与正文`() {
        val page = HtmlMarkdown.page("我的标题", "<p>正文</p>")
        assertTrue("含 doctype", page.startsWith("<!doctype html>"))
        assertTrue("含标题", page.contains("<title>我的标题</title>"))
        assertTrue("含正文", page.contains("<p>正文</p>"))
        assertTrue("含 viewport", page.contains("viewport"))
    }

    @Test
    fun `页面模板转义标题`() {
        val page = HtmlMarkdown.page("a<b>&c", "body")
        assertTrue("标题应转义", page.contains("a&lt;b&gt;&amp;c"))
    }

    // ------------------------------------------------------------------ 往返一致性

    @Test
    fun `markdown 转 html 再转文本应保留文字`() {
        val source = "# 标题\n\n正文内容\n\n- 列表项"
        val html = HtmlMarkdown.markdownToHtml(source)
        val text = HtmlMarkdown.htmlToText(html)
        assertTrue("标题文字", text.contains("标题"))
        assertTrue("正文文字", text.contains("正文内容"))
        assertTrue("列表文字", text.contains("列表项"))
    }

    @Test
    fun `转义与反转义互为逆运算`() {
        val original = "a<b>&c\"d"
        val escaped = HtmlMarkdown.escape(original)
        assertEquals(original, HtmlMarkdown.unescape(escaped))
    }

    @Test
    fun `空输入不崩溃`() {
        assertEquals("", HtmlMarkdown.markdownToHtml(""))
        assertEquals("", HtmlMarkdown.htmlToMarkdown(""))
        assertEquals("", HtmlMarkdown.htmlToText(""))
        assertEquals("", HtmlMarkdown.textToMarkdown(""))
    }
}
