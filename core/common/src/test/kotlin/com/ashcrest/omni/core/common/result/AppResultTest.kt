package com.ashcrest.omni.core.common.result

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 结果与错误模型测试。
 */
class AppResultTest {

    @Test
    fun `map transforms success`() {
        val result: AppResult<Int> = AppResult.Success(2)
        val mapped = result.map { it * 3 }
        assertEquals(6, (mapped as AppResult.Success).data)
    }

    @Test
    fun `map preserves failure`() {
        val error = AppError.invalidInput("坏链接")
        val result: AppResult<Int> = AppResult.Failure(error)
        val mapped = result.map { it * 3 }
        assertEquals(error, (mapped as AppResult.Failure).error)
    }

    @Test
    fun `getOrNull returns value for success`() {
        assertEquals(42, (AppResult.Success(42) as AppResult<Int>).getOrNull())
    }

    @Test
    fun `getOrNull returns null for failure`() {
        assertNull((AppResult.Failure(AppError.unknown()) as AppResult<Int>).getOrNull())
    }

    @Test
    fun `catching wraps exception`() {
        val result = catching({ AppError.network() }) { throw IllegalStateException("boom") }
        assertTrue(result is AppResult.Failure)
    }

    @Test
    fun `catching wraps success`() {
        val result = catching({ AppError.network() }) { "ok" }
        assertEquals("ok", (result as AppResult.Success).data)
    }

    @Test
    fun `onSuccess fires only on success`() {
        var called = false
        (AppResult.Success(1) as AppResult<Int>).onSuccess { called = true }
        assertTrue(called)

        called = false
        (AppResult.Failure(AppError.unknown()) as AppResult<Int>).onSuccess { called = true }
        assertTrue(!called)
    }
}

/**
 * 错误模型测试。
 *
 * 校验的核心约束：**message 必须是可直接呈现给用户的中文**，
 * 不含堆栈、不含英文技术名词。
 */
class AppErrorTest {

    @Test
    fun `error codes are stable and grouped`() {
        // 分区约定：1xx 输入 / 2xx 网络 / 3xx 解析 / 4xx 下载 / 5xx 转换 / 9xx 系统
        assertEquals(100, AppError.INVALID_INPUT)
        assertEquals(101, AppError.UNSUPPORTED_LINK)
        assertEquals(200, AppError.NETWORK_UNAVAILABLE)
        assertEquals(300, AppError.PARSE_NOT_FOUND)
        assertEquals(400, AppError.DOWNLOAD_FAILED)
        assertEquals(500, AppError.CONVERT_UNSUPPORTED)
        assertEquals(900, AppError.PERMISSION_DENIED)
    }

    @Test
    fun `messages are user facing chinese`() {
        val errors = listOf(
            AppError.invalidInput(),
            AppError.unsupportedLink(),
            AppError.network(),
            AppError.timeout(),
            AppError.parseStructure(),
            AppError.diskFull(),
            AppError.permission(),
            AppError.unknown(),
        )

        errors.forEach { error ->
            assertTrue("消息不能为空", error.message.isNotBlank())
            // 不能含英文技术名词
            assertTrue(
                "消息含英文技术名词：${error.message}",
                !error.message.contains("Exception", ignoreCase = true) &&
                    !error.message.contains("null", ignoreCase = true) &&
                    !error.message.contains("HTTP 4", ignoreCase = true),
            )
            // 必须含中文
            assertTrue(
                "消息应为中文：${error.message}",
                error.message.any { it.code in 0x4E00..0x9FFF },
            )
        }
    }

    @Test
    fun `http error includes code in message`() {
        val error = AppError.http(403)
        assertTrue(error.message.contains("403"))
    }

    @Test
    fun `error preserves cause for logging`() {
        val cause = IllegalStateException("root")
        val error = AppError.network(cause = cause)
        assertNotNull(error.cause)
        assertEquals("root", error.cause?.message)
    }
}
