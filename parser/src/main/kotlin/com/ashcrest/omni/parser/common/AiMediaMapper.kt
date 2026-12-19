package com.ashcrest.omni.parser.common

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.core.common.media.QualityLabel
import com.ashcrest.omni.parser.core.TrackVariant
import kotlinx.serialization.json.JsonObject

/** AI 视频/图集共享映射的差异参数（豆包 / 即梦）。 */
data class AiMediaConfig(
    val platform: Platform,
    val referer: String,
    val userAgent: String,
    val idPrefix: String,
    val videoTitlePrefix: String,
    val imageTitlePrefix: String,
    val note: String,
    val https: (String) -> String,
    /** 解析视频字段：返回 (直链, 封面, 宽, 高, 时长ms)。 */
    val videoFields: (JsonObject) -> AiVideoFields?,
    /** 解析图集 URL 列表。 */
    val imageUrls: (JsonObject) -> List<String>,
    /** 取标题。 */
    val titleOf: (JsonObject) -> String,
    /** 图集封面（可为空串，回退到首图）。 */
    val coverOf: (JsonObject) -> String,
)

data class AiVideoFields(
    val directUrl: String,
    val cover: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
)

/**
 * 豆包 / 即梦共用的 AI 内容映射：优先 AI 视频直链，否则回退图集。
 *
 * 两个平台的字段 key 与兜底策略不同，由 [AiMediaConfig] 注入；共享的是
 * TrackVariant 构造、MediaInfo 组装与 note 文案。
 */
fun mapAiMedia(node: JsonObject, itemId: String, config: AiMediaConfig): MediaInfo? {
    val title = config.titleOf(node)
    val video = config.videoFields(node)
    if (video != null && video.directUrl.isNotBlank()) {
        val variant = TrackVariant(
            id = "${config.idPrefix}:main",
            label = QualityLabel.fromResolution(video.width, video.height),
            detail = "",
            url = config.https(video.directUrl),
            hasAudio = true,
            width = video.width,
            height = video.height,
        )
        return MediaInfo(
            platform = config.platform,
            type = MediaType.VIDEO,
            workId = itemId,
            title = title.ifBlank { "${config.videoTitlePrefix} $itemId" },
            cover = config.https(video.cover),
            url = variant.url,
            durationMs = video.durationMs,
            quality = variant.label,
            variants = listOf(variant),
            referer = config.referer,
            userAgent = config.userAgent,
            note = config.note,
        )
    }

    val images = config.imageUrls(node).map { config.https(it) }
    if (images.isEmpty()) return null
    val cover = config.coverOf(node)
    return MediaInfo(
        platform = config.platform,
        type = MediaType.IMAGE,
        workId = itemId,
        title = title.ifBlank { "${config.imageTitlePrefix} $itemId" },
        cover = cover.ifBlank { images.first() },
        images = images,
        quality = "${images.size} 张图片",
        referer = config.referer,
        userAgent = config.userAgent,
        note = config.note,
    )
}
