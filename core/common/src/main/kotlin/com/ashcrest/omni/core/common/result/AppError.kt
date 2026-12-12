package com.ashcrest.omni.core.common.result

/**
 * 全项目统一错误模型。
 *
 * ## 设计约束
 *
 * 1. [code] 是稳定契约，UI/日志/测试都按它分支；新增错误码只能追加，不能改语义。
 * 2. [message] 必须是**可直接呈现给用户的中文**，不含堆栈、不含英文技术名词。
 * 3. [cause] 只用于日志，不参与任何逻辑判断。
 *
 * 错误码分区：
 * - `1xx` 输入与链接
 * - `2xx` 网络
 * - `3xx` 解析
 * - `4xx` 下载
 * - `5xx` 转换
 * - `9xx` 系统与权限
 */
data class AppError(
    val code: Int,
    val message: String,
    val cause: Throwable? = null,
) {
    companion object {
        // ---- 1xx 输入与链接 ----
        const val INVALID_INPUT = 100
        const val UNSUPPORTED_LINK = 101
        const val EMPTY_LINK = 102

        // ---- 2xx 网络 ----
        const val NETWORK_UNAVAILABLE = 200
        const val TIMEOUT = 201
        const val HTTP_ERROR = 202
        const val EMPTY_RESPONSE = 203

        // ---- 3xx 解析 ----
        const val PARSE_NOT_FOUND = 300
        const val PARSE_STRUCTURE_CHANGED = 301
        const val PARSE_NEED_LOGIN = 302
        const val PARSE_NO_MEDIA = 303

        // ---- 4xx 下载 ----
        const val DOWNLOAD_FAILED = 400
        const val DOWNLOAD_DISK_FULL = 401
        const val DOWNLOAD_SOURCE_GONE = 402
        const val DOWNLOAD_CANCELLED = 403

        // ---- 5xx 转换 ----
        const val CONVERT_UNSUPPORTED = 500
        const val CONVERT_FAILED = 501
        const val CONVERT_SOURCE_MISSING = 502
        const val CONVERT_CODEC_UNAVAILABLE = 503

        // ---- 9xx 系统与权限 ----
        const val PERMISSION_DENIED = 900
        const val STORAGE_UNAVAILABLE = 901
        const val UNKNOWN = 999

        fun invalidInput(detail: String = "链接或参数不合法"): AppError =
            AppError(INVALID_INPUT, detail)

        fun unsupportedLink(detail: String = "暂不支持该链接"): AppError =
            AppError(UNSUPPORTED_LINK, detail)

        fun network(detail: String = "网络连接不可用，请检查网络后重试", cause: Throwable? = null): AppError =
            AppError(NETWORK_UNAVAILABLE, detail, cause)

        fun timeout(detail: String = "请求超时，请稍后重试", cause: Throwable? = null): AppError =
            AppError(TIMEOUT, detail, cause)

        fun http(code: Int, cause: Throwable? = null): AppError =
            AppError(HTTP_ERROR, "服务器返回异常（HTTP $code），请稍后重试", cause)

        fun parseStructure(cause: Throwable? = null): AppError =
            AppError(PARSE_STRUCTURE_CHANGED, "平台接口已变更，暂时无法解析，请等待应用更新", cause)

        fun noMedia(detail: String = "该链接下没有可下载的内容"): AppError =
            AppError(PARSE_NO_MEDIA, detail)

        fun needLogin(detail: String = "该内容需要登录后才能访问"): AppError =
            AppError(PARSE_NEED_LOGIN, detail)

        fun download(detail: String, cause: Throwable? = null): AppError =
            AppError(DOWNLOAD_FAILED, detail, cause)

        fun diskFull(): AppError =
            AppError(DOWNLOAD_DISK_FULL, "存储空间不足，请清理后重试")

        fun convert(detail: String, cause: Throwable? = null): AppError =
            AppError(CONVERT_FAILED, detail, cause)

        fun unsupportedConvert(detail: String): AppError =
            AppError(CONVERT_UNSUPPORTED, detail)

        fun permission(detail: String = "缺少必要权限，请在系统设置中授予"): AppError =
            AppError(PERMISSION_DENIED, detail)

        fun unknown(cause: Throwable? = null): AppError =
            AppError(UNKNOWN, "出现未知问题，请重试", cause)
    }
}
