package com.ashcrest.omni.core.common.media

/**
 * 媒体内容类型。
 *
 * 与 UI 的「下载内容勾选」一一对应：
 * - [VIDEO] 视频主链
 * - [IMAGE] 图集中的静态图
 * - [LIVE] 实况照片（原图 + 视频 + 合成动图三份产物）
 * - [AUDIO] 音频轨（DASH 音轨 / 图集配乐）
 */
enum class MediaType {
    VIDEO,
    IMAGE,
    LIVE,
    AUDIO,
    UNKNOWN,
    ;

    val label: String
        get() = when (this) {
            VIDEO -> "视频"
            IMAGE -> "图集"
            LIVE -> "实况"
            AUDIO -> "音频"
            UNKNOWN -> "未知"
        }
}

/** 打开/分享时用于提示的资源类型。 */
enum class ResourceKind(val label: String) {
    IMAGE("图片"),
    VIDEO("视频"),
    AUDIO("音频"),
    DOCUMENT("文件"),
}

/** 根据 MIME / 扩展名判断资源属于图片、视频还是音频（默认按普通文件处理）。 */
fun detectResourceKind(context: android.content.Context, uri: android.net.Uri?, hint: String): ResourceKind {
    val mime = runCatching { uri?.let { context.contentResolver.getType(it) } }.getOrNull()
        ?.substringBefore(';')?.trim()?.lowercase()
    if (!mime.isNullOrEmpty()) {
        when {
            mime.startsWith("image/") -> return ResourceKind.IMAGE
            mime.startsWith("video/") -> return ResourceKind.VIDEO
            mime.startsWith("audio/") -> return ResourceKind.AUDIO
        }
    }
    val ext = (hint.substringAfterLast('/').substringAfterLast('.').ifBlank {
        uri?.lastPathSegment?.substringAfterLast('.', "").orEmpty()
    }).lowercase()
    return when (ext) {
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif",
        "tif", "tiff", "ico", "tga", "ppm", "dds",
        -> ResourceKind.IMAGE
        "mp4", "m4v", "mkv", "mov", "webm", "ts", "avi", "flv", "wmv", "3gp",
        "mpg", "mpeg", "vob", "ogv", "f4v", "asf",
        -> ResourceKind.VIDEO
        "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus" -> ResourceKind.AUDIO
        else -> ResourceKind.DOCUMENT
    }
}

/**
 * 解析器与下载器约定的 `MediaInfo.extras` key。
 *
 * 生产方（解析器）与消费方（DownloadPlanner / HomeViewModel）必须使用同一份常量，
 * 避免字符串字面量不一致导致音轨静默丢失。
 */
object MediaExtras {
    /** DASH / YouTube 分离音轨的直链 */
    const val AUDIO_TRACK_KEY = "音频轨"
}
