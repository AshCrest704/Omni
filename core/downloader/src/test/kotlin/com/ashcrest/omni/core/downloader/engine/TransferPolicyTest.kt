package com.ashcrest.omni.core.downloader.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 媒体头校验测试。
 *
 * 守护的场景：CDN 签名过期时返回 200 + HTML 登录页，
 * 不拦住就会把 HTML 写进 .mp4，用户得到「能下载、能保存、打不开」的文件。
 */
class TransferPolicyTest {

    @Test
    fun `rejects html doctype`() {
        assertFalse(TransferPolicy.hasValidMediaHeader("<!DOCTYPE html><html>".toByteArray()))
    }

    @Test
    fun `rejects html tag`() {
        assertFalse(TransferPolicy.hasValidMediaHeader("<html><body>login</body>".toByteArray()))
    }

    @Test
    fun `rejects xml`() {
        assertFalse(TransferPolicy.hasValidMediaHeader("<?xml version=\"1.0\"?>".toByteArray()))
    }

    @Test
    fun `rejects json object`() {
        assertFalse(TransferPolicy.hasValidMediaHeader("{\"code\":403,\"msg\":\"expired\"}".toByteArray()))
    }

    @Test
    fun `rejects json array`() {
        assertFalse(TransferPolicy.hasValidMediaHeader("[{\"error\":\"forbidden\"}]".toByteArray()))
    }

    @Test
    fun `rejects hls manifest`() {
        assertFalse(
            TransferPolicy.hasValidMediaHeader("#EXTM3U\n#EXT-X-VERSION:3".toByteArray()),
        )
    }

    @Test
    fun `accepts mp4 ftyp`() {
        val header = ByteArray(16).also {
            // 前 4 字节是 box size，4..7 是 'ftyp'
            it[0] = 0x00
            it[1] = 0x00
            it[2] = 0x00
            it[3] = 0x20
            "ftyp".toByteArray().copyInto(it, 4)
        }
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `accepts webm ebml`() {
        val header = byteArrayOf(
            0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(),
            0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08,
        )
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `accepts flv`() {
        val header = "FLV".toByteArray(Charsets.ISO_8859_1) +
            byteArrayOf(0x01, 0x05, 0x00, 0x00, 0x00, 0x09) +
            ByteArray(8)
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `accepts jpeg`() {
        val header = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01,
        )
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `accepts png`() {
        val header = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D,
        )
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `accepts gif`() {
        val header = "GIF89a".toByteArray(Charsets.ISO_8859_1) +
            byteArrayOf(0x01, 0x00, 0x01, 0x00) +
            ByteArray(4)
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `accepts webp riff`() {
        val header = ByteArray(16).also {
            "RIFF".toByteArray().copyInto(it, 0)
            "WEBP".toByteArray().copyInto(it, 8)
        }
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `accepts mp3 id3`() {
        val header = "ID3".toByteArray(Charsets.ISO_8859_1) +
            byteArrayOf(0x04, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00) +
            ByteArray(4)
        assertTrue(TransferPolicy.hasValidMediaHeader(header))
    }

    @Test
    fun `rejects too short`() {
        assertFalse(TransferPolicy.hasValidMediaHeader(ByteArray(4)))
    }

    @Test
    fun `looksLikeMarkup flags html json xml`() {
        assertTrue(TransferPolicy.looksLikeMarkup("text/html; charset=utf-8"))
        assertTrue(TransferPolicy.looksLikeMarkup("application/json"))
        assertTrue(TransferPolicy.looksLikeMarkup("application/xml"))
        assertFalse(TransferPolicy.looksLikeMarkup("video/mp4"))
        assertFalse(TransferPolicy.looksLikeMarkup("image/jpeg"))
        assertFalse(TransferPolicy.looksLikeMarkup(null))
    }

    @Test
    fun `strongTag rejects weak etag`() {
        assertTrue(TransferPolicy.strongTag("\"abc123\"") != null)
        // W/ 前缀是弱校验，不能用于续传
        assertTrue(TransferPolicy.strongTag("W/\"abc123\"") == null)
        // 不带引号的不算合法 ETag
        assertTrue(TransferPolicy.strongTag("abc123") == null)
        assertTrue(TransferPolicy.strongTag(null) == null)
    }
}

/**
 * 分片计划测试。
 */
class ChunkPlannerTest {

    @Test
    fun `no plan for small files`() {
        assertTrue(ChunkPlanner.plan(1024, 4).isEmpty())
        assertTrue(ChunkPlanner.plan(ChunkPlanner.MIN_PARALLEL_BYTES - 1, 4).isEmpty())
    }

    @Test
    fun `no plan for single thread`() {
        assertTrue(ChunkPlanner.plan(100L * 1024 * 1024, 1).isEmpty())
    }

    @Test
    fun `parts cover entire file exactly`() {
        val total = 100L * 1024 * 1024
        val parts = ChunkPlanner.plan(total, 4)

        assertTrue(parts.isNotEmpty())
        // 第一段从 0 开始
        assertTrue(parts.first().start == 0L)
        // 最后一段覆盖到末尾
        assertTrue(parts.last().end == total - 1)
        // 段间无缝衔接
        parts.zipWithNext().forEach { (a, b) ->
            assertTrue("段间必须无缝：${a.end} -> ${b.start}", b.start == a.end + 1)
        }
        // 长度之和等于总长
        assertTrue(parts.sumOf { it.length } == total)
    }

    @Test
    fun `parts handle non divisible total`() {
        // 故意取一个除不尽的长度
        val total = 100L * 1024 * 1024 + 7
        val parts = ChunkPlanner.plan(total, 3)

        assertTrue(parts.sumOf { it.length } == total)
        assertTrue(parts.last().end == total - 1)
    }

    @Test
    fun `part length matches range`() {
        val parts = ChunkPlanner.plan(32L * 1024 * 1024, 4)
        parts.forEach { part ->
            assertTrue(part.length == part.end - part.start + 1)
        }
    }
}
