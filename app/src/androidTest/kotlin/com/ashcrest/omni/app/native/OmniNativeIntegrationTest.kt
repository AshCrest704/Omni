package com.ashcrest.omni.app.native

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ashcrest.omni.core.common.native.OmniNative
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rust 原生核心的 JNI 集成测试（instrumented，需真机或模拟器）。
 *
 * ## 为什么放在 :app 而不是 :core
 *
 * :core 是 library 模块，其 `androidTest` APK 在部分 AGP/ROM 组合下运行时拿不到
 * 打包进 APK 的 native 库（`dlopen: library not found`）。:app 的 androidTest 与
 * 正式 APK 走同一条安装路径，验证的正是用户实际运行的形态。
 *
 * ## 设备不满足时跳过而不是失败
 *
 * 项目只打 `arm64-v8a`。若运行在纯 x86_64 且无 arm 翻译层的模拟器上，
 * `loadLibrary` 必然失败 —— 那是环境限制，不是代码缺陷，因此用 [assumeTrue] 跳过。
 */
@RunWith(AndroidJUnit4::class)
class OmniNativeIntegrationTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun requireNativeAvailable() {
        assumeTrue(
            "当前设备无法加载 arm64 原生库（${OmniNative.unavailableReason}），跳过 JNI 测试",
            OmniNative.isAvailable,
        )
    }

    @Test
    fun abi版本与Kotlin一致() {
        assertTrue(OmniNative.isAvailable)
        assertTrue("nativeVersion 不应为空", !OmniNative.nativeVersion.isNullOrBlank())
    }

    @Test
    fun 字符串往返保持UTF8无损() {
        val samples = listOf("hello", "中文内容", "emoji 🚀🎬", "混合 mixed 文本 123", "")
        samples.forEach { s ->
            assertEquals("echo 往返应一致：[$s]", s, OmniNative.echo(s))
        }
    }

    @Test
    fun sha256与JDK实现一致_小文件() {
        val file = File(context.cacheDir, "native-hash-small.txt")
            .apply { writeText("abc", Charsets.UTF_8) }
        try {
            assertEquals("小文件 SHA-256 应与 JDK 实现一致", jdkSha256(file), OmniNative.sha256(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun sha256与JDK实现一致_大文件() {
        // 2 MiB：覆盖 Rust 侧 64 KiB 分块循环的多次迭代
        val file = File(context.cacheDir, "native-hash-large.bin")
        val chunk = ByteArray(64 * 1024) { (it % 251).toByte() }
        file.outputStream().use { out -> repeat(32) { out.write(chunk) } }
        try {
            assertEquals("大文件 SHA-256 应与 JDK 实现一致", jdkSha256(file), OmniNative.sha256(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun sha256结果是小写十六进制() {
        val file = File(context.cacheDir, "native-hash-case.txt")
            .apply { writeText("Omni", Charsets.UTF_8) }
        try {
            val actual = OmniNative.sha256(file)
            assertTrue("应全为小写 hex：$actual", actual.all { it in '0'..'9' || it in 'a'..'f' })
            assertEquals(64, actual.length)
        } finally {
            file.delete()
        }
    }

    @Test
    fun sha256空文件返回标准摘要() {
        val file = File(context.cacheDir, "native-hash-empty.txt").apply { writeText("") }
        try {
            assertEquals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                OmniNative.sha256(file),
            )
        } finally {
            file.delete()
        }
    }

    private fun jdkSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
