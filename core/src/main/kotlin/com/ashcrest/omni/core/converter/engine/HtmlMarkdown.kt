package com.ashcrest.omni.core.converter.engine

/**
 * Markdown / HTML / 纯文本三者的互转工具。
 *
 * ## 范围声明（不做的事）
 *
 * 这是**轻量**转换，不是完整 Markdown 引擎：
 * - 支持：标题、段落、无序/有序列表、引用、代码块、水平线、粗体/斜体/行内代码/链接
 * - 不支持：表格、脚注、任务列表、HTML 内嵌块、数学公式
 *
 * 对「把一段笔记转成 HTML 或纯文本」这个用途足够；
 * 若需要 100% CommonMark 合规，得引入 `commonmark-java`（约 1MB）。
 * 项目当前不为此增依赖。
 */
internal object HtmlMarkdown {

    // ------------------------------------------------------------------ Markdown → HTML

    private val heading = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val bullet = Regex("^\\s{0,3}([-*+])\\s+(.*)$")
    private val ordered = Regex("^\\s{0,3}(\\d{1,9})[.)]\\s+(.*)$")
    private val rule = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val fence = Regex("^\\s{0,3}(```|~~~)\\s*([\\w+-]*).*$")

    fun markdownToHtml(src: String): String {
        val lines = src.replace("\r\n", "\n").split('\n')
        val out = StringBuilder()
        var i = 0
        val paragraph = ArrayList<String>()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                out.append("<p>")
                    .append(inline(paragraph.joinToString("\n") { it.trim() }))
                    .append("</p>\n")
                paragraph.clear()
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            when {
                line.isBlank() -> {
                    flushParagraph()
                    i++
                }

                fence.containsMatchIn(line) -> {
                    flushParagraph()
                    val match = fence.find(line)!!
                    val closing = match.groupValues[1]
                    val lang = match.groupValues[2]
                    i++
                    val code = StringBuilder()
                    while (i < lines.size && !lines[i].trimStart().startsWith(closing)) {
                        code.append(lines[i]).append('\n')
                        i++
                    }
                    if (i < lines.size) i++
                    out.append("<pre><code")
                    if (lang.isNotEmpty()) out.append(" class=\"language-").append(escape(lang)).append('"')
                    out.append('>').append(escape(code.toString().trimEnd('\n'))).append("</code></pre>\n")
                }

                rule.matches(line) -> {
                    flushParagraph()
                    out.append("<hr>\n")
                    i++
                }

                heading.matches(line) -> {
                    flushParagraph()
                    val m = heading.find(line)!!
                    val level = m.groupValues[1].length
                    out.append("<h").append(level).append('>')
                        .append(inline(m.groupValues[2]))
                        .append("</h").append(level).append(">\n")
                    i++
                }

                line.trimStart().startsWith(">") -> {
                    flushParagraph()
                    val quote = ArrayList<String>()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                        quote.add(lines[i].trimStart().removePrefix(">").removePrefix(" "))
                        i++
                    }
                    out.append("<blockquote>").append(inline(quote.joinToString("\n"))).append("</blockquote>\n")
                }

                bullet.matches(line) -> {
                    flushParagraph()
                    out.append("<ul>\n")
                    while (i < lines.size && bullet.matches(lines[i])) {
                        out.append("<li>").append(inline(bullet.find(lines[i])!!.groupValues[2])).append("</li>\n")
                        i++
                    }
                    out.append("</ul>\n")
                }

                ordered.matches(line) -> {
                    flushParagraph()
                    out.append("<ol>\n")
                    while (i < lines.size && ordered.matches(lines[i])) {
                        out.append("<li>").append(inline(ordered.find(lines[i])!!.groupValues[2])).append("</li>\n")
                        i++
                    }
                    out.append("</ol>\n")
                }

                else -> {
                    paragraph.add(line)
                    i++
                }
            }
        }
        flushParagraph()
        return out.toString().trim()
    }

    /** 行内元素：粗体、斜体、行内代码、链接。先转义再替换，避免 HTML 注入。 */
    private fun inline(text: String): String {
        var s = escape(text)
        s = s.replace(Regex("`([^`]+)`"), "<code>$1</code>")
        s = s.replace(Regex("\\*\\*([^*]+)\\*\\*"), "<strong>$1</strong>")
        s = s.replace(Regex("__([^_]+)__"), "<strong>$1</strong>")
        s = s.replace(Regex("\\*([^*]+)\\*"), "<em>$1</em>")
        s = s.replace(Regex("\\[([^]]+)]\\(([^)]+)\\)"), "<a href=\"$2\">$1</a>")
        return s.replace("\n", "<br>\n")
    }

    // ------------------------------------------------------------------ HTML → Markdown / 文本

    private val htmlBlockTag = Regex(
        "(?i)</?(p|div|br|hr|h[1-6]|li|ul|ol|blockquote|pre|tr|table)[^>]*>",
    )
    private val htmlAnyTag = Regex("<[^>]+>")

    fun htmlToMarkdown(src: String): String {
        var s = src
        // 标题
        for (level in 1..6) {
            s = s.replace(Regex("(?is)<h$level[^>]*>(.*?)</h$level>")) {
                "#".repeat(level) + " " + stripInline(it.groupValues[1]).trim() + "\n\n"
            }
        }
        // 列表
        s = s.replace(Regex("(?is)<li[^>]*>(.*?)</li>")) { "- " + stripInline(it.groupValues[1]).trim() + "\n" }
        // 代码块
        s = s.replace(Regex("(?is)<pre[^>]*>(.*?)</pre>")) { "```\n" + unescape(stripInline(it.groupValues[1]).trim()) + "\n```\n\n" }
        // 引用
        s = s.replace(Regex("(?is)<blockquote[^>]*>(.*?)</blockquote>")) {
            stripInline(it.groupValues[1]).trim().lines().joinToString("\n") { line -> "> $line" } + "\n\n"
        }
        // 粗体 / 斜体
        s = s.replace(Regex("(?is)<(strong|b)[^>]*>(.*?)</\\1>")) { "**" + stripInline(it.groupValues[2]).trim() + "**" }
        s = s.replace(Regex("(?is)<(em|i)[^>]*>(.*?)</\\1>")) { "*" + stripInline(it.groupValues[2]).trim() + "*" }
        // 链接
        s = s.replace(Regex("(?is)<a[^>]*href=\"([^\"]*)\"[^>]*>(.*?)</a>")) {
            "[" + stripInline(it.groupValues[2]).trim() + "](" + it.groupValues[1] + ")"
        }
        // 段落 / 换行 / 水平线
        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
        s = s.replace(Regex("(?i)<hr\\s*/?>"), "\n---\n\n")
        s = s.replace(Regex("(?is)</p>"), "\n\n")
        // 剩余标签去掉
        s = htmlAnyTag.replace(s, "")
        return unescape(s).replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** HTML → 纯文本：块级标签转换行，其余去掉。 */
    fun htmlToText(src: String): String {
        var s = src
        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
        s = s.replace(Regex("(?i)</(p|div|h[1-6]|li|tr|blockquote|pre)>"), "\n")
        s = s.replace(Regex("(?i)<hr\\s*/?>"), "\n")
        s = htmlBlockTag.replace(s, "")
        s = htmlAnyTag.replace(s, "")
        return unescape(s)
            .replace(Regex("[ \t]+\n"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun textToMarkdown(src: String): String {
        // 纯文本按空行分段，段落内的行用硬换行（两个空格 + 换行）保留原样
        return src.replace("\r\n", "\n")
            .split(Regex("\n\\s*\n"))
            .filter { it.isNotBlank() }
            .joinToString("\n\n") { para -> para.trimEnd().lines().joinToString("  \n") { it } }
    }

    private fun stripInline(html: String): String = htmlAnyTag.replace(html, "")

    // ------------------------------------------------------------------ 页面模板

    fun page(title: String, body: String): String = """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escape(title)}</title>
<style>
body { max-width: 760px; margin: 40px auto; padding: 0 20px;
  font: 16px/1.7 -apple-system, "Segoe UI", Roboto, "Noto Sans SC", sans-serif;
  color: #14213d; background: #fff; }
h1,h2,h3,h4,h5,h6 { line-height: 1.3; margin: 1.4em 0 0.6em; }
pre, code { font-family: ui-monospace, Menlo, Consolas, monospace; background: #f2f6fc; border-radius: 6px; }
pre { padding: 12px 16px; overflow-x: auto; }
code { padding: 2px 5px; }
pre code { padding: 0; }
blockquote { margin: 0; padding-left: 16px; border-left: 4px solid #5cb9f7; color: #56627e; }
table { border-collapse: collapse; }
td, th { border: 1px solid #d5dcea; padding: 6px 10px; }
img { max-width: 100%; }
a { color: #1f6bff; }
</style>
</head>
<body>
$body
</body>
</html>
"""

    // ------------------------------------------------------------------ 转义

    fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    fun unescape(text: String): String = text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")}
