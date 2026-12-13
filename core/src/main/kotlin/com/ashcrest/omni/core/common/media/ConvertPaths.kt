package com.ashcrest.omni.core.common.media

/**
 * 转换产物路径约定。
 *
 * ## 保留这个对象的原因
 *
 * 路径常量与展示逻辑已统一收敛到 [OmniPaths]（下载与转换共用一套），
 * 但转换侧有多处调用点，且语义上「转换产物目录」是独立概念。
 * 所以这里保留为**薄别名**，只做转发，不重复实现 ——
 * 避免出现两份 `percentDecode` / `treeUriToDisplayPath` 各自演化。
 *
 * 新增代码请直接用 [OmniPaths]。
 */
object ConvertPaths {

    /** 转换产物的相对路径（相对 `/storage/emulated/0/`） */
    const val RELATIVE_DIR: String = OmniPaths.CONVERT_RELATIVE_DIR

    /** 回退相对路径：仅当主路径 insert 被 MediaProvider 拒绝时使用 */
    const val FALLBACK_RELATIVE_DIR: String = OmniPaths.CONVERT_FALLBACK_RELATIVE_DIR

    /** 外部主存储根 */
    const val EXTERNAL_STORAGE_ROOT: String = OmniPaths.EXTERNAL_STORAGE_ROOT

    /** 默认输出目录的展示路径（已省略存储根前缀） */
    const val DEFAULT_DISPLAY_PATH: String = OmniPaths.CONVERT_DISPLAY_PATH

    /**
     * 输出目录的展示文案。
     *
     * @param treeUri 用户选择的 SAF 目录 uri；空串表示用默认目录
     * @param maxLength 最大展示长度，超出时中间省略；<= 0 表示不截断
     */
    fun displayPath(treeUri: String, maxLength: Int = 0): String =
        OmniPaths.displayPath(
            treeUri = treeUri,
            defaultDisplay = DEFAULT_DISPLAY_PATH,
            maxLength = maxLength,
        )

    /** SAF tree uri → 可读路径 */
    fun treeUriToDisplayPath(treeUri: String): String =
        OmniPaths.treeUriToDisplayPath(treeUri)

    /** 去掉 `/storage/emulated/0` 前缀 */
    fun stripStorageRoot(path: String): String = OmniPaths.stripStorageRoot(path)

    /** 中间省略 */
    fun ellipsizeMiddle(text: String, maxLength: Int): String =
        OmniPaths.ellipsizeMiddle(text, maxLength)

    /** 百分号解码（测试用） */
    internal fun percentDecode(input: String): String = OmniPaths.percentDecode(input)
}
