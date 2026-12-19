package com.ashcrest.omni.parser.common

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.int
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.ParseSupport.strings
import com.ashcrest.omni.core.common.media.QualityLabel
import com.ashcrest.omni.parser.core.TrackVariant
import kotlinx.serialization.json.JsonObject

/** 皮皮虾 / 皮皮搞笑两个同构平台的差异参数。 */
data class PipixFamilyConfig(
    val platform: Platform,
    val referer: String,
    val userAgent: String,
    val idPrefix: String,
    val titlePrefix: String,
    val coverFallbackKeys: List<String>,
    val https: (String) -> String,
)

private fun sortVariants(variants: List<TrackVariant>): List<TrackVariant> =
    variants.distinctBy { it.url }.sortedWith(
        compareByDescending<TrackVariant> { it.width.toLong() * it.height }
            .thenByDescending { it.bitrate },
    )

private fun labelOf(width: Int, height: Int): String = QualityLabel.fromResolution(width, height)

/**
 * 皮皮系（皮皮虾 / 皮皮搞笑）的 `toMedia` 共享映射。
 *
 * 两个平台页面结构几乎一致：`content`/`author`/`cover`/`duration` + `image_list` 图集
 * 或 `video.video_list` 多档视频。仅 id 前缀、默认标题、封面回退 key 不同，由
 * [PipixFamilyConfig] 注入。
 */
fun mapPipixFamily(
    node: JsonObject,
    itemId: String,
    config: PipixFamilyConfig,
): MediaInfo? {
    val content = node.str("content", "title", "text")
    val author = node.at("author").obj()?.str("name", "nickname").orEmpty()
    val cover = node.at("video").obj()?.at("cover_image").obj()?.str("url").orEmpty()
        .ifBlank { node.str(*config.coverFallbackKeys.toTypedArray()) }
    val durationMs = node.int("duration").toLong() * 1000

    val images = node.at("image_list").arr()
        .mapNotNull { it.obj()?.at("url_list").strings().firstOrNull() }
        .map { config.https(it) }
        .filter { it.isNotBlank() }

    if (images.isNotEmpty()) {
        return MediaInfo(
            platform = config.platform,
            type = MediaType.IMAGE,
            workId = itemId,
            title = content.ifBlank { "${config.titlePrefix} $itemId" },
            author = author,
            cover = cover.ifBlank { images.first() },
            images = images,
            quality = "${images.size} 张图片",
            referer = config.referer,
            userAgent = config.userAgent,
            extras = listOf("图片数" to images.size.toString()),
        )
    }

    val videoNode = node.at("video").obj() ?: return null
    val variants = videoNode.at("video_list").obj()?.entries
        ?.mapNotNull { (key, value) ->
            val obj = value.obj() ?: return@mapNotNull null
            val url = obj.at("url_list").strings().firstOrNull() ?: return@mapNotNull null
            val width = obj.int("width")
            val height = obj.int("height")
            TrackVariant(
                id = "${config.idPrefix}:$key",
                label = obj.str("definition").ifBlank { labelOf(width, height) },
                detail = key,
                url = config.https(url),
                hasAudio = true,
                width = width,
                height = height,
            )
        }
        ?.let(::sortVariants)
        .orEmpty()

    val primary = variants.firstOrNull() ?: run {
        val direct = videoNode.at("url_list").strings().firstOrNull() ?: return null
        TrackVariant(id = "${config.idPrefix}:direct", label = "默认画质", detail = "", url = config.https(direct))
    }

    return MediaInfo(
        platform = config.platform,
        type = MediaType.VIDEO,
        workId = itemId,
        title = content.ifBlank { "${config.titlePrefix} $itemId" },
        author = author,
        cover = config.https(cover),
        url = primary.url,
        durationMs = durationMs,
        quality = primary.label,
        variants = variants.ifEmpty { listOf(primary) },
        referer = config.referer,
        userAgent = config.userAgent,
    )
}
