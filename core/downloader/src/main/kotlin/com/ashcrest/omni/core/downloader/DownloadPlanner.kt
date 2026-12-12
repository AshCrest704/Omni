package com.ashcrest.omni.core.downloader

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.text.MediaNames
import com.ashcrest.omni.core.common.media.OmniPaths
import com.ashcrest.omni.core.downloader.engine.MediaStoreWriter
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.TrackVariant

/**
 * 一次下载任务的内容勾选。
 *
 * 全部为可空 [Boolean]：`null` 表示「跟随全局设置」，
 * **不能与 `false` 混同** —— 否则任务崩溃恢复后会丢失用户的显式选择。
 */
data class DownloadSpec(
    val wantsVideo: Boolean? = null,
    val wantsImage: Boolean? = null,
    val wantsLive: Boolean? = null,
    val wantsAudio: Boolean? = null,
    /** 指定清晰度档位 ID；null 表示用最高档 */
    val variantId: String? = null,
)

/**
 * 一个待落盘的产物。
 *
 * 由 [DownloadPlanner] 从 [MediaInfo] 展开得到，是下载引擎唯一的输入形态。
 * 下载引擎**不认识平台**，只吃这个结构。
 */
data class MediaJob(
    /** 稳定主键：`平台:作品ID:角色:序号` */
    val jobKey: String,
    val platform: Platform,
    val workId: String,
    val title: String,
    val author: String,
    val cover: String,
    val mediaType: MediaType,

    /** 直链 */
    val url: String,
    /** 备用直链 */
    val backups: List<String> = emptyList(),
    val referer: String = "",
    val userAgent: String = "",

    /** 最终文件名（含扩展名） */
    val fileName: String,
    /** 目标相对目录（如 `Download/Omni`） */
    val relativeDir: String = "",
    val mimeType: String = "",
) {
    val allUrls: List<String> get() = listOf(url) + backups
}

/**
 * 把 [MediaInfo] 展开成具体的下载任务。
 *
 * ## 下载顺序（硬性）
 *
 * 图片 → 动图 → 视频 → 音频。
 *
 * 实现上分四个阶段而不是「逐张图把三份一起产出」：
 * 用户对顺序的感知来自**文件出现的时间**。若一张图产出三份再处理下一张，
 * 用户会看到图片和动图交错出现；分阶段后先看到所有图片、再看到动图，符合预期。
 *
 * ## 实况内容产出三份
 *
 * | 产物 | 文件名 | 用途 |
 * |---|---|---|
 * | 原图 | `{文案}-原图-1.jpg` | 静态封面 |
 * | 视频 | `{文案}-视频-1.mp4` | 直接播放 |
 * | 动图 | `{文案}-动图-1.jpg` | 兼容 iOS 实况 / Android Motion Photo |
 *
 * 三者文件名必须互不相同，否则会互相覆盖。
 */
object DownloadPlanner {

    /**
     * 展开下载任务。
     *
     * @param contents 内容勾选（已与全局设置合并后的最终值）
     * @param useTitleAsFileName 是否用作品文案作文件名
     * @param groupByPlatformAuthor 是否按「平台/作者」建子目录
     */
    fun plan(
        media: MediaInfo,
        contents: Contents,
        variantId: String? = null,
        useTitleAsFileName: Boolean = true,
        groupByPlatformAuthor: Boolean = false,
    ): List<MediaJob> {
        val base = if (useTitleAsFileName) {
            MediaNames.baseName(media.title)
        } else {
            MediaNames.baseName("${media.platform.key}_${media.workId}")
        }

        val dir = buildRelativeDir(media, groupByPlatformAuthor)
        val jobs = ArrayList<MediaJob>(16)

        // ---- 阶段 1：图片 ----
        if (contents.image && media.images.isNotEmpty()) {
            media.images.forEachIndexed { index, imageUrl ->
                if (imageUrl.isBlank()) return@forEachIndexed
                val isLiveSlot = media.liveVideoAt(index) != null
                // 实况作品的原图单独命名，避免与合成动图同名
                val role = if (isLiveSlot && contents.live) "原图" else null
                val ext = MediaNames.extensionFromUrl(imageUrl) ?: "jpg"
                jobs += buildJob(
                    media = media,
                    url = imageUrl,
                    fileName = MediaNames.fileName(
                        base = base,
                        extension = ext,
                        role = role,
                        index = if (media.images.size > 1 || role != null) index + 1 else null,
                    ),
                    relativeDir = dir,
                    mediaType = MediaType.IMAGE,
                    roleKey = "img$index",
                )
            }
        }

        // ---- 阶段 2：实况视频 ----
        if (contents.live && media.hasLive) {
            media.liveVideos.forEachIndexed { index, videoUrl ->
                if (videoUrl.isBlank()) return@forEachIndexed
                val ext = MediaNames.extensionFromUrl(videoUrl) ?: "mp4"
                jobs += buildJob(
                    media = media,
                    url = videoUrl,
                    fileName = MediaNames.fileName(
                        base = base,
                        extension = ext,
                        role = "视频",
                        index = index + 1,
                    ),
                    relativeDir = dir,
                    mediaType = MediaType.LIVE,
                    roleKey = "live$index",
                )
            }
        }

        // ---- 阶段 3：视频主链 ----
        if (contents.video) {
            val variant = pickVariant(media, variantId)
            if (variant != null) {
                val ext = MediaNames.extensionFromUrl(variant.url)
                    ?: MediaNames.extensionFor(variant.mimeType)
                jobs += buildJob(
                    media = media,
                    url = variant.url,
                    backups = variant.backups,
                    fileName = MediaNames.fileName(base = base, extension = ext),
                    relativeDir = dir,
                    mediaType = MediaType.VIDEO,
                    roleKey = "video",
                )
            }
        }

        // ---- 阶段 4：音频 ----
        if (contents.audio) {
            // 优先用 extras 里的独立音轨（B站 DASH / YouTube 分离轨）
            val extraAudio = media.extras.firstOrNull { it.first == AUDIO_TRACK_KEY }?.second
            val audioUrl = extraAudio?.takeIf { it.isNotBlank() } ?: media.musicUrl
            if (!audioUrl.isNullOrBlank()) {
                val ext = MediaNames.extensionFromUrl(audioUrl)
                    ?: if (extraAudio != null) "m4a" else "mp3"
                jobs += buildJob(
                    media = media,
                    url = audioUrl,
                    fileName = MediaNames.fileName(
                        base = base,
                        extension = ext,
                        role = "音频",
                    ),
                    relativeDir = dir,
                    mediaType = MediaType.AUDIO,
                    roleKey = "audio",
                )
            }
        }

        return jobs
    }

    /** 内容勾选（已合并默认值） */
    data class Contents(
        val video: Boolean,
        val image: Boolean,
        val live: Boolean,
        val audio: Boolean,
    )

    private fun pickVariant(media: MediaInfo, variantId: String?): TrackVariant? {
        if (media.variants.isEmpty()) {
            // 没有档位但有主链（直链模式）
            val url = media.url ?: return null
            return TrackVariant(
                id = "${media.workId}-default",
                label = media.quality.ifBlank { "默认画质" },
                detail = "",
                url = url,
            )
        }
        if (variantId != null) {
            media.variants.firstOrNull { it.id == variantId }?.let { return it }
        }
        return media.variants.first()
    }

    private fun buildJob(
        media: MediaInfo,
        url: String,
        fileName: String,
        relativeDir: String,
        mediaType: MediaType,
        roleKey: String,
        backups: List<String> = emptyList(),
    ): MediaJob = MediaJob(
        jobKey = "${media.platform.key}:${media.workId}:$roleKey",
        platform = media.platform,
        workId = media.workId,
        title = media.title,
        author = media.author,
        cover = media.cover,
        mediaType = mediaType,
        url = url,
        backups = backups,
        referer = media.referer,
        userAgent = media.userAgent,
        fileName = fileName,
        relativeDir = relativeDir,
        // MIME 由文件扩展名推导：直链常返回 application/octet-stream，
        // 直接用会让系统无法在「下载」列表里正确分类
        mimeType = MediaStoreWriter.resolveMime(null, fileName),
    )

    /**
     * 目标相对目录。
     *
     * 默认落 `Omni/Download`（相对 `/storage/emulated/0/`，
     * 即 `/storage/emulated/0/Omni/Download/`），
     * 开启分组时落 `Omni/Download/{平台}/{作者}`。
     *
     * 路径常量的语义论证见 [OmniPaths]。
     */
    private fun buildRelativeDir(media: MediaInfo, groupByPlatformAuthor: Boolean): String {
        val base = OmniPaths.DOWNLOAD_RELATIVE_DIR
        if (!groupByPlatformAuthor) return base
        val author = MediaNames.baseName(media.author.ifBlank { "未知作者" })
        return "$base/${media.platform.label}/$author"
    }

    /** 与 DownloadManager 约定的 extras key */
    const val AUDIO_TRACK_KEY = "音频轨"
}
