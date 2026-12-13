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
                // 图片的语义兜底是 jpg：抖音图集常无扩展名，真实格式由下载器的
                // 响应 Content-Type 兜底校正（见 MediaNames.correctedFileName）
                val ext = resolveExtension(url = imageUrl, mime = null, fallback = "jpg")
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
                // 实况视频一律是 mp4（平台不提供其它容器）
                val ext = resolveExtension(url = videoUrl, mime = null, fallback = "mp4")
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
                // 视频主链兜底 mp4：H.264/H.265 的 MP4 是各平台的默认容器。
                // variant.mimeType 只在平台明确给出时才有值，且要防住
                // `application/octet-stream`（见 MediaNames.extensionFor）
                val ext = resolveExtension(
                    url = variant.url,
                    mime = variant.mimeType,
                    fallback = "mp4",
                )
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
                // 独立音轨（DASH / m4s）是 m4a 容器；平台配乐多是 mp3。
                // 注意不能简单用 extensionFromUrl：B站的 m4s 路径虽带后缀，
                // 但那只是分片容器名，真实音频仍是 m4a
                val fallback = if (extraAudio != null) "m4a" else "mp3"
                val ext = resolveExtension(url = audioUrl, mime = null, fallback = fallback)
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

    /**
     * 扩展名推导的唯一入口。
     *
     * 顺序：URL 后缀（最可靠，平台自己给的）→ MIME（需要过滤通用二进制）
     * → 媒体类型兜底（调用方必填）。**任何分支都不会返回 `bin`。**
     *
     * 抖音/快手 CDN 的 path 最后一段是无扩展名哈希，前两步都可能拿不到
     * 有效信息，此时改用媒体类型兜底；下载器之后还会用响应 Content-Type
     * 校正（依据 [MediaNames.hasConcreteExtension] 判断扩展名是否为推断值）。
     */
    private fun resolveExtension(url: String, mime: String?, fallback: String): String {
        if (MediaNames.hasConcreteExtension(url)) {
            return MediaNames.extensionFromUrl(url)!!
        }
        val fromMime = MediaNames.extensionFor(mime, fallback = "")
        return fromMime.ifEmpty { fallback }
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
     * 默认落 `Omni/OmniDownload`（相对 `/storage/emulated/0/`，
     * 即 `/storage/emulated/0/Omni/OmniDownload/`），
     * 开启分组时落 `Omni/OmniDownload/{平台}/{作者}`。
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
