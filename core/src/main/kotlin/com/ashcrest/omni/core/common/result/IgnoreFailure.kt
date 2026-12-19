package com.ashcrest.omni.core.common.result

/**
 * 执行一段「失败也无所谓」的清理操作，并显式丢弃结果。
 *
 * ## 为什么需要它
 *
 * 代码里有大量这种写法：
 *
 * ```kotlin
 * runCatching { decoder.release() }   // 编译器警告：RETURN_VALUE_NOT_USED
 * runCatching { tempFile.delete() }
 * ```
 *
 * 这些调用的语义就是「尽力而为、失败静默」（资源释放、临时文件清理），
 * 返回值本来就不需要。直接 `runCatching` 会触发
 * `RETURN_VALUE_NOT_USED` 警告，导致编译输出被几十条噪声淹没。
 *
 * `ignoreFailure` 用 `_ =` 语义把结果显式丢弃，调用点意图更清晰：
 * **这里不关心成功与否**。
 */
inline fun ignoreFailure(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        // 清理类操作失败不影响主流程
    }
}
