package com.ashcrest.omni.core.converter.engine

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Office 文档（docx / xlsx / pptx）的文字提取。
 *
 * ## 实现原理
 *
 * Office 2007+ 的格式（OOXML）本质是 **zip 包 + XML**：
 *
 * | 格式 | 正文位置 |
 * |---|---|
 * | `.docx` | `word/document.xml` |
 * | `.xlsx` | `xl/sharedStrings.xml` + `xl/worksheets/sheet*.xml` |
 * | `.pptx` | `ppt/slides/slide*.xml` |
 *
 * 所以用 JDK 自带的 `ZipInputStream` 解包、正则/轻量扫描取出 `<w:t>` 等
 * 文本节点即可 —— 零第三方依赖（POI 约 10MB、PDFBox 约 3MB，对手机端
 * 来说只为「提取文字」太重了）。
 *
 * ## 能力边界（诚实说明）
 *
 * **只做文字提取，不做排版 / 样式 / 图片 / 表格还原**：
 * - 提取出来的是纯文本流，可导出为 TXT 或 PDF；
 * - 字体、颜色、表格边框、图片、页眉页脚、批注**全部丢失**；
 * - 这是「离线纯 JVM」能做到的上限，与桌面 Office 的「另存为 PDF」
 *   不是同一回事。UI 文案必须如实说明（「提取文字」而非「转换」）。
 */
object OfficeText {

    /** 是否为支持的 Office OOXML 格式 */
    fun isOfficeOoxml(ext: String): Boolean =
        ext.lowercase() in setOf("docx", "xlsx", "pptx")

    /**
     * 从 OOXML 文件中提取纯文本。
     *
     * @return 提取到的文字（段落间以换行分隔）；失败抛异常由调用方处理
     */
    fun extract(file: File, ext: String): String {
        val entries = unzip(file)
        return when (ext.lowercase()) {
            "docx" -> extractDocx(entries)
            "xlsx" -> extractXlsx(entries)
            "pptx" -> extractPptx(entries)
            else -> throw IllegalArgumentException("不支持的 Office 格式：$ext")
        }
    }

    // ------------------------------------------------------------------ 各格式

    private fun extractDocx(entries: Map<String, ByteArray>): String {
        val xml = entries["word/document.xml"]?.toString(Charsets.UTF_8)
            ?: throw IllegalArgumentException("docx 缺少 word/document.xml")
        return xmlParagraphs(xml)
    }

    private fun extractXlsx(entries: Map<String, ByteArray>): String {
        // 共享字符串表：单元格通过索引引用这里的文本
        val shared = entries["xl/sharedStrings.xml"]?.toString(Charsets.UTF_8)
        val sharedStrings = if (shared != null) {
            Regex("<si>.*?</si>", RegexOption.DOT_MATCHES_ALL).findAll(shared)
                .map { m -> textRuns(m.value) }
                .toList()
        } else {
            emptyList()
        }

        // 按 sheet1, sheet2... 顺序遍历
        val sheetNames = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sorted()
        if (sheetNames.isEmpty()) throw IllegalArgumentException("xlsx 缺少工作表")

        return sheetNames.joinToString("\n") { name ->
            val xml = entries[name]?.toString(Charsets.UTF_8).orEmpty()
            val rows = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
            rows.joinToString("\n") { row ->
                val cells = Regex("<c[^>]*?(?:\\st=\"([^\"]*)\")?[^>]*>(.*?)</c>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(row.groupValues[1])
                cells.joinToString("\t") { cell ->
                    val type = cell.groupValues[1]
                    val body = cell.groupValues[2]
                    when (type) {
                        // t="s" 表示引用共享字符串表
                        "s" -> {
                            val idx = Regex("<v>(.*?)</v>").find(body)?.groupValues?.get(1)?.toIntOrNull()
                            idx?.let { sharedStrings.getOrNull(it) }.orEmpty()
                        }
                        // 内联字符串
                        "inlineStr" -> textRuns(body)
                        else -> Regex("<v>(.*?)</v>").find(body)?.groupValues?.get(1).orEmpty()
                    }
                }.trimEnd('\t')
            }
        }
    }

    private fun extractPptx(entries: Map<String, ByteArray>): String {
        val slides = entries.keys
            .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedBy { it.substringAfter("slide").substringBefore('.').toIntOrNull() ?: 0 }
        if (slides.isEmpty()) throw IllegalArgumentException("pptx 缺少幻灯片")
        return slides.joinToString("\n\n") { name ->
            xmlParagraphs(entries[name]?.toString(Charsets.UTF_8).orEmpty())
        }
    }

    // ------------------------------------------------------------------ XML 工具

    /** 段落级提取：`<w:p>`（docx）/ `<a:p>`（pptx）内所有文本节点拼成一行 */
    private fun xmlParagraphs(xml: String): String {
        val paragraphs = Regex("<(?:w|a):p[ >].*?</(?:w|a):p>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { textRuns(it.value) }
            .filter { it.isNotBlank() }
            .toList()
        if (paragraphs.isNotEmpty()) return paragraphs.joinToString("\n")
        // 没有段落标签（结构不标准）时退回提取全部文本节点
        return textRuns(xml).trim()
    }

    /** 提取 `<w:t>` / `<a:t>` 文本节点内容 */
    private fun textRuns(xml: String): String =
        Regex("<(?:w|a):t[^>]*>(.*?)</(?:w|a):t>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .joinToString("") { unescapeXml(it.groupValues[1]) }

    private fun unescapeXml(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&amp;", "&")

    // ------------------------------------------------------------------ zip 解包

    private fun unzip(file: File): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        ZipInputStream(file.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    // 只保留需要的 XML，避免把整个 zip 都读进内存
                    val name = entry.name
                    if (name.endsWith(".xml") || name.endsWith(".rels")) {
                        out[name] = zip.readBytes()
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return out
    }
}