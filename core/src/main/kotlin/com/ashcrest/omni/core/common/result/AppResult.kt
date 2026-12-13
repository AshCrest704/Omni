package com.ashcrest.omni.core.common.result

/**
 * 统一结果封装。
 *
 * 全项目不使用异常作为控制流：所有可能失败的操作返回 [AppResult]，
 * 调用方用 `when` 穷尽分支。这样错误信息能一路带到 UI，不会被
 * `runCatching` 吞掉，也不会在 ViewModel 里变成 `null`。
 */
sealed interface AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>
}

/** 便捷构造：把可能抛异常的计算包成 [AppResult]，异常转成 [AppError] */
inline fun <T> catching(error: (Throwable) -> AppError, block: () -> T): AppResult<T> =
    try {
        AppResult.Success(block())
    } catch (t: Throwable) {
        AppResult.Failure(error(t))
    }

/** 映射成功值，失败原样透传 */
inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(data))
    is AppResult.Failure -> this
}

/** 在成功分支执行副作用并返回自身，便于链式调用 */
inline fun <T> AppResult<T>.onSuccess(action: (T) -> Unit): AppResult<T> {
    if (this is AppResult.Success) action(data)
    return this
}

/** 在失败分支执行副作用并返回自身 */
inline fun <T> AppResult<T>.onFailure(action: (AppError) -> Unit): AppResult<T> {
    if (this is AppResult.Failure) action(error)
    return this
}

/** 取成功值，失败返回 null */
fun <T> AppResult<T>.getOrNull(): T? = (this as? AppResult.Success)?.data
