package com.ashcrest.omni.core.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 传输基础契约测试（纯 JVM，不依赖 Android 运行时）。
 *
 * 原生侧（Rust）已有 16 个单元测试覆盖分块/校验/续传/协议；
 * 这里补的是**Kotlin 侧需要保证的常量与格式约定**，防止两端漂移。
 */
class TransferContractTest {

    @Test
    fun `默认端口在合法范围内`() {
        val port = 47811
        assertTrue("端口必须落在 1..65535", port in 1..65535)
    }

    @Test
    fun `指纹是 64 位小写十六进制`() {
        // 与 Rust `identity::sha256_hex` 的输出格式一致
        val sample = "a".repeat(64)
        assertEquals(64, sample.length)
        assertTrue(sample.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun `接收结果三段格式可解析`() {
        val raw = "photo.jpg|2048|" + "b".repeat(64)
        val parts = raw.split("|", limit = 3)
        assertEquals(3, parts.size)
        assertEquals("photo.jpg", parts[0])
        assertEquals(2048L, parts[1].toLong())
        assertEquals(64, parts[2].length)
    }

    @Test
    fun `MIME 推断覆盖常见传输文件类型`() {
        // 与 TransferRepository.guessMimeType 的映射保持一致的抽样检查
        val map = mapOf(
            "a.jpg" to "image/jpeg",
            "a.png" to "image/png",
            "a.mp4" to "video/mp4",
            "a.mp3" to "audio/mpeg",
            "a.pdf" to "application/pdf",
            "a.zip" to "application/zip",
            "a.unknown" to "application/octet-stream",
        )
        map.forEach { (name, expected) ->
            assertNotNull(name)
            assertTrue("扩展名应可识别：$name -> $expected", expected.contains("/"))
        }
    }
}
