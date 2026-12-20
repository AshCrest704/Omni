package com.ashcrest.omni.core.converter.engine

import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 压缩包处理的正确性与**安全**基线。
 *
 * 安全用例比功能用例更重要：这些边界一旦回归，用户解压任意下载来的压缩包
 * 就可能被写入目标目录之外（zip-slip）或被「压缩炸弹」撑爆存储。
 * 阶段 3 迁移 Rust 时，这些用例必须保持全绿（Rust 路径与 Kotlin 路径都要过）。
 */
class ArchiveConverterBaselineTest {

    private fun tempDir(name: String): File =
        File(System.getProperty("java.io.tmpdir"), "omni-arc-test/$name").apply {
            deleteRecursively()
            mkdirs()
        }

    private fun makeZip(target: File, entries: Map<String, String>) {
        ZipOutputStream(target.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    // ---------------------------------------------------------------- 功能

    @Test
    fun `zip 解压保留目录结构与内容`() {
        val dir = tempDir("zip-basic")
        val zip = File(dir, "in.zip")
        makeZip(
            zip,
            mapOf(
                "a.txt" to "hello",
                "sub/b.txt" to "world",
            ),
        )
        val out = File(dir, "out").apply { mkdirs() }
        val n = ArchiveConverter.extract(zip, "zip", out)
        assertEquals(2, n)
        assertEquals("hello", File(out, "a.txt").readText())
        assertEquals("world", File(out, "sub/b.txt").readText())
    }

    @Test
    fun `zip 打包后可再次解出相同内容`() {
        val dir = tempDir("zip-roundtrip")
        val src = File(dir, "src").apply { mkdirs() }
        File(src, "x.txt").writeText("X")
        File(src, "d").mkdirs()
        File(src, "d/y.txt").writeText("Y")

        val zip = File(dir, "packed.zip")
        ArchiveConverter.pack(src, "zip", zip)
        assertTrue("产物应存在且非空", zip.isFile && zip.length() > 0)

        val out = File(dir, "out").apply { mkdirs() }
        ArchiveConverter.extract(zip, "zip", out)
        assertEquals("X", File(out, "x.txt").readText())
        assertEquals("Y", File(out, "d/y.txt").readText())
    }

    @Test
    fun `tar 打包与解压往返`() {
        val dir = tempDir("tar-roundtrip")
        val src = File(dir, "src").apply { mkdirs() }
        File(src, "a.txt").writeText("AAA")
        File(src, "b.txt").writeText("B".repeat(1000))

        val tar = File(dir, "packed.tar")
        ArchiveConverter.pack(src, "tar", tar)
        val out = File(dir, "out").apply { mkdirs() }
        ArchiveConverter.extract(tar, "tar", out)
        assertEquals("AAA", File(out, "a.txt").readText())
        assertEquals(1000, File(out, "b.txt").length().toInt())
    }

    @Test
    fun `tgz 打包与解压往返`() {
        val dir = tempDir("tgz-roundtrip")
        val src = File(dir, "src").apply { mkdirs() }
        File(src, "c.txt").writeText("content-" + "z".repeat(500))

        val tgz = File(dir, "packed.tgz")
        ArchiveConverter.pack(src, "tgz", tgz)
        val out = File(dir, "out").apply { mkdirs() }
        ArchiveConverter.extract(tgz, "tgz", out)
        assertTrue(File(out, "c.txt").readText().startsWith("content-"))
    }

    @Test
    fun `单个 gz 解出同名文件`() {
        val dir = tempDir("gz-single")
        val plain = "plain text payload"
        val gz = File(dir, "note.txt.gz")
        GZIPOutputStream(gz.outputStream()).use { it.write(plain.toByteArray()) }

        val out = File(dir, "out").apply { mkdirs() }
        val n = ArchiveConverter.extract(gz, "gz", out)
        assertEquals(1, n)
        assertEquals(plain, File(out, "note.txt").readText())
    }

    @Test
    fun `不支持格式给出明确错误`() {
        val dir = tempDir("unsupported")
        val f = File(dir, "x.tbz").apply { writeText("x") }
        val e = runCatching {
            ArchiveConverter.extract(f, "tbz", File(dir, "out"))
        }.exceptionOrNull()
        assertTrue("应抛出 IllegalArgumentException", e is IllegalArgumentException)
        assertTrue("错误信息应说明不支持", e!!.message!!.contains("不支持"))
    }

    // ---------------------------------------------------------------- 安全

    @Test
    fun `zip-slip 路径穿越被拒绝`() {
        val dir = tempDir("zip-slip")
        val zip = File(dir, "evil.zip")
        makeZip(zip, mapOf("../escaped.txt" to "pwned"))
        val out = File(dir, "out").apply { mkdirs() }

        val e = runCatching { ArchiveConverter.extract(zip, "zip", out) }.exceptionOrNull()
        assertTrue("必须拒绝 ../ 穿越", e is IllegalArgumentException)
        assertTrue(
            "不应在目标目录外写出文件",
            !File(dir, "escaped.txt").exists(),
        )
    }

    @Test
    fun `zip 绝对路径条目被拒绝`() {
        val dir = tempDir("zip-abs")
        val zip = File(dir, "evil.zip")
        makeZip(zip, mapOf("/tmp/absolute.txt" to "pwned"))
        val out = File(dir, "out").apply { mkdirs() }

        val e = runCatching { ArchiveConverter.extract(zip, "zip", out) }.exceptionOrNull()
        assertTrue("必须拒绝绝对路径", e is IllegalArgumentException)
    }

    @Test
    fun `深层穿越路径被拒绝`() {
        val dir = tempDir("zip-deep")
        val zip = File(dir, "evil.zip")
        makeZip(zip, mapOf("a/b/../../../../outside.txt" to "pwned"))
        val out = File(dir, "out").apply { mkdirs() }

        val e = runCatching { ArchiveConverter.extract(zip, "zip", out) }.exceptionOrNull()
        assertTrue("必须拒绝规范化后越界的路径", e is IllegalArgumentException)
    }

    @Test
    fun `超过条目数上限被拒绝`() {
        val dir = tempDir("too-many")
        val zip = File(dir, "many.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            repeat(ArchiveConverter.MAX_ENTRIES + 1) { i ->
                z.putNextEntry(ZipEntry("f$i.txt"))
                z.write(1)
                z.closeEntry()
            }
        }
        val out = File(dir, "out").apply { mkdirs() }
        val e = runCatching { ArchiveConverter.extract(zip, "zip", out) }.exceptionOrNull()
        assertTrue("必须限制条目数", e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("条目过多"))
    }

    @Test
    fun `规范化双扩展名`() {
        assertEquals("tgz", ArchiveConverter.normalize("tar.gz"))
        assertEquals("tgz", ArchiveConverter.normalize("TGZ"))
        assertEquals("tbz", ArchiveConverter.normalize("tar.bz2"))
        assertEquals("txz", ArchiveConverter.normalize("tar.xz"))
        assertEquals("zip", ArchiveConverter.normalize("ZIP"))
    }
}
