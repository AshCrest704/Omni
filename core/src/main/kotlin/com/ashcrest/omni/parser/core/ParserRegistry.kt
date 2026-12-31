package com.ashcrest.omni.parser.core

import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.url.Urls
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 解析器注册表。
 *
 * ## 顺序即优先级
 *
 * **按注册顺序排列**：更具体的链接规则（如抖音主页、豆包视频）必须
 * 排在更宽泛的规则（如抖音通用）之前，否则会被前者吃掉。
 * 这个顺序由 `ParserModule` 里的注册先后决定，不引入额外的优先级抽象 ——
 * 早先有过 `PrioritizedParser` + `sortedBy { it.priority }`，但没有任何解析器
 * 实现它，所有实例都取默认值 100，`sortedBy` 是稳定排序 ⇒ 恒等于原序。
 * 既然顺序完全由注册决定，这层抽象只会让读者误以为存在优先级机制。
 */
class ParserRegistry(
    parsers: List<IParser>,
) {
    private val ordered: List<IParser> = parsers

    /** 全部已注册的平台 */
    val platforms: List<Platform> get() = ordered.map { it.platform }

    /** 找到第一个能处理该链接的解析器 */
    fun find(url: String): IParser? =
        ordered.firstOrNull { runCatching { it.matches(url) }.getOrDefault(false) }

    /**
     * 识别链接所属平台，不做网络请求。
     *
     * 首页要在用户粘贴后立刻显示「识别到抖音」徽标，
     * 不能为了这个去发请求。
     */
    fun detect(url: String): Platform =
        find(url)?.platform ?: Platform.UNKNOWN

    /** 解析。找不到解析器时返回明确的中文错误。 */
    suspend fun parse(url: String): ParseResult {
        val normalized = Urls.extractFirst(url) ?: url.trim()
        if (normalized.isBlank()) {
            return ParseResult.Failure(
                com.ashcrest.omni.core.common.result.AppError.EMPTY_LINK,
                "请先粘贴作品链接",
            )
        }
        val parser = find(normalized) ?: return ParseResult.Failure(
            com.ashcrest.omni.core.common.result.AppError.UNSUPPORTED_LINK,
            "暂不支持该链接，请确认是作品分享页地址",
        )
        return parser.parse(normalized)
    }
}

/**
 * 各平台共用的抓取与容错工具。
 *
 * ## 为什么集中在这里
 *
 * 15 个平台模块有大量完全相同的逻辑：从 HTML 里抠 `window.XXX = {...}`、
 * 把非法 JSON 清洗成合法、按路径安全取值。每个模块抄一份必然走样，
 * 统一放这里才能保证「改一处，全部受益」。
 */
object ParseSupport {

    /** 宽松 JSON：允许注释、尾逗号、未加引号的 key（平台返回的常见脏数据） */
    val lenientJson: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        allowTrailingComma = true
        allowComments = true
        explicitNulls = false
    }

    /**
     * 从 HTML 里抠出 `window.<name> = {...}` 的 JSON 主体。
     *
     * 用括号配对而不是正则贪婪匹配：页面里往往有多段 script，
     * 贪婪正则会一路吃到文件末尾，非贪婪又会在大括号嵌套时提前截断。
     */
    fun extractJsonAssignment(html: String, vararg markers: String): String? {
        for (marker in markers) {
            val idx = html.indexOf(marker)
            if (idx < 0) continue
            val braceStart = html.indexOf('{', idx)
            if (braceStart < 0) continue
            val body = balancedObject(html, braceStart) ?: continue
            if (body.length > 2) return body
        }
        return null
    }

    /**
     * 从 [start]（必须是 `{`）开始做括号配对，返回包含首尾大括号的完整对象。
     *
     * 正确跳过字符串字面量里的 `{` `}` 与转义引号 —— 平台文案里
     * 含大括号和引号是常态，不处理必然截断。
     */
    fun balancedObject(text: String, start: Int): String? {
        if (start !in text.indices || text[start] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        var i = start
        while (i < text.length) {
            val c = text[i]
            when {
                escaped -> escaped = false
                inString && c == '\\' -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> depth++
                c == '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
            i++
        }
        return null
    }

    /**
     * 把平台返回的「伪 JSON」清洗成可解析的文本。
     *
     * 处理三类脏数据：
     * 1. 裸 `undefined` → `null`（小红书 `__INITIAL_STATE__` 必踩）
     * 2. 函数体 `function(){...}` → `null`（快手 APOLLO_STATE）
     * 3. 尾逗号 `,]` `,}` → 去掉
     */
    fun sanitizeJson(raw: String): String {
        var s = raw
        // 裸 undefined（不在字符串里）→ null
        s = s.replace(UNDEFINED_VALUE, ":null")
        s = s.replace(UNDEFINED_ARRAY, "[null")
        // 函数体 → null
        s = s.replace(FUNCTION_VALUE, ":null")
        // 快手 APOLLO_STATE 的 `;(:());` 残渣
        s = s.replace(APOLLO_RESIDUE, "")
        // 尾逗号
        s = s.replace(TRAILING_COMMA, "$1")
        return s
    }

    private val UNDEFINED_VALUE = Regex(""":\s*undefined\b""")
    private val UNDEFINED_ARRAY = Regex("""\[\s*undefined\b""")
    private val FUNCTION_VALUE = Regex(""":\s*function\s*\([^)]*\)\s*\{""")
    private val APOLLO_RESIDUE = Regex(""";\s*\(\s*:\s*\(\s*\)\s*\)\s*;""")
    private val TRAILING_COMMA = Regex(""",\s*([}\]])""")

    /**
     * 安全取 JSON 路径，任一层缺失返回 null，绝不抛异常。
     *
     * 平台改版时最常见的表现就是「某一层 key 没了」，
     * 用这个函数可以让整条取值链自然降级而不是崩溃。
     */
    fun JsonElement?.at(vararg keys: String): JsonElement? {
        var current: JsonElement? = this
        for (key in keys) {
            current = when (val c = current) {
                is JsonObject -> c[key]
                is kotlinx.serialization.json.JsonArray ->
                    key.toIntOrNull()?.let { c.getOrNull(it) }
                else -> null
            } ?: return null
        }
        return current
    }

    /**
     * 取字符串，非字符串返回 null。
     *
     * ## `JsonNull` 必须显式排除
     *
     * `JsonNull` 是 `JsonPrimitive` 的**子类**，它的 `content` 是字面量 `"null"`。
     * 只判 `is JsonPrimitive` 会让 JSON 里的 `null` 变成字符串 `"null"`，
     * 于是 `["a", null, "b"]` 会被读成 `["a", "null", "b"]` ——
     * 下游把它当成真实 URL 去请求，得到一个 404。
     */
    fun JsonElement?.str(): String? = when (this) {
        null, is kotlinx.serialization.json.JsonNull -> null
        is JsonPrimitive -> content
        else -> null
    }

    /**
     * 从多个候选 key 里取第一个非空字符串，全部缺失时返回空串。
     *
     * 平台改版经常只是**换个 key 名**（`play_addr` → `playAddr`），
     * 给出多个候选能直接兼容，不必等改版。
     *
     * 返回非空类型是刻意的：调用方拿到的就是「可用文本」，
     * 不必每处都写 `?: ""` 或 `.orEmpty()`。
     */
    fun JsonElement?.str(vararg keys: String): String {
        val obj = this.obj() ?: return ""
        for (key in keys) {
            val value = obj[key]?.str()
            if (!value.isNullOrBlank()) return value
        }
        return ""
    }

    /** 取整数，失败返回 0 */
    fun JsonElement?.int(): Int =
        runCatching { this?.jsonPrimitive?.content?.toIntOrNull() }.getOrNull() ?: 0

    /** 从多个候选 key 里取第一个非零整数 */
    fun JsonElement?.int(vararg keys: String): Int {
        val obj = this.obj() ?: return 0
        for (key in keys) {
            val value = obj[key]?.int() ?: continue
            if (value != 0) return value
        }
        return 0
    }

    /** 取长整数，失败返回 0 */
    fun JsonElement?.long(): Long =
        runCatching { this?.jsonPrimitive?.content?.toLongOrNull() }.getOrNull() ?: 0

    /** 从多个候选 key 里取第一个非零长整数 */
    fun JsonElement?.long(vararg keys: String): Long {
        val obj = this.obj() ?: return 0
        for (key in keys) {
            val value = obj[key]?.long() ?: continue
            if (value != 0L) return value
        }
        return 0L
    }

    /** 取布尔 */
    fun JsonElement?.bool(): Boolean =
        runCatching { this?.jsonPrimitive?.content?.toBooleanStrictOrNull() }.getOrNull() ?: false

    /** 取数组，失败返回空列表 */
    fun JsonElement?.arr(): List<JsonElement> =
        runCatching { this?.jsonArray?.toList() }.getOrNull() ?: emptyList()

    /**
     * 取数组里的全部非空字符串。
     *
     * 平台的 `url_list` / `urlList` 里经常混着 `null` 与空串，
     * 直接 `map { it.str() }` 会得到 `List<String?>`，下游每次都要再过滤一遍。
     */
    fun JsonElement?.strings(): List<String> =
        arr().mapNotNull { element -> element.str()?.takeIf { it.isNotBlank() } }

    /**
     * 列表版本：已经 `arr()` 出来的列表再取字符串。
     *
     * 加这个重载是因为链式调用里常写成 `node.at("x").arr().strings()` ——
     * 此时接收者已是 `List<JsonElement>`，不是 `JsonElement?`。
     */
    fun List<JsonElement>.strings(): List<String> =
        mapNotNull { element -> element.str()?.takeIf { it.isNotBlank() } }

    /** 取对象 */
    fun JsonElement?.obj(): JsonObject? = runCatching { this?.jsonObject }.getOrNull()

    /** 豆包 / 即梦共用的 SSR 标记顺序（含 `_SSR_DATA`）。 */
    val ROUTER_MARKERS: List<String> = listOf(
        "window._ROUTER_DATA",
        "window.__INITIAL_STATE__",
        "window._SSR_DATA",
        "RENDER_DATA",
    )

    /** 皮皮虾 / 皮皮搞笑共用的 SSR 标记顺序（含 `_SSR_HYDRATED_DATA`）。 */
    val SSR_HYDRATED_MARKERS: List<String> = listOf(
        "window._SSR_HYDRATED_DATA",
        "window.__INITIAL_STATE__",
        "window._ROUTER_DATA",
        "RENDER_DATA",
    )

    /** 抖音 / 快手等通用短链 `/s/xxxxxx` 正则。 */
    val SHORT_SLUG_REGEX: Regex = Regex("""/s/([a-zA-Z0-9]{6,})""")

    /**
     * 按分辨率面积、再按码率降序排列轨道档位。
     *
     * 各平台（BaseParser / 皮皮系 / 抖音）此前各写一份相同实现，统一收在这里。
     */
    fun sortVariants(variants: List<TrackVariant>): List<TrackVariant> =
        variants.distinctBy { it.url }.sortedWith(
            compareByDescending<TrackVariant> { it.width.toLong() * it.height }
                .thenByDescending { it.bitrate },
        )

    /** 无媒体可下载的统一错误文案（按平台名词参数化）。 */
    fun noMediaMessage(noun: String): String = "该${noun}没有可下载的内容"

    /**
     * 在多个 SSR JSON 标记中依次查找第一个满足条件的对象节点。
     *
     * 对每个标记解析出的 root，按 [predicates] 顺序依次尝试（先精确匹配、再回退）。
     * 抽壳逻辑：`extractJsonAssignment` → `sanitizeJson` → `lenientJson.parseToJsonElement`
     * → `findFirst`。各平台的 predicate 由调用方传入，不做大一统合并。
     */
    fun findFirstWithMedia(
        html: String,
        markers: List<String>,
        vararg predicates: (JsonObject) -> Boolean,
    ): JsonObject? {
        for (marker in markers) {
            val json = extractJsonAssignment(html, marker) ?: continue
            val root = runCatching {
                lenientJson.parseToJsonElement(sanitizeJson(json)).obj()
            }.getOrNull() ?: continue
            for (predicate in predicates) {
                findFirst(root, predicate)?.let { return it }
            }
        }
        return null
    }

    /**
     * 在任意深度的 JSON 树里找第一个满足条件的节点。
     *
     * 平台接口经常把同一份数据放在 `data` / `aweme_detail` / `item_list[0]`
     * 等不同位置，写死路径会随改版失效。深度搜索 + 条件判定更抗改版。
     */
    fun findFirst(root: JsonElement?, predicate: (JsonObject) -> Boolean): JsonObject? {
        if (root == null) return null
        val queue = ArrayDeque<JsonElement>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard < 20_000) {
            guard++
            when (val node = queue.removeFirst()) {
                is JsonObject -> {
                    if (predicate(node)) return node
                    node.values.forEach { queue.add(it) }
                }
                is kotlinx.serialization.json.JsonArray -> node.forEach { queue.add(it) }
                else -> Unit
            }
        }
        return null
    }
}
