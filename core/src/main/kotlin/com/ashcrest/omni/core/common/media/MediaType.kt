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
