package com.ashcrest.omni.core.converter

import com.ashcrest.omni.core.database.ConvertTaskEntity

/**
 * 支持的转换目标格式。
 *
 * ## 引擎分层
 *
 * 打包 FFmpeg（`dev.ffmpegkit-maintained:ffmpeg-kit-full`，LGPL-3.0）后，
 * 转换分四条路径，按**代价从低到高**优先选择：
 *
 * | 路径 | 能力 | 耗时 |
 * |---|---|---|
 * | [Engine.MUXER] | 容器重封装（不重编码） | 秒级，无损 |
 * | [Engine.IMAGE] | 图片格式转换（Android Bitmap） | 毫秒级 |
 * | [Engine.FFMPEG] | 真正的全格式转码 | 与文件大小成正比 |
 * | [Engine.MEDIACODEC] | 平台硬件编解码（FFmpeg 不可用时的兜底） | 较快 |
 *
 * 选 MUXER 优先是因为**同格式族内的容器转换不需要重编码**：
 * mp4 → mkv 直接搬流，1 GB 视频 5 秒完成且画质零损失。
 * 只有当目标容器装不下源编码时才降级到 FFMPEG 重编码。
 *
 * ## FFmpeg 档位说明
 *
 * 用的是 `ffmpeg-kit-full`（LGPL-3.0），含：
 * `libmp3lame` `libvpx` `libopus` `libaom` `libvorbis` `speex`
 * + `h264_mediacodec` `hevc_mediacodec` `aac_mediacodec` `mp3_mediacodec`
 *
 * **不含** `libx264` / `libx265`（软件 H.264/H.265 编码器）——
 * 那两个只在 `ffmpeg-kit-full-gpl` 里，会传染 GPL-3.0 到整个应用。
 * 因此 H.264/H.265 编码走 MediaCodec 硬件路径，兼容性由设备决定。
 *
 * ## 输出格式能力矩阵（**按 ffmpeg-kit-full 8.1.9 逐项核对 arm64 `.so` 字符串表**）
 *
 * | 类别 | 实际可用 |
 * |---|---|
 * | 图像编码器 | `mjpeg` `png` `bmp` `tiff` `targa` `ppm` `dds` `gif` `apng` |
 * | 视频编码器 | `h264_mediacodec` `hevc_mediacodec` `libaom-av1` `libvpx-vp9` `mpeg4` `mpeg2video` `wmv2` `flv` `h263` |
 * | 音频编码器 | `libmp3lame` `aac` `flac` `libvorbis` `libopus` `wmav2` `ac3` `wavpack` `libopencore_amrnb` |
 *
 * ### 这些格式**不能**作为输出（已从枚举移除，勿在未验证时加回）
 *
 * - **JPEG XL**：该发行版不含 `libjxl`，转换必然报 `Unknown encoder 'libjxl'`。
 * - **HEIF / HEIC / AVIF**：需要 HEVC/AV1 的**图像**编码路径。
 *   `hevc_mediacodec` 面向视频帧、不接受静态图约束；Android framework 也
 *   没有图像 HEIF 编码 API（`Bitmap.CompressFormat` 只有
 *   JPEG / PNG / WEBP_LOSSY / WEBP_LOSSLESS）。
 *   三种格式**仅作为输入**支持（见 [FormatKind.fromExtension]）。
 *
 * ### 特殊约束
 *
 * - **ICO 上限 256×256**：FFmpeg 的 `ico` muxer 会明确拒绝更大尺寸
 *   （实测 `Unsupported dimensions 512x512 (dimensions cannot exceed 256x256)`），
 *   所以转 ICO 前必须自动缩小。
 * - **DDS**：需显式 `-f dds`，否则 FFmpeg 选不出输出格式。
 */
enum class TargetFormat(
    val key: String,
    val label: String,
    val extension: String,
    val mimeType: String,
    val kind: FormatKind,
    val engine: Engine,
) {
    // ---- 视频容器 ----
    MP4("mp4", "MP4 视频", "mp4", "video/mp4", FormatKind.VIDEO, Engine.FFMPEG),
    MKV("mkv", "MKV 视频", "mkv", "video/x-matroska", FormatKind.VIDEO, Engine.FFMPEG),
    AVI("avi", "AVI 视频", "avi", "video/x-msvideo", FormatKind.VIDEO, Engine.FFMPEG),
    FLV("flv", "FLV 视频", "flv", "video/x-flv", FormatKind.VIDEO, Engine.FFMPEG),
    WMV("wmv", "WMV 视频", "wmv", "video/x-ms-wmv", FormatKind.VIDEO, Engine.FFMPEG),
    M4V("m4v", "M4V 视频", "m4v", "video/x-m4v", FormatKind.VIDEO, Engine.FFMPEG),
    THREE_GP("3gp", "3GP 视频", "3gp", "video/3gpp", FormatKind.VIDEO, Engine.FFMPEG),
    MOV("mov", "MOV 视频", "mov", "video/quicktime", FormatKind.VIDEO, Engine.FFMPEG),
    WEBM("webm", "WebM 视频", "webm", "video/webm", FormatKind.VIDEO, Engine.FFMPEG),
    TS("ts", "TS 视频", "ts", "video/mp2t", FormatKind.VIDEO, Engine.FFMPEG),
    MPG("mpg", "MPEG 视频", "mpg", "video/mpeg", FormatKind.VIDEO, Engine.FFMPEG),
    VOB("vob", "VOB 视频", "vob", "video/dvd", FormatKind.VIDEO, Engine.FFMPEG),
    OGV("ogv", "OGV 视频", "ogv", "video/ogg", FormatKind.VIDEO, Engine.FFMPEG),
    MTS("mts", "MTS 视频", "mts", "video/mp2t", FormatKind.VIDEO, Engine.FFMPEG),
    F4V("f4v", "F4V 视频", "f4v", "video/x-f4v", FormatKind.VIDEO, Engine.FFMPEG),
    ASF("asf", "ASF 视频", "asf", "video/x-ms-asf", FormatKind.VIDEO, Engine.FFMPEG),

    /** 动态 GIF：调色板量化，无 FFmpeg 做不好 */
    GIF("gif", "GIF 动图", "gif", "image/gif", FormatKind.VIDEO, Engine.FFMPEG),

    /** 动态 WebP */
    ANIMATED_WEBP(
        "anim_webp", "WebP 动图", "webp", "image/webp",
        FormatKind.VIDEO, Engine.FFMPEG,
    ),

    // ---- 音频 ----
    MP3("mp3", "MP3 音频", "mp3", "audio/mpeg", FormatKind.AUDIO, Engine.FFMPEG),
    M4A("m4a", "M4A 音频", "m4a", "audio/mp4", FormatKind.AUDIO, Engine.FFMPEG),
    AAC("aac", "AAC 音频", "aac", "audio/aac", FormatKind.AUDIO, Engine.FFMPEG),
    FLAC("flac", "FLAC 无损", "flac", "audio/flac", FormatKind.AUDIO, Engine.FFMPEG),
    WAV("wav", "WAV 音频", "wav", "audio/wav", FormatKind.AUDIO, Engine.FFMPEG),
    OGG("ogg", "OGG 音频", "ogg", "audio/ogg", FormatKind.AUDIO, Engine.FFMPEG),
    OPUS("opus", "OPUS 音频", "opus", "audio/opus", FormatKind.AUDIO, Engine.FFMPEG),
    AIFF("aiff", "AIFF 无损", "aiff", "audio/aiff", FormatKind.AUDIO, Engine.FFMPEG),
    WMA("wma", "WMA 音频", "wma", "audio/x-ms-wma", FormatKind.AUDIO, Engine.FFMPEG),
    AMR("amr", "AMR 音频", "amr", "audio/amr", FormatKind.AUDIO, Engine.FFMPEG),
    AC3("ac3", "AC3 音频", "ac3", "audio/ac3", FormatKind.AUDIO, Engine.FFMPEG),
    MKA("mka", "MKA 音频", "mka", "audio/x-matroska", FormatKind.AUDIO, Engine.FFMPEG),
    AU("au", "AU 音频", "au", "audio/basic", FormatKind.AUDIO, Engine.FFMPEG),
    CAF("caf", "CAF 音频", "caf", "audio/x-caf", FormatKind.AUDIO, Engine.FFMPEG),
    M4B("m4b", "M4B 有声书", "m4b", "audio/mp4", FormatKind.AUDIO, Engine.FFMPEG),
    WAVPACK("wv", "WavPack 无损", "wv", "audio/x-wavpack", FormatKind.AUDIO, Engine.FFMPEG),

    // ---- 图片（仅列 FFmpeg 实际可编码的格式）----
    //
    // JPG / PNG / WebP 走 Android Bitmap（更快）；其余走 FFmpeg 编码器。
    // HEIF / HEIC / AVIF 走 HEVC / AV1 的**图像**封装（见 FfmpegConverter）。
    JPG("jpg", "JPG 图片", "jpg", "image/jpeg", FormatKind.IMAGE, Engine.IMAGE),
    PNG("png", "PNG 图片", "png", "image/png", FormatKind.IMAGE, Engine.IMAGE),
    WEBP("webp", "WebP 图片", "webp", "image/webp", FormatKind.IMAGE, Engine.IMAGE),
    BMP("bmp", "BMP 图片", "bmp", "image/bmp", FormatKind.IMAGE, Engine.FFMPEG),
    TIFF("tiff", "TIFF 图片", "tiff", "image/tiff", FormatKind.IMAGE, Engine.FFMPEG),
    HEIF("heif", "HEIF 图片", "heif", "image/heif", FormatKind.IMAGE, Engine.HEIF),
    HEIC("heic", "HEIC 图片", "heic", "image/heic", FormatKind.IMAGE, Engine.HEIF),
    AVIF("avif", "AVIF 图片", "avif", "image/avif", FormatKind.IMAGE, Engine.FFMPEG),
    ICO("ico", "ICO 图标", "ico", "image/x-icon", FormatKind.IMAGE, Engine.FFMPEG),
    TGA("tga", "TGA 图片", "tga", "image/x-tga", FormatKind.IMAGE, Engine.FFMPEG),
    PPM("ppm", "PPM 图片", "ppm", "image/x-portable-pixmap", FormatKind.IMAGE, Engine.FFMPEG),
    DDS("dds", "DDS 贴图", "dds", "image/vnd-ms.dds", FormatKind.IMAGE, Engine.FFMPEG),

    /** 图片转 PDF：用 `PdfDocument` 把位图画进 A4/原比例页面 */
    IMAGE_TO_PDF("pdf", "PDF 文档", "pdf", "application/pdf", FormatKind.IMAGE, Engine.DOC),

    // ---- 文档 ----
    //
    // 文档转换走 `Engine.DOC`（Android 自带 `PdfDocument` / `PdfRenderer`），
    // 不依赖 FFmpeg：那套只懂媒体，排版需要专门的 PDF API。

    /** 纯文本 / Markdown / HTML → PDF：`StaticLayout` 排版后逐页写入 */
    DOC_TO_PDF("doc_pdf", "PDF 文档", "pdf", "application/pdf", FormatKind.DOCUMENT, Engine.DOC),

    /** PDF → TXT：`PdfRenderer` 渲染每页后用文字层提取 */
    DOC_TO_TXT("doc_txt", "TXT 文件", "txt", "text/plain", FormatKind.DOCUMENT, Engine.DOC),

    /** PDF → PNG 图片：`PdfRenderer` 逐页渲染 */
    DOC_TO_PNG("doc_png", "PNG 图片", "png", "image/png", FormatKind.DOCUMENT, Engine.DOC),

    /** PDF → JPG 图片：同上，JPEG 编码 */
    DOC_TO_JPG("doc_jpg", "JPG 图片", "jpg", "image/jpeg", FormatKind.DOCUMENT, Engine.DOC),

    /** Markdown ↔ HTML ↔ 纯文本互转：纯文本层面，无需 PDF */
    DOC_TO_MD("doc_md", "Markdown", "md", "text/markdown", FormatKind.DOCUMENT, Engine.DOC),
    DOC_TO_HTML("doc_html", "HTML", "html", "text/html", FormatKind.DOCUMENT, Engine.DOC),

    /** PDF → WebP 图片：`PdfRenderer` 渲染后 WebP 编码（体积更小） */
    DOC_TO_WEBP("doc_webp", "WebP 图片", "webp", "image/webp", FormatKind.DOCUMENT, Engine.DOC),

    /** PDF → BMP：无损位图，适合再加工 */
    DOC_TO_BMP("doc_bmp", "BMP 图片", "bmp", "image/bmp", FormatKind.DOCUMENT, Engine.DOC),

    // ---- 数据（JSON / YAML / TOML / XML / CSV / TSV 互转）----
    DATA_JSON("data_json", "JSON", "json", "application/json", FormatKind.DATA, Engine.DATA),
    DATA_JSONL("data_jsonl", "JSON Lines", "jsonl", "application/x-ndjson", FormatKind.DATA, Engine.DATA),
    DATA_YAML("data_yaml", "YAML", "yaml", "application/yaml", FormatKind.DATA, Engine.DATA),
    DATA_TOML("data_toml", "TOML", "toml", "application/toml", FormatKind.DATA, Engine.DATA),
    DATA_XML("data_xml", "XML", "xml", "application/xml", FormatKind.DATA, Engine.DATA),
    DATA_CSV("data_csv", "CSV", "csv", "text/csv", FormatKind.DATA, Engine.DATA),
    DATA_TSV("data_tsv", "TSV", "tsv", "text/tab-separated-values", FormatKind.DATA, Engine.DATA),

    // ---- 字幕（SRT / VTT / ASS / LRC 互转，也可只取文字）----
    SUB_SRT("sub_srt", "SRT 字幕", "srt", "application/x-subrip", FormatKind.SUBTITLE, Engine.SUBTITLE),
    SUB_VTT("sub_vtt", "WebVTT 字幕", "vtt", "text/vtt", FormatKind.SUBTITLE, Engine.SUBTITLE),
    SUB_ASS("sub_ass", "ASS 字幕", "ass", "text/x-ass", FormatKind.SUBTITLE, Engine.SUBTITLE),
    SUB_LRC("sub_lrc", "LRC 歌词", "lrc", "text/x-lrc", FormatKind.SUBTITLE, Engine.SUBTITLE),
    SUB_TXT("sub_txt", "纯文字稿", "txt", "text/plain", FormatKind.SUBTITLE, Engine.SUBTITLE),

    // ---- 压缩包 ----
    ARCHIVE_ZIP("arc_zip", "ZIP 压缩包", "zip", "application/zip", FormatKind.ARCHIVE, Engine.ARCHIVE),
    ARCHIVE_TAR("arc_tar", "TAR 归档", "tar", "application/x-tar", FormatKind.ARCHIVE, Engine.ARCHIVE),
    ARCHIVE_TGZ("arc_tgz", "TAR.GZ 压缩包", "tgz", "application/gzip", FormatKind.ARCHIVE, Engine.ARCHIVE),

    // ---- 字体 ----
    FONT_TTF("font_ttf", "TTF 字体", "ttf", "font/ttf", FormatKind.FONT, Engine.FONT),
    FONT_OTF("font_otf", "OTF 字体", "otf", "font/otf", FormatKind.FONT, Engine.FONT),
    FONT_WOFF("font_woff", "WOFF 网页字体", "woff", "font/woff", FormatKind.FONT, Engine.FONT),
    ;

    companion object {
        fun fromKey(key: String?): TargetFormat? =
            entries.firstOrNull { it.key == key }
    }

    /**
     * 产物的媒体展示类型（供缩略图判断是否尝试加载画面）。
     *
     * 必须以**产物 MIME** 为准，而不是 [kind]：
     * - `DOC_TO_PNG` 的 `kind` 是 DOCUMENT，但产物是图片；
     * - `IMAGE_TO_PDF` 的 `kind` 是 IMAGE，但产物是 PDF。
     */
    val mediaOutputKind: FormatKind?
        get() = when {
            mimeType.startsWith("video/") -> FormatKind.VIDEO
            // GIF / 动态 WebP：以 image/* 输出，但按视频处理（播放角标）
            kind == FormatKind.VIDEO -> FormatKind.VIDEO
            mimeType.startsWith("image/") -> FormatKind.IMAGE
            else -> null
        }
}

/** 内容大类 */
enum class FormatKind(val label: String) {
    VIDEO("视频"),
    AUDIO("音频"),
    IMAGE("图片"),
    /** 文档（PDF / Office / 纯文本等）—— 只可能转 PDF 或反向提取 */
    DOCUMENT("文档"),
    /** 结构化数据：JSON / YAML / TOML / XML / CSV 等 */
    DATA("数据"),
    /** 字幕与歌词：SRT / VTT / ASS / LRC */
    SUBTITLE("字幕"),
    /** 压缩包：ZIP / TAR / GZ */
    ARCHIVE("压缩包"),
    /** 字体：TTF / OTF / WOFF */
    FONT("字体"),
    UNKNOWN("未知"),
    ;

    companion object {
        /** 从 MIME 推断大类 */
        fun fromMime(mime: String?): FormatKind {
            val m = mime?.lowercase().orEmpty()
            return when {
                m.startsWith("video/") -> VIDEO
                m.startsWith("audio/") -> AUDIO
                m.startsWith("image/") -> IMAGE
                // 字体必须先于 application/* 判断
                m.startsWith("font/") -> FONT
                m.contains("font-woff") || m.contains("font-sfnt") ||
                    m.contains("font-ttf") || m.contains("font-otf") -> FONT
                // 压缩包
                m.contains("zip") || m.contains("x-tar") || m.contains("gzip") ||
                    m.contains("x-7z") || m.contains("x-rar") -> ARCHIVE
                // 字幕（text/* 之前判断）
                m.contains("subrip") || m.contains("x-subrip") ||
                    m.contains("vtt") || m.contains("x-ass") ||
                    m.contains("x-ssa") || m.contains("lrc") -> SUBTITLE
                // 结构化数据（也要在 text/* 之前）
                m.contains("json") || m.contains("yaml") || m.contains("toml") ||
                    m.contains("xml") || m.contains("csv") ||
                    m.contains("tab-separated") -> DATA
                // 文档族：PDF、Word、Excel、PPT、纯文本、RTF
                m.startsWith("application/pdf") -> DOCUMENT
                m.startsWith("application/msword") -> DOCUMENT
                m.startsWith("application/vnd.openxmlformats") -> DOCUMENT
                m.startsWith("application/vnd.ms-") -> DOCUMENT
                m.startsWith("application/rtf") -> DOCUMENT
                m.startsWith("text/") -> DOCUMENT
                else -> UNKNOWN
            }
        }

        /** 从扩展名推断大类 */
        fun fromExtension(ext: String?): FormatKind {
            val e = ext?.lowercase().orEmpty()
            return when (e) {
                "mp4", "mkv", "ts", "mts", "m2ts", "webm", "mov", "avi", "flv", "m4v",
                "3gp", "wmv", "mpg", "mpeg", "vob", "ogv", "f4v", "asf", "rmvb", "divx",
                -> VIDEO
                "mp3", "m4a", "m4b", "aac", "wav", "ogg", "oga", "flac", "opus", "amr",
                "wma", "aiff", "aif", "ac3", "mka", "au", "caf", "wv", "ape", "dsf", "dff",
                -> AUDIO
                "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "tiff", "tif",
                "avif", "jxl", "ico", "tga", "ppm", "dds", "psd", "svg", "raw", "cr2", "nef", "arw",
                -> IMAGE
                // 字幕与歌词
                "srt", "vtt", "webvtt", "ass", "ssa", "lrc" -> SUBTITLE
                // 结构化数据
                "json", "jsonl", "ndjson", "yaml", "yml", "toml", "xml",
                "csv", "tsv" -> DATA
                // 压缩包（tar.gz 这类双扩展名由调用方归一化后传入）
                "zip", "tar", "tgz", "gz", "tar.gz", "7z", "rar", "tbz", "tbz2", "txz" ->
                    ARCHIVE
                // 字体
                "ttf", "otf", "woff", "woff2", "eot" -> FONT
                "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
                "txt", "md", "markdown", "rtf", "epub", "html", "htm",
                "odt", "ods", "odp", "xmind", "pages", "numbers", "key",
                -> DOCUMENT
                else -> UNKNOWN
            }
        }
    }
}

/** 执行引擎 */
enum class Engine(val label: String) {
    /** MediaExtractor + MediaMuxer：只换容器，不重编码，秒级完成 */
    MUXER("容器重封装"),

    /** MediaCodec 编解码：平台硬件路径，FFmpeg 不可用时兜底 */
    MEDIACODEC("硬件转码"),

    /** Android Bitmap / ImageDecoder：图片格式转换 */
    IMAGE("图片处理"),

    /** FFmpeg：全格式转码，能力最全 */
    FFMPEG("FFmpeg 转码"),

    /**
     * 文档转换：Android 自带 `PdfDocument` / `PdfRenderer`。
     *
     * 与 `FFMPEG` 分开是因为它**完全不碰媒体**：
     * 文本排版走 `StaticLayout`，PDF 渲染走 `PdfRenderer`，
     * 两者都是 framework API，不需要 ffmpeg-kit。
     */
    DOC("文档处理"),

    /**
     * 结构化数据转换：纯 Kotlin，零依赖。
     *
     * JSON/YAML/TOML/XML/CSV 的解析与写出都是手写的（见 `DataConverter`），
     * 不引第三方库 —— 手机端为几种配置格式多背 1 MB 依赖不值得。
     */
    DATA("数据转换"),

    /** 字幕转换：纯 Kotlin，解析成 cue 再按目标格式写出 */
    SUBTITLE("字幕转换"),

    /** 压缩包：`java.util.zip` + 手写 TAR */
    ARCHIVE("压缩包"),

    /** 字体：sfnt 与 WOFF 的包装/拆包（zlib 由 JDK 提供） */
    FONT("字体转换"),

    /**
     * HEIF / HEIC 输出：全 framework 管线（见 `HeifConverter`）。
     *
     * FFmpeg 没有 `heif` muxer，这是唯一可行路径：
     * `ImageDecoder` 解码 → `MediaCodec` HEVC 编码 →
     * `MediaMuxer(MUXER_OUTPUT_HEIF)` 封装。
     */
    HEIF("HEIF 输出"),
}

/**
 * 一次转换请求。
 */
data class ConvertRequest(
    val taskKey: String,
    val sourceUri: String,
    val sourceName: String,
    val sourceMime: String,
    val sourceSize: Long,
    val target: TargetFormat,
    /**
     * 需要合并的其余源文件 URI（按顺序排在 [sourceUri] 之后）。
     * 仅支持合并的目标格式（目前：图片 → PDF）读取：多张图片写进同一个多页 PDF。
     */
    val extraSourceUris: List<String> = emptyList(),
    /** 目标目录 URI（SAF tree）；空串 = 用系统下载目录 */
    val outputTreeUri: String = "",
    /** 视频/音频转码时的目标码率（bps）；0 = 沿用源 */
    val targetBitrate: Long = 0,
    /** 音频重采样目标采样率；0 = 沿用源 */
    val targetSampleRate: Int = 0,
    /** 图片/视频缩放的最大边长；0 = 不缩放 */
    val maxDimension: Int = 0,
    /** 视频转 GIF/动图时的帧率；0 = 用默认 12 */
    val targetFrameRate: Int = 0,
    /** 质量档位 1..100，影响 CRF/质量参数 */
    val quality: Int = 80,
    /**
     * 固定无损优先：图片 WebP 使用无损编码；视频/音频在容器与编码允许时
     * 保持原始码流（remux / copy），不做有损重编码。
     */
    val lossless: Boolean = true,
) {
    val sourceKind: FormatKind
        get() = FormatKind.fromMime(sourceMime).takeIf { it != FormatKind.UNKNOWN }
            ?: FormatKind.fromExtension(sourceName.substringAfterLast('.', ""))
}

/**
 * 默认输出文件名：源文件名去掉扩展名，拼上目标扩展名。
 *
 * 默认命名规则各引擎一致，统一在此实现，避免每个引擎各写一份。
 */
fun defaultOutputName(sourceName: String, targetExtension: String): String {
    val base = sourceName.substringBeforeLast('.', sourceName).ifBlank { sourceName }
    return "$base.$targetExtension"
}

fun ConvertRequest.defaultOutputName(): String =
    defaultOutputName(sourceName, target.extension)

/** 一条转换记录对应产物的展示文件名（老记录没有 outputName 时按默认命名推导）。 */
fun ConvertTaskEntity.resolvedOutputName(): String {
    if (outputName.isNotBlank()) return outputName
    val ext = TargetFormat.fromKey(targetFormat)?.extension
        ?: sourceName.substringAfterLast('.', "")
    return defaultOutputName(sourceName, ext)
}

/**
 * 转换进度回调。
 */
sealed interface ConvertProgress {
    /** 0f..1f；不确定进度时为 null */
    data class Running(val fraction: Float?, val stage: String) : ConvertProgress
    data class Done(val outputUri: String, val outputName: String) : ConvertProgress
    data class Failed(val message: String, val cause: Throwable? = null) : ConvertProgress
}

/**
 * 转换引擎契约。
 */
interface IConverter {
    /** 该引擎能否处理这对格式 */
    fun supports(source: FormatKind, target: TargetFormat): Boolean

    /**
     * 执行转换。实现必须：
     * 1. 通过 [onProgress] 持续汇报进度
     * 2. 失败时抛出带**中文消息**的异常，由上层包装
     * 3. 成功后返回产物的 URI 与文件名
     */
    suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done
}
