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
 * ## 为什么只有常量、没有工厂函数
 *
 * 调用点一律用 `AppError(CODE, "面向用户的文案", cause)` 直接构造 —— 文案就在
 * 出错的地方，读者不用跳转两次才能知道用户会看到什么。工厂函数（`AppError.timeout()`
 * 之类）曾存在但生产代码零调用，属于冗余抽象，已移除。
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

        // ---- 5xx 转换 ----
        const val CONVERT_UNSUPPORTED = 500
        const val CONVERT_FAILED = 501

        // ---- 9xx 系统与权限 ----
        const val PERMISSION_DENIED = 900
        const val UNKNOWN = 999
    }
}
