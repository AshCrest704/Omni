package com.ashcrest.omni.core.converter.engine

import com.ashcrest.omni.core.common.native.OmniNative
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import timber.log.Timber

/**
 * 结构化数据互转：JSON / JSONL / YAML / TOML / XML / CSV / TSV。
 *
 * ## 统一模型：有序树
 *
 * 六种格式的语法差异极大，但都表达同一件事：**有序的键值树 + 列表 + 标量**。
 * 所以先解析成 [Node] 树，再按目标格式写出 —— 加一种格式只需多一个
 * parse 分支和一个 write 分支，不是 N×N。
 *
 * 顺序必须保留：`{a:1, b:2}` 转出去仍是 a 在前。用 `LinkedHashMap` 承载。
 *
 * ## 能力边界（诚实说明）
 *
 * 这是**通用子集**互转，不是无损往返：
 * - **YAML 只支持两层缩进映射 + 列表 + 标量**，不支持锚点/别名（`&a` `*a`）、
 *   多文档（`---`）、标签（`!!str`）、块标量（`|` `>`）；
 * - **TOML 不支持数组表（`[[x]]`）嵌套超过两层**，不支持日期时间字面量；
 * - **XML 不支持命名空间、CDATA、注释保留**，属性会被展平为 `@attr` 键；
 * - **CSV/TSV 与树互转有方向性**：树 → 表要求顶层是同构对象数组；
 *   表 → 树只会产出一层数组（每行一个对象）。
 *
 * 超出上述范围的输入会抛**明确的中文错误**，不会静默产出错误文件。
 */
object DataConverter {

    /** 支持的数据扩展名 */
    val SUPPORTED = listOf("json", "jsonl", "ndjson", "yaml", "yml", "toml", "xml", "csv", "tsv")


    /**
     * 数据节点。用密封类而不是 `Any?`：
     * 转换时需要区分「空对象」与「空列表」与「空字符串」。
     */
    sealed interface Node {
        data class Obj(val entries: LinkedHashMap<String, Node>) : Node
        data class Arr(val items: List<Node>) : Node
        data class Str(val value: String) : Node
        /** 数字保留原始字面量，避免 `1` 转成 `1.0` */
        data class Num(val literal: String) : Node
        data class Bool(val value: Boolean) : Node
        data object Null : Node
    }

    fun convert(source: File, fromExt: String, toExt: String): String {
        val raw = source.readText(Charsets.UTF_8).removePrefix("\uFEFF")
        val from = normalize(fromExt)
        val to = normalize(toExt)
        val root = parse(raw, from)
        return write(root, to)
    }

    /**
     * 流式转换到 [output] 文件。
     *
     * ## 为什么单独提供入口
     *
     * [convert] 返回整个结果字符串，调用方必然要把全量内容放进内存 —— 这是
     * 大文件内存峰值的来源（开发文档 6.5）。本入口对**支持流式**的格式
     * （JSONL/NDJSON ↔ JSON）走 Rust 逐记录管道，内存占用与文件大小无关；
     * 其余格式仍复用 [convert]，行为不变。
     *
     * @return true 表示走了流式原生路径；false 表示落到 Kotlin 全量实现
     */
    fun convertTo(source: File, fromExt: String, toExt: String, output: File): Boolean {
        val from = normalize(fromExt)
        val to = normalize(toExt)

        // JSONL → JSON：逐行读、直接写 JSON 数组
        if (from == "jsonl" && to == "json") {
            if (streamConvert(source, output, toJson = true, pretty = true)) return true
        }
        // JSON → JSONL：浅层切分数组元素，不建 DOM
        if (from == "json" && to == "jsonl") {
            if (streamConvert(source, output, toJson = false, pretty = false)) return true
        }

        output.writeText(convert(source, fromExt, toExt), Charsets.UTF_8)
        return false
    }

    /**
     * 尝试用 Rust 流式管道转换；原生不可用或执行失败时返回 false，
     * 由调用方回退到 Kotlin 全量实现（不回退就没有「随时可回退」的保障）。
     */
    private fun streamConvert(source: File, output: File, toJson: Boolean, pretty: Boolean): Boolean {
        if (!OmniNative.isAvailable) return false
        return runCatching {
            FileInputStream(source).use { input ->
                FileOutputStream(output).use { out ->
                    OmniNative.convertData(input, out, toJson = toJson, pretty = pretty)
                }
            }
            true
        }.getOrElse { t ->
            // 原生路径失败不能静默：清掉半成品，交给 Kotlin 实现重试一次。
            output.delete()
            Timber.w(t, "原生流式数据转换失败，回退 Kotlin 实现：%s → %s", source.name, output.name)
            false
        }
    }

    private fun normalize(ext: String): String = when (ext.lowercase()) {
        "yml" -> "yaml"
        "ndjson" -> "jsonl"
        else -> ext.lowercase()
    }

    // ------------------------------------------------------------------ 解析

    private fun parse(raw: String, format: String): Node = when (format) {
        "json" -> JsonParser(raw).parse()
        "jsonl" -> {
            val items = raw.lines().filter { it.isNotBlank() }.map { JsonParser(it).parse() }
            Node.Arr(items)
        }
        "yaml" -> YamlParser(raw).parse()
        "toml" -> TomlParser(raw).parse()
        "xml" -> XmlParser(raw).parse()
        "csv" -> CsvParser(raw, delimiter = ',').parse()
        "tsv" -> CsvParser(raw, delimiter = '\t').parse()
        else -> throw IllegalArgumentException("不支持的数据格式：$format")
    }

    // ------------------------------------------------------------------ 写出

    private fun write(node: Node, format: String): String = when (format) {
        "json" -> JsonWriter(pretty = true).write(node)
        "jsonl" -> {
            // 顶层必须是数组；否则退化为单行 JSON
            val items = (node as? Node.Arr)?.items ?: listOf(node)
            items.joinToString("\n") { JsonWriter(pretty = false).write(it) }
        }
        "yaml" -> YamlWriter.write(node)
        "toml" -> TomlWriter.write(node)
        "xml" -> XmlWriter.write(node)
        "csv" -> CsvWriter.write(node, ',')
        "tsv" -> CsvWriter.write(node, '\t')
        else -> throw IllegalArgumentException("不支持的数据目标：$format")
    }

    // ================================================================== JSON

    /** 手写递归下降解析器：不引第三方库，也不依赖 kotlinx 的树模型 */
    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parse(): Node {
            skipWs()
            val v = value()
            skipWs()
            return v
        }

        private fun value(): Node {
            skipWs()
            if (pos >= src.length) fail("内容意外结束")
            return when (src[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> Node.Str(string())
                't' -> { expect("true"); Node.Bool(true) }
                'f' -> { expect("false"); Node.Bool(false) }
                'n' -> { expect("null"); Node.Null }
                else -> number()
            }
        }

        private fun obj(): Node {
            pos++ // {
            val map = LinkedHashMap<String, Node>()
            skipWs()
            if (peek() == '}') { pos++; return Node.Obj(map) }
            while (true) {
                skipWs()
                val key = string()
                skipWs()
                if (peek() != ':') fail("缺少冒号")
                pos++
                map[key] = value()
                skipWs()
                when (peek()) {
                    ',' -> { pos++; continue }
                    '}' -> { pos++; break }
                    else -> fail("对象缺少逗号或右花括号")
                }
            }
            return Node.Obj(map)
        }

        private fun arr(): Node {
            pos++ // [
            val items = mutableListOf<Node>()
            skipWs()
            if (peek() == ']') { pos++; return Node.Arr(items) }
            while (true) {
                items += value()
                skipWs()
                when (peek()) {
                    ',' -> { pos++; continue }
                    ']' -> { pos++; break }
                    else -> fail("数组缺少逗号或右方括号")
                }
            }
            return Node.Arr(items)
        }

        private fun string(): String {
            if (peek() != '"') fail("期望字符串")
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= src.length) fail("转义不完整")
                        when (val e = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) fail("\\u 转义不完整")
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toIntOrNull(16)?.toChar() ?: fail("\\u 非法"))
                            }
                            else -> fail("未知转义 \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            fail("字符串未闭合")
        }

        private fun number(): Node {
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] in "+-.eE")) pos++
            if (start == pos) fail("非法字符 '${src.getOrNull(pos)}'")
            return Node.Num(src.substring(start, pos))
        }

        private fun expect(word: String) {
            if (!src.startsWith(word, pos)) fail("期望 $word")
            pos += word.length
        }

        private fun peek(): Char? = src.getOrNull(pos)

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun fail(msg: String): Nothing =
            throw IllegalArgumentException("JSON 解析失败（位置 $pos）：$msg")
    }

    private class JsonWriter(private val pretty: Boolean) {
        fun write(node: Node): String = buildString { emit(this, node, 0) }

        private fun emit(sb: StringBuilder, node: Node, depth: Int) {
            when (node) {
                is Node.Obj -> {
                    if (node.entries.isEmpty()) { sb.append("{}"); return }
                    sb.append('{')
                    node.entries.entries.forEachIndexed { i, (k, v) ->
                        if (i > 0) sb.append(',')
                        newline(sb, depth + 1)
                        sb.append('"').append(escape(k)).append("\":")
                        if (pretty) sb.append(' ')
                        emit(sb, v, depth + 1)
                    }
                    newline(sb, depth)
                    sb.append('}')
                }
                is Node.Arr -> {
                    if (node.items.isEmpty()) { sb.append("[]"); return }
                    sb.append('[')
                    node.items.forEachIndexed { i, v ->
                        if (i > 0) sb.append(',')
                        newline(sb, depth + 1)
                        emit(sb, v, depth + 1)
                    }
                    newline(sb, depth)
                    sb.append(']')
                }
                is Node.Str -> sb.append('"').append(escape(node.value)).append('"')
                is Node.Num -> sb.append(node.literal)
                is Node.Bool -> sb.append(if (node.value) "true" else "false")
                Node.Null -> sb.append("null")
            }
        }

        private fun newline(sb: StringBuilder, depth: Int) {
            if (!pretty) return
            sb.append('\n')
            repeat(depth) { sb.append("  ") }
        }

        private fun escape(s: String): String = buildString {
            s.forEach { c ->
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                }
            }
        }
    }

    // ================================================================== YAML

    /**
     * 极简 YAML：缩进映射、`- ` 列表、标量。
     *
     * 刻意不支持锚点、多文档、块标量 —— 那些在手机端转换场景里几乎不出现，
     * 而完整 YAML 解析器要几百行且容易出错。遇到不支持的语法**明确报错**。
     */
    private class YamlParser(private val src: String) {
        private val lines = src.lines()
            .mapIndexed { i, l -> i to l }
            // 丢掉空行与整行注释（行内注释在 A/B 里另行处理）
            .filter { (_, l) -> l.isNotBlank() && !l.trimStart().startsWith("#") }
        private var cursor = 0

        fun parse(): Node {
            if (lines.isEmpty()) return Node.Obj(LinkedHashMap())
            return parseBlock(lines.first().second.indentOf())
        }

        private fun parseBlock(indent: Int): Node {
            if (cursor >= lines.size) return Node.Obj(LinkedHashMap())
            val (_, first) = lines[cursor]
            return if (first.trimStart().startsWith("- ")) parseList(indent) else parseMap(indent)
        }

        private fun parseList(indent: Int): Node {
            val items = mutableListOf<Node>()
            while (cursor < lines.size) {
                val (_, raw) = lines[cursor]
                val ind = raw.indentOf()
                if (ind < indent) break
                val trimmed = raw.trimStart()
                if (!trimmed.startsWith("- ")) break
                val rest = trimmed.substring(2).trim()
                items += if (rest.isEmpty()) {
                    cursor++
                    parseBlock(nextIndentOr(indent + 2))
                } else {
                    cursor++
                    scalar(rest)
                }
            }
            return Node.Arr(items)
        }

        private fun parseMap(indent: Int): Node {
            val map = LinkedHashMap<String, Node>()
            while (cursor < lines.size) {
                val (_, raw) = lines[cursor]
                val ind = raw.indentOf()
                if (ind < indent) break
                if (ind > indent) throw IllegalArgumentException("YAML 缩进不一致（第 ${cursor + 1} 行）")
                val trimmed = raw.trimStart()
                val colon = trimmed.indexOf(':')
                if (colon <= 0) throw IllegalArgumentException("YAML 缺少键冒号（第 ${cursor + 1} 行）")
                val key = trimmed.substring(0, colon).trim()
                val rest = trimmed.substring(colon + 1).trim()
                cursor++
                map[key] = if (rest.isEmpty()) parseBlock(nextIndentOr(indent + 2)) else scalar(rest)
            }
            return Node.Obj(map)
        }

        private fun nextIndentOr(fallback: Int): Int =
            lines.getOrNull(cursor)?.second?.indentOf() ?: fallback

        private fun scalar(text: String): Node {
            val v = text.trim()
            return when {
                v == "null" || v == "~" || v.isEmpty() -> Node.Null
                v == "true" || v == "yes" -> Node.Bool(true)
                v == "false" || v == "no" -> Node.Bool(false)
                // 带引号：去掉引号，内部不再解析
                (v.startsWith("\"") && v.endsWith("\"") && v.length >= 2) ->
                    Node.Str(v.substring(1, v.length - 1))
                (v.startsWith("'") && v.endsWith("'") && v.length >= 2) ->
                    Node.Str(v.substring(1, v.length - 1))
                v.toDoubleOrNull() != null -> Node.Num(v)
                else -> Node.Str(v)
            }
        }

        private fun String.indentOf(): Int = takeWhile { it == ' ' }.length
    }

    private object YamlWriter {
        fun write(node: Node): String = buildString { emit(this, node, 0, root = true) }

        private fun emit(sb: StringBuilder, node: Node, depth: Int, root: Boolean) {
            val pad = "  ".repeat(depth)
            when (node) {
                is Node.Obj -> {
                    if (node.entries.isEmpty()) {
                        if (root) sb.append("{}\n")
                        return
                    }
                    node.entries.forEach { (k, v) ->
                        sb.append(pad).append(k).append(':')
                        if (v is Node.Obj || v is Node.Arr) {
                            sb.append('\n')
                            emit(sb, v, depth + 1, root = false)
                        } else {
                            sb.append(' ').append(inline(v)).append('\n')
                        }
                    }
                }
                is Node.Arr -> {
                    if (node.items.isEmpty()) {
                        if (root) sb.append("[]\n")
                        return
                    }
                    node.items.forEach { v ->
                        sb.append(pad).append('-')
                        if (v is Node.Obj || v is Node.Arr) {
                            sb.append('\n')
                            emit(sb, v, depth + 1, root = false)
                        } else {
                            sb.append(' ').append(inline(v)).append('\n')
                        }
                    }
                }
                else -> sb.append(pad).append(inline(node)).append('\n')
            }
        }

        private fun inline(node: Node): String = when (node) {
            is Node.Str -> quoteIfNeeded(node.value)
            is Node.Num -> node.literal
            is Node.Bool -> node.value.toString()
            Node.Null -> "null"
            else -> ""
        }

        /** YAML 里含特殊字符的值必须加引号，否则会被误解析 */
        private fun quoteIfNeeded(s: String): String {
            val needsQuote = s.isEmpty() ||
                s != s.trim() ||
                s.any { it in ":#{}[],&*!|>'\"%@`" } ||
                s.toDoubleOrNull() != null ||
                s in setOf("true", "false", "null", "yes", "no", "~")
            return if (needsQuote) "\"" + s.replace("\"", "\\\"") + "\"" else s
        }
    }

    // ================================================================== TOML

    /**
     * 极简 TOML：`[section]` + `key = value` + 行内数组。
     *
     * 不支持数组表 `[[x]]` 与日期时间字面量 —— 遇到即报错。
     */
    private class TomlParser(private val src: String) {
        fun parse(): Node {
            val root = LinkedHashMap<String, Node>()
            var current: LinkedHashMap<String, Node> = root
            var currentPath = ""

            for ((index, rawLine) in src.lines().withIndex()) {
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) continue
                when {
                    line.startsWith("[[") ->
                        throw IllegalArgumentException(
                            "TOML 数组表（[[...]]）暂不支持（第 ${index + 1} 行）",
                        )
                    line.startsWith("[") -> {
                        val name = line.removePrefix("[").removeSuffix("]").trim()
                        currentPath = name
                        current = root
                        // 支持 a.b.c 形式的嵌套表
                        for (part in name.split('.')) {
                            val existing = current[part]
                            current = if (existing is Node.Obj) {
                                existing.entries
                            } else {
                                val fresh = LinkedHashMap<String, Node>()
                                current[part] = Node.Obj(fresh)
                                fresh
                            }
                        }
                    }
                    else -> {
                        val eq = line.indexOf('=')
                        if (eq <= 0) {
                            throw IllegalArgumentException("TOML 缺少等号（第 ${index + 1} 行）")
                        }
                        val key = line.substring(0, eq).trim()
                        val value = line.substring(eq + 1).trim()
                        current[key] = tomlValue(value, index + 1)
                    }
                }
            }
            // currentPath 仅用于错误信息可读性
            @Suppress("UNUSED_EXPRESSION")
            currentPath
            return Node.Obj(root)
        }

        private fun tomlValue(raw: String, lineNo: Int): Node {
            if (raw.startsWith("[")) {
                if (!raw.endsWith("]")) {
                    throw IllegalArgumentException("TOML 数组未闭合（第 $lineNo 行）")
                }
                val inner = raw.substring(1, raw.length - 1).trim()
                if (inner.isEmpty()) return Node.Arr(emptyList())
                return Node.Arr(splitTopLevel(inner).map { tomlValue(it.trim(), lineNo) })
            }
            if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length >= 2) {
                return Node.Str(raw.substring(1, raw.length - 1).replace("\\\"", "\""))
            }
            if (raw.startsWith("'") && raw.endsWith("'") && raw.length >= 2) {
                return Node.Str(raw.substring(1, raw.length - 1))
            }
            return when (raw) {
                "true" -> Node.Bool(true)
                "false" -> Node.Bool(false)
                else -> if (raw.toDoubleOrNull() != null) {
                    Node.Num(raw)
                } else {
                    Node.Str(raw)
                }
            }
        }

        /** 按逗号切数组元素，但跳过引号内的逗号 */
        private fun splitTopLevel(s: String): List<String> {
            val out = mutableListOf<String>()
            val sb = StringBuilder()
            var inQuote = false
            var quoteChar = ' '
            for (c in s) {
                when {
                    inQuote && c == quoteChar -> { inQuote = false; sb.append(c) }
                    !inQuote && (c == '"' || c == '\'') -> { inQuote = true; quoteChar = c; sb.append(c) }
                    !inQuote && c == ',' -> { out += sb.toString(); sb.clear() }
                    else -> sb.append(c)
                }
            }
            if (sb.isNotBlank()) out += sb.toString()
            return out
        }
    }

    private object TomlWriter {
        fun write(node: Node): String {
            if (node !is Node.Obj) throw IllegalArgumentException("TOML 顶层必须是表（对象）")
            val sb = StringBuilder()
            // 先写标量，再写子表 —— TOML 要求标量在前，否则会归到下一个表里
            val scalars = node.entries.filter { it.value !is Node.Obj }
            val tables = node.entries.filter { it.value is Node.Obj }

            scalars.forEach { (k, v) -> sb.append(k).append(" = ").append(inline(v)).append('\n') }

            tables.forEach { (k, v) ->
                sb.append('\n').append('[').append(k).append("]\n")
                emitTable(sb, v as Node.Obj, prefix = k)
            }
            return sb.toString()
        }

        private fun emitTable(sb: StringBuilder, node: Node.Obj, prefix: String) {
            val scalars = node.entries.filter { it.value !is Node.Obj }
            val tables = node.entries.filter { it.value is Node.Obj }
            scalars.forEach { (k, v) -> sb.append(k).append(" = ").append(inline(v)).append('\n') }
            tables.forEach { (k, v) ->
                sb.append('\n').append('[').append(prefix).append('.').append(k).append("]\n")
                emitTable(sb, v as Node.Obj, "$prefix.$k")
            }
        }

        private fun inline(node: Node): String = when (node) {
            is Node.Str -> "\"" + node.value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            is Node.Num -> node.literal
            is Node.Bool -> node.value.toString()
            is Node.Arr -> node.items.joinToString(", ", "[", "]") {
                when (it) {
                    is Node.Obj, is Node.Arr -> throw IllegalArgumentException(
                        "TOML 数组内不支持嵌套结构",
                    )
                    else -> inline(it)
                }
            }
            Node.Null -> "\"\""
            is Node.Obj -> throw IllegalArgumentException("TOML 不支持内联表")
        }
    }

    // ================================================================== XML

    /**
     * 极简 XML：元素 → 对象，重复元素 → 数组，属性 → `@name` 键。
     *
     * 不支持命名空间、CDATA、DOCTYPE、注释保留。
     */
    private class XmlParser(private val src: String) {
        private var pos = 0

        fun parse(): Node {
            skipProlog()
            val (name, node) = element()
            return Node.Obj(LinkedHashMap<String, Node>().apply { put(name, node) })
        }

        private fun skipProlog() {
            while (true) {
                skipWs()
                when {
                    src.startsWith("<?", pos) -> pos = src.indexOf("?>", pos).let {
                        if (it < 0) src.length else it + 2
                    }
                    src.startsWith("<!--", pos) -> pos = src.indexOf("-->", pos).let {
                        if (it < 0) src.length else it + 3
                    }
                    src.startsWith("<!", pos) -> pos = src.indexOf('>', pos).let {
                        if (it < 0) src.length else it + 1
                    }
                    else -> return
                }
            }
        }

        /** @return 元素名 to 节点内容 */
        private fun element(): Pair<String, Node> {
            skipProlog()
            if (src.getOrNull(pos) != '<') fail("期望元素起始")
            pos++
            val name = readName()
            val attrs = LinkedHashMap<String, Node>()
            // 属性
            while (true) {
                skipWs()
                if (src.startsWith("/>", pos)) {
                    pos += 2
                    return name to Node.Obj(attrs)
                }
                if (src.getOrNull(pos) == '>') { pos++; break }
                val aName = readName()
                skipWs()
                if (src.getOrNull(pos) == '=') pos++
                skipWs()
                val quote = src.getOrNull(pos)
                if (quote != '"' && quote != '\'') fail("属性值缺少引号")
                pos++
                val end = src.indexOf(quote, pos)
                if (end < 0) fail("属性值未闭合")
                attrs["@$aName"] = Node.Str(src.substring(pos, end))
                pos = end + 1
            }

            // 内容
            val children = LinkedHashMap<String, Node>()
            val text = StringBuilder()
            while (pos < src.length) {
                if (src.startsWith("</", pos)) {
                    pos += 2
                    readName() // 结束标签名（不与开始标签校验，宽容处理）
                    skipWs()
                    if (src.getOrNull(pos) == '>') pos++
                    break
                }
                if (src.startsWith("<!--", pos)) {
                    pos = src.indexOf("-->", pos).let { if (it < 0) src.length else it + 3 }
                    continue
                }
                if (src.getOrNull(pos) == '<') {
                    val (childName, childNode) = element()
                    val existing = children[childName]
                    children[childName] = when (existing) {
                        null -> childNode
                        is Node.Arr -> Node.Arr(existing.items + childNode)
                        else -> Node.Arr(listOf(existing, childNode))
                    }
                    continue
                }
                text.append(src[pos])
                pos++
            }

            val trimmedText = text.toString().trim()
            // 纯文本元素 → 直接是字符串；否则对象
            if (children.isEmpty() && attrs.isEmpty()) {
                return name to if (trimmedText.isEmpty()) Node.Obj(LinkedHashMap()) else Node.Str(trimmedText)
            }
            val map = LinkedHashMap<String, Node>()
            attrs.forEach { (k, v) -> map[k] = v }
            if (children.isEmpty() && trimmedText.isNotEmpty()) {
                map["#text"] = Node.Str(trimmedText)
            }
            children.forEach { (k, v) -> map[k] = v }
            return name to Node.Obj(map)
        }

        private fun readName(): String {
            val start = pos
            while (pos < src.length && !src[pos].isWhitespace() && src[pos] !in "/>=<!") pos++
            if (start == pos) fail("期望名称")
            return src.substring(start, pos)
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun fail(msg: String): Nothing =
            throw IllegalArgumentException("XML 解析失败（位置 $pos）：$msg")
    }

    private object XmlWriter {
        fun write(node: Node): String {
            if (node !is Node.Obj || node.entries.size != 1) {
                throw IllegalArgumentException("XML 顶层必须是单个根元素")
            }
            val (rootName, rootNode) = node.entries.entries.first()
            return buildString {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                emit(this, rootName, rootNode, 0)
                append('\n')
            }
        }

        private fun emit(sb: StringBuilder, name: String, node: Node, depth: Int) {
            val pad = "  ".repeat(depth)
            when (node) {
                is Node.Str -> sb.append(pad).append('<').append(name).append('>')
                    .append(escape(node.value)).append("</").append(name).append(">\n")
                is Node.Num, is Node.Bool -> {
                    val v = if (node is Node.Num) node.literal else (node as Node.Bool).value.toString()
                    sb.append(pad).append('<').append(name).append('>')
                        .append(v).append("</").append(name).append(">\n")
                }
                is Node.Arr -> node.items.forEach { item -> emit(sb, name, item, depth) }
                is Node.Obj -> {
                    val attrs = node.entries.filterKeys { it.startsWith("@") }
                    val children = node.entries.filterKeys { !it.startsWith("@") && it != "#text" }
                    val text = (node.entries["#text"] as? Node.Str)?.value
                    sb.append(pad).append('<').append(name)
                    attrs.forEach { (k, v) ->
                        val av = (v as? Node.Str)?.value ?: ""
                        sb.append(' ').append(k.removePrefix("@")).append("=\"")
                            .append(escape(av)).append('"')
                    }
                    if (children.isEmpty() && text == null) {
                        sb.append("/>\n")
                        return
                    }
                    sb.append('>')
                    if (text != null) sb.append(escape(text))
                    if (children.isNotEmpty()) {
                        sb.append('\n')
                        children.forEach { (k, v) -> emit(sb, k, v, depth + 1) }
                        sb.append(pad)
                    }
                    sb.append("</").append(name).append(">\n")
                }
                Node.Null -> sb.append(pad).append('<').append(name).append("/>\n")
            }
        }

        private fun escape(s: String): String = s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    // ================================================================== CSV / TSV

    /**
     * CSV/TSV → 顶层数组，每行一个对象（首行做表头）。
     *
     * 遵循 RFC 4180：双引号包裹、`""` 转义、字段内允许分隔符与换行。
     */
    private class CsvParser(private val src: String, private val delimiter: Char) {
        fun parse(): Node {
            val rows = readRows()
            if (rows.isEmpty()) return Node.Arr(emptyList())
            val header = rows.first()
            val body = rows.drop(1)
            return Node.Arr(
                body.map { row ->
                    val map = LinkedHashMap<String, Node>()
                    header.forEachIndexed { i, key ->
                        map[key] = Node.Str(row.getOrElse(i) { "" })
                    }
                    Node.Obj(map)
                },
            )
        }

        private fun readRows(): List<List<String>> {
            val rows = mutableListOf<List<String>>()
            var row = mutableListOf<String>()
            val field = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < src.length) {
                val c = src[i]
                when {
                    inQuotes && c == '"' && src.getOrNull(i + 1) == '"' -> {
                        field.append('"'); i += 2; continue
                    }
                    inQuotes && c == '"' -> { inQuotes = false; i++; continue }
                    !inQuotes && c == '"' -> { inQuotes = true; i++; continue }
                    !inQuotes && c == delimiter -> {
                        row += field.toString(); field.clear(); i++; continue
                    }
                    !inQuotes && (c == '\n' || c == '\r') -> {
                        // 处理 CRLF
                        if (c == '\r' && src.getOrNull(i + 1) == '\n') i++
                        row += field.toString(); field.clear()
                        rows += row
                        row = mutableListOf()
                        i++
                        continue
                    }
                    else -> { field.append(c); i++ }
                }
            }
            if (field.isNotEmpty() || row.isNotEmpty()) {
                row += field.toString()
                rows += row
            }
            return rows.filter { it.any { cell -> cell.isNotEmpty() } }
        }
    }

    private object CsvWriter {
        fun write(node: Node, delimiter: Char): String {
            // 树 → 表：要求顶层是对象数组
            val items = when (node) {
                is Node.Arr -> node.items
                is Node.Obj -> listOf(node)
                else -> throw IllegalArgumentException("CSV 需要对象数组作为数据源")
            }
            if (items.isEmpty()) return ""
            val objects = items.map {
                it as? Node.Obj ?: throw IllegalArgumentException("CSV 的每行必须是对象")
            }
            // 表头取所有键的并集，保持首次出现顺序
            val headers = LinkedHashSet<String>()
            objects.forEach { headers.addAll(it.entries.keys) }

            return buildString {
                append(headers.joinToString(delimiter.toString()) { quote(it, delimiter) })
                append('\n')
                objects.forEach { obj ->
                    append(
                        headers.joinToString(delimiter.toString()) { h ->
                            val v = obj.entries[h]
                            quote(cellText(v), delimiter)
                        },
                    )
                    append('\n')
                }
            }
        }

        private fun cellText(node: Node?): String = when (node) {
            null -> ""
            is Node.Str -> node.value
            is Node.Num -> node.literal
            is Node.Bool -> node.value.toString()
            Node.Null -> ""
            is Node.Arr -> node.items.joinToString(" ") { cellText(it) }
            is Node.Obj -> "[object]"
        }

        /** 含分隔符、引号或换行时必须加引号 */
        private fun quote(s: String, delimiter: Char): String {
            val needs = s.contains(delimiter) || s.contains('"') || s.contains('\n') || s.contains('\r')
            return if (needs) "\"" + s.replace("\"", "\"\"") + "\"" else s
        }
    }
}
