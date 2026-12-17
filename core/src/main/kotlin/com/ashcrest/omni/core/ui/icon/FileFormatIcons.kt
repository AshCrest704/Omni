package com.ashcrest.omni.core.ui.icon

import androidx.annotation.DrawableRes
import com.ashcrest.omni.core.R

/**
 * 文件格式图标表：扩展名 -> vector drawable。
 *
 * ## 来源
 *
 * 由 `tools/convert_axml.py` 从素材库（Omni）的 AXML 还原而来，
 * 共 119 个格式。资源名统一为 `ic_file_<ext>`。
 *
 * ## 图标选取顺序
 *
 * 1. [table]：扩展名的专属图标
 * 2. [aliases]：缩写或同格式多扩展名（`.md`、`.docx` 等）
 * 3. 大类兜底（picture / video / music）
 * 4. [unknown]
 *
 * 显示时**不要加 tint**：图标自带彩色方块底 + 格式字样，
 * 染色会丢掉全部标识。
 */
object FileFormatIcons {

    /** 扩展名 -> 图标资源。key 为小写、不含点的扩展名。 */
    private val table: Map<String, Int> = mapOf(
        "3dm" to R.drawable.ic_file_3dm,
        "3gpp" to R.drawable.ic_file_3gpp,
        "3mf" to R.drawable.ic_file_3mf,
        "7z" to R.drawable.ic_file_7z,
        "aac" to R.drawable.ic_file_aac,
        "ac3" to R.drawable.ic_file_ac3,
        "ai" to R.drawable.ic_file_ai,
        "aiff" to R.drawable.ic_file_aiff,
        "amf" to R.drawable.ic_file_amf,
        "amr" to R.drawable.ic_file_amr,
        "ape" to R.drawable.ic_file_ape,
        "arw" to R.drawable.ic_file_arw,
        "awb" to R.drawable.ic_file_awb,
        "azw3" to R.drawable.ic_file_azw3,
        "bat" to R.drawable.ic_file_bat,
        "bim" to R.drawable.ic_file_bim,
        "bin" to R.drawable.ic_file_bin,
        "bpmn" to R.drawable.ic_file_bpmn,
        "brep" to R.drawable.ic_file_brep,
        "caj" to R.drawable.ic_file_caj,
        "cfg" to R.drawable.ic_file_cfg,
        "contacts" to R.drawable.ic_file_contacts,
        "cr2" to R.drawable.ic_file_cr2,
        "csv" to R.drawable.ic_file_csv,
        "cy" to R.drawable.ic_file_cy,
        "dae" to R.drawable.ic_file_dae,
        "dat" to R.drawable.ic_file_dat,
        "db" to R.drawable.ic_file_db,
        "dcm" to R.drawable.ic_file_dcm,
        "dff" to R.drawable.ic_file_dff,
        "doc" to R.drawable.ic_file_doc,
        "docx" to R.drawable.ic_file_docx,
        "dps" to R.drawable.ic_file_dps,
        "dpt" to R.drawable.ic_file_dpt,
        "drawio" to R.drawable.ic_file_drawio,
        "dsf" to R.drawable.ic_file_dsf,
        "dwg" to R.drawable.ic_file_dwg,
        "dxf" to R.drawable.ic_file_dxf,
        "eps" to R.drawable.ic_file_eps,
        "epub" to R.drawable.ic_file_epub,
        "ett" to R.drawable.ic_file_ett,
        "exe" to R.drawable.ic_file_exe,
        "fbx" to R.drawable.ic_file_fbx,
        "fcstd" to R.drawable.ic_file_fcstd,
        "flac" to R.drawable.ic_file_flac,
        "fods" to R.drawable.ic_file_fods,
        "fodt" to R.drawable.ic_file_fodt,
        "glb" to R.drawable.ic_file_glb,
        "gltf" to R.drawable.ic_file_gltf,
        "gz" to R.drawable.ic_file_gz,
        "heif" to R.drawable.ic_file_heif,
        "html" to R.drawable.ic_file_html,
        "ifc" to R.drawable.ic_file_ifc,
        "iges" to R.drawable.ic_file_iges,
        "imy" to R.drawable.ic_file_imy,
        "jar" to R.drawable.ic_file_jar,
        "js" to R.drawable.ic_file_js,
        "key" to R.drawable.ic_file_key,
        "log" to R.drawable.ic_file_log,
        "m4a" to R.drawable.ic_file_m4a,
        "markdown" to R.drawable.ic_file_markdown,
        "mka" to R.drawable.ic_file_mka,
        "mobi" to R.drawable.ic_file_mobi,
        "mp2" to R.drawable.ic_file_mp2,
        "mp3" to R.drawable.ic_file_mp3,
        "mp4" to R.drawable.ic_file_mp4,
        "mpga" to R.drawable.ic_file_mpga,
        "music" to R.drawable.ic_file_music,
        "nef" to R.drawable.ic_file_nef,
        "numbers" to R.drawable.ic_file_numbers,
        "obj" to R.drawable.ic_file_obj,
        "odp" to R.drawable.ic_file_odp,
        "ods" to R.drawable.ic_file_ods,
        "odt" to R.drawable.ic_file_odt,
        "ofd" to R.drawable.ic_file_ofd,
        "off" to R.drawable.ic_file_off,
        "oga" to R.drawable.ic_file_oga,
        "ogg" to R.drawable.ic_file_ogg,
        "opus" to R.drawable.ic_file_opus,
        "otp" to R.drawable.ic_file_otp,
        "ots" to R.drawable.ic_file_ots,
        "ott" to R.drawable.ic_file_ott,
        "package" to R.drawable.ic_file_package,
        "tar.gz" to R.drawable.ic_file_tgz,
        "tgz" to R.drawable.ic_file_tgz,
        "tar" to R.drawable.ic_file_tar,
        "7z" to R.drawable.ic_file_7z,
        "rar" to R.drawable.ic_file_7z,
        "gz" to R.drawable.ic_file_gz,
        // 数据类：没有专属图标，借用结构化文件图标
        "json" to R.drawable.ic_file_unknown_data,
        "jsonl" to R.drawable.ic_file_unknown_data,
        "ndjson" to R.drawable.ic_file_unknown_data,
        "yaml" to R.drawable.ic_file_unknown_data,
        "yml" to R.drawable.ic_file_unknown_data,
        "toml" to R.drawable.ic_file_unknown_data,
        "tsv" to R.drawable.ic_file_csv,
        // 字幕类：文本图标
        "srt" to R.drawable.ic_file_txt,
        "vtt" to R.drawable.ic_file_txt,
        "webvtt" to R.drawable.ic_file_txt,
        "ass" to R.drawable.ic_file_txt,
        "ssa" to R.drawable.ic_file_txt,
        "lrc" to R.drawable.ic_file_txt,
        // 字体类
        "ttf" to R.drawable.ic_file_off,
        "otf" to R.drawable.ic_file_off,
        "woff" to R.drawable.ic_file_off,
        "woff2" to R.drawable.ic_file_off,
        "eot" to R.drawable.ic_file_off,
        "zip" to R.drawable.ic_file_package,
        "pages" to R.drawable.ic_file_pages,
        "pdf" to R.drawable.ic_file_pdf,
        "picture" to R.drawable.ic_file_picture,
        "pl" to R.drawable.ic_file_pl,
        "ply" to R.drawable.ic_file_ply,
        "pps" to R.drawable.ic_file_pps,
        "pptx" to R.drawable.ic_file_pptx,
        "psd" to R.drawable.ic_file_psd,
        "pw" to R.drawable.ic_file_pw,
        "py" to R.drawable.ic_file_py,
        "r1" to R.drawable.ic_file_r1,
        "sh" to R.drawable.ic_file_sh,
        "step" to R.drawable.ic_file_step,
        "stl" to R.drawable.ic_file_stl,
        "svg" to R.drawable.ic_file_svg,
        "sxi" to R.drawable.ic_file_sxi,
        "tar" to R.drawable.ic_file_tar,
        "tga" to R.drawable.ic_file_tga,
        "tgz" to R.drawable.ic_file_tgz,
        "theme" to R.drawable.ic_file_theme,
        "tif" to R.drawable.ic_file_tif,
        "tiff" to R.drawable.ic_file_tiff,
        "txt" to R.drawable.ic_file_txt,
        "unknown" to R.drawable.ic_file_unknown,
        "video" to R.drawable.ic_file_video,
        "vsd" to R.drawable.ic_file_vsd,
        "vsdx" to R.drawable.ic_file_vsdx,
        "wav" to R.drawable.ic_file_wav,
        "webp" to R.drawable.ic_file_webp,
        "wma" to R.drawable.ic_file_wma,
        "wps" to R.drawable.ic_file_wps,
        "wpt" to R.drawable.ic_file_wpt,
        "wrl" to R.drawable.ic_file_wrl,
        "xls" to R.drawable.ic_file_xls,
        "xmind" to R.drawable.ic_file_xmind,
        "xml" to R.drawable.ic_file_xml,
    )

    /** 扩展名别名：素材按格式名命名，扩展名常是缩写。 */
    private val aliases: Map<String, Int> = mapOf(
        "md" to R.drawable.ic_file_markdown,
        "markdown" to R.drawable.ic_file_markdown,
        "docx" to R.drawable.ic_file_docx,
        "xls" to R.drawable.ic_file_xls,
        "xlsx" to R.drawable.ic_file_xls,
        "ppt" to R.drawable.ic_file_pptx,
        "pptx" to R.drawable.ic_file_pptx,
        "azw3" to R.drawable.ic_file_azw3,
        "vcf" to R.drawable.ic_file_contacts,
        "contacts" to R.drawable.ic_file_contacts,
        "htm" to R.drawable.ic_file_html,
        "jpeg" to R.drawable.ic_file_picture,
        "jpg" to R.drawable.ic_file_picture,
        "png" to R.drawable.ic_file_picture,
        "bmp" to R.drawable.ic_file_picture,
        "3gp" to R.drawable.ic_file_3gpp,
        "heic" to R.drawable.ic_file_heif,
        "heifs" to R.drawable.ic_file_heif,
        "mpga" to R.drawable.ic_file_mp3,
        "mp2" to R.drawable.ic_file_mp2,
        "aiff" to R.drawable.ic_file_aiff,
        "tiff" to R.drawable.ic_file_tiff,
        "tif" to R.drawable.ic_file_tif,
        "log" to R.drawable.ic_file_log,
        "txt" to R.drawable.ic_file_txt,
        "bat" to R.drawable.ic_file_bat,
        "cfg" to R.drawable.ic_file_cfg,
        "dat" to R.drawable.ic_file_dat,
        "csv" to R.drawable.ic_file_csv,
        "numbers" to R.drawable.ic_file_numbers,
        "pages" to R.drawable.ic_file_pages,
        "package" to R.drawable.ic_file_package,
    )

    /** 按扩展名取图标；未知扩展名回落到 [unknown]。 */
    @DrawableRes
    fun forExtension(extension: String?): Int {
        val key = extension?.lowercase()?.removePrefix(".")
        return table[key] ?: aliases[key] ?: unknown
    }

    /** 扩展名是否有专属图标（区别于 [unknown] 兜底）。 */
    fun has(extension: String?): Boolean {
        val key = extension?.lowercase()?.removePrefix(".") ?: return false
        return table.containsKey(key) || aliases.containsKey(key)
    }

    /** 按 MIME 大类取兜底图标。 */
    @DrawableRes
    fun forKind(kind: String?): Int = when (kind?.lowercase()) {
        "video" -> video
        "audio" -> music
        "image" -> picture
        else -> unknown
    }

    /** 图片占位（缩略图加载失败 / 无专属图标）。 */
    @DrawableRes
    val picture: Int = R.drawable.ic_file_picture

    /** 视频占位（抽帧失败）。 */
    @DrawableRes
    val video: Int = R.drawable.ic_file_video

    /** 音频占位。 */
    @DrawableRes
    val music: Int = R.drawable.ic_file_music

    /** 未知格式占位。 */
    @DrawableRes
    val unknown: Int = R.drawable.ic_file_unknown
}
