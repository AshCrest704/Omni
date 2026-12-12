package com.ashcrest.omni.parser.douyin

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 抖音 JSON 的取值扩展。
 *
 * 这些是**纯读取**工具：任何一层缺失都返回空值，绝不抛异常。
 * 平台改版最常见的表现就是「某一层 key 没了」，
 * 用这些函数可以让整条取值链自然降级，而不是让解析整体崩掉。
 */

/** 取字符串；非原始值或 null 返回空串 */
internal fun JsonElement?.asString(): String = when (this) {
    null, is JsonNull -> ""
    is JsonPrimitive -> content
    else -> ""
}

/** 取对象 */
internal fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

/** 取数组 */
internal fun JsonElement?.asArray(): JsonArray? = this as? JsonArray

/** 取整数，缺失或非数字返回 0 */
internal fun JsonElement?.asInt(): Int = when (this) {
    null, is JsonNull -> 0
    is JsonPrimitive -> content.toIntOrNull() ?: content.toDoubleOrNull()?.toInt() ?: 0
    else -> 0
}

/** 取长整数 */
internal fun JsonElement?.asLong(): Long = when (this) {
    null, is JsonNull -> 0L
    is JsonPrimitive -> content.toLongOrNull() ?: content.toDoubleOrNull()?.toLong() ?: 0L
    else -> 0L
}

/**
 * 从候选 key 里取第一个存在的**对象**。
 *
 * ## 为什么需要它（真实故障）
 *
 * `ParseSupport.at("a", "b")` 是**路径**访问：它等价于 `this["a"]["b"]`，
 * 不是「a 或 b 任取其一」。原实现把 `item.at("video", "videoInfoRes")`
 * 当成「video 或 videoInfoRes」用，实际取的是 `item.video.videoInfoRes` ——
 * 抖音的作品节点里根本不存在这一层，于是 `video` 恒为 null，
 * 所有**视频**作品都走到「该作品没有可下载的资源 可能仅部分可见」。
 * 图文作品因为 `images` 单独取值不受影响，所以故障表现为「图能解析、视频不能」。
 *
 * 候选 key 必须用这个函数取，路径访问才用 [ParseSupport.at]。
 */
internal fun JsonObject.objectFrom(vararg keys: String): JsonObject? {
    for (key in keys) {
        val obj = this[key].asObject()
        if (obj != null) return obj
    }
    return null
}

/** 从候选 key 里取第一个非空数组；全部缺失返回空数组 */
internal fun JsonObject.arrayFrom(vararg keys: String): JsonArray {
    for (key in keys) {
        val arr = this[key].asArray()
        if (arr != null && arr.isNotEmpty()) return arr
    }
    return JsonArray(emptyList())
}

/** 从候选 key 里取第一个存在的节点 */
internal fun JsonObject.pick(vararg keys: String): JsonElement? {
    for (key in keys) {
        val value = this[key]
        if (value != null && value !is JsonNull) return value
    }
    return null
}

/** 从候选 key 里取第一个非空字符串 */
internal fun JsonObject.str(vararg keys: String): String {
    for (key in keys) {
        val value = this[key] ?: continue
        val text = value.asString()
        if (text.isNotBlank()) return text
    }
    return ""
}

/** 从候选 key 里取第一个非零整数 */
internal fun JsonObject.int(vararg keys: String): Int {
    for (key in keys) {
        val value = this[key] ?: continue
        val n = value.asInt()
        if (n != 0) return n
    }
    return 0
}

/** 从候选 key 里取第一个非零长整数 */
internal fun JsonObject.long(vararg keys: String): Long {
    for (key in keys) {
        val value = this[key] ?: continue
        val n = value.asLong()
        if (n != 0L) return n
    }
    return 0L
}

/** 数组里的全部非空字符串 */
internal fun JsonArray?.stringsOrEmpty(): List<String> =
    this?.mapNotNull { element -> element.asString().ifBlank { null } } ?: emptyList()

/**
 * 从候选 key 里取第一个「带 url_list 的对象」的首个地址。
 *
 * 抖音的图片/封面/头像都是这种形态：`{ "url_list": ["https://..."] }`。
 */
internal fun JsonObject.firstUrlFrom(vararg keys: String): String? {
    for (key in keys) {
        val obj = this[key].asObject() ?: continue
        val url = obj["url_list"].asArray()?.firstOrNull()?.asString()
            ?: obj["urlList"].asArray()?.firstOrNull()?.asString()
        if (!url.isNullOrBlank()) return url
    }
    return null
}
