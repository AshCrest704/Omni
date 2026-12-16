package com.ashcrest.omni.parser.core

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * [MediaInfo] 的 JSON 编解码（用于解析结果缓存）。
 *
 * ## 为什么手写而不是 `@Serializable`
 *
 * `MediaInfo` 里 `Platform` / `MediaType` 是枚举，`extras` 是 `List<Pair<...>>`，
 * 直接加 `@Serializable` 要连带改枚举与 Pair 的序列化器。手写一个字段级
 * 编解码器只有几十行，且**缓存格式的演进完全可控** —— 旧缓存解析失败时
 * 调用方直接丢弃并重新解析即可。
 */
object MediaInfoJson {

    private val Json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun encode(info: MediaInfo): String = buildJsonObject {
        put("platform", info.platform.key)
        put("type", info.type.name)
        put("workId", info.workId)
        put("title", info.title)
        put("author", info.author)
        put("avatar", info.avatar)
        put("cover", info.cover)
        info.url?.let { put("url", it) }
        put("images", strings(info.images))
        put("liveVideos", strings(info.liveVideos))
        put("musicUrl", info.musicUrl)
        put("musicTitle", info.musicTitle)
        put("durationMs", info.durationMs)
        put("publishTimeMs", info.publishTimeMs)
        put("quality", info.quality)
        put("variants", buildJsonArray {
            info.variants.forEach { v ->
                add(buildJsonObject {
                    put("id", v.id)
                    put("label", v.label)
                    put("detail", v.detail)
                    put("url", v.url)
                    put("backups", strings(v.backups))
                    put("hasAudio", v.hasAudio)
                    put("width", v.width)
                    put("height", v.height)
                    put("bitrate", v.bitrate)
                    v.mimeType?.let { put("mimeType", it) }
                })
            }
        })
        put("referer", info.referer)
        put("userAgent", info.userAgent)
        put("extras", buildJsonArray {
            info.extras.forEach { (k, v) ->
                add(buildJsonArray { add(JsonPrimitive(k)); add(JsonPrimitive(v)) })
            }
        })
        put("note", info.note)
    }.toString()

    fun decode(payload: String): MediaInfo? = runCatching {
        val o = Json.parseToJsonElement(payload).jsonObject
        MediaInfo(
            platform = Platform.fromKey(o["platform"]?.jsonPrimitive?.content),
            type = MediaType.valueOf(o["type"]?.jsonPrimitive?.content ?: "UNKNOWN"),
            workId = o["workId"]?.jsonPrimitive?.content.orEmpty(),
            title = o["title"]?.jsonPrimitive?.content.orEmpty(),
            author = o["author"]?.jsonPrimitive?.content.orEmpty(),
            avatar = o["avatar"]?.jsonPrimitive?.content.orEmpty(),
            cover = o["cover"]?.jsonPrimitive?.content.orEmpty(),
            url = o["url"]?.jsonPrimitive?.content,
            images = readStrings(o["images"]),
            liveVideos = readStrings(o["liveVideos"]),
            musicUrl = o["musicUrl"]?.jsonPrimitive?.content.orEmpty(),
            musicTitle = o["musicTitle"]?.jsonPrimitive?.content.orEmpty(),
            durationMs = o["durationMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            publishTimeMs = o["publishTimeMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            quality = o["quality"]?.jsonPrimitive?.content.orEmpty(),
            variants = (o["variants"] as? JsonArray)?.mapNotNull { el ->
                val v = el as? JsonObject ?: return@mapNotNull null
                TrackVariant(
                    id = v["id"]?.jsonPrimitive?.content.orEmpty(),
                    label = v["label"]?.jsonPrimitive?.content.orEmpty(),
                    detail = v["detail"]?.jsonPrimitive?.content.orEmpty(),
                    url = v["url"]?.jsonPrimitive?.content.orEmpty(),
                    backups = readStrings(v["backups"]),
                    hasAudio = v["hasAudio"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true,
                    width = v["width"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                    height = v["height"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                    bitrate = v["bitrate"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    mimeType = v["mimeType"]?.jsonPrimitive?.content,
                )
            }.orEmpty(),
            referer = o["referer"]?.jsonPrimitive?.content.orEmpty(),
            userAgent = o["userAgent"]?.jsonPrimitive?.content.orEmpty(),
            extras = (o["extras"] as? JsonArray)?.mapNotNull { el ->
                val arr = el as? JsonArray ?: return@mapNotNull null
                val k = arr.getOrNull(0)?.jsonPrimitive?.content ?: return@mapNotNull null
                val v = arr.getOrNull(1)?.jsonPrimitive?.content.orEmpty()
                k to v
            }.orEmpty(),
            note = o["note"]?.jsonPrimitive?.content.orEmpty(),
        )
    }.getOrNull()

    private fun strings(list: List<String>): JsonElement =
        buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }

    private fun readStrings(el: JsonElement?): List<String> =
        (el as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull() }.orEmpty()

    private fun JsonPrimitive.contentOrNull(): String? = content

    /** 编码整个解析结果列表 */
    fun encodeList(list: List<MediaInfo>): String =
        buildJsonArray { list.forEach { add(Json.parseToJsonElement(encode(it))) } }.toString()

    /** 解码解析结果列表；解析失败返回 null */
    fun decodeList(payload: String): List<MediaInfo>? = runCatching {
        (Json.parseToJsonElement(payload) as? JsonArray)?.mapNotNull { el ->
            decode(el.toString())
        }
    }.getOrNull()
}
