package com.ashcrest.omni.app.native

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ashcrest.omni.core.common.native.OmniNative
import com.ashcrest.omni.core.converter.engine.ArchiveConverter
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ZIP 处理的设备端差分测试：Rust 原生实现 vs Kotlin 实现。
 *
 * 两类验证：
 * 1. **正确性/安全**：原生路径必须得出与 Kotlin 相同的结果；恶意输入必须被拒绝。
 * 2. **性能**：同一份归档的耗时对照。
 *
 * 安全用例尤其重要 —— Rust 侧若不拒绝 zip-slip，就是真实的提权风险。
 */
@RunWith(AndroidJUnit4::class)
class ArchiveNativeTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun requireNative() {
        assumeTrue(
            "当前设备无法加载 arm64 原生库（${OmniNative.unavailableReason}），跳过压缩包测试",
            OmniNative.isAvailable,
        )
    }

    private fun dir(tag: String): File =
        File(context.cacheDir, "arc-test-$tag").apply {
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

    @Test
    fun 生产默认使用Rust压缩包后端() {
        // 解压受 IO 限制，加速比不大，但语义与 Kotlin 完全一致且无副作用，
        // 按「有提升且无副作用就用 Rust」的原则默认启用。
        org.junit.Assert.assertTrue(
            "默认后端应为 Rust（失败会自动回退 Kotlin）",
            ArchiveConverter.useNativeZipBackend,
        )
    }

    // ---------------------------------------------------------------- 正确性

    @Test
    fun 原生解压与Kotlin结果一致() {
        val dir = dir("diff")
        val zip = File(dir, "in.zip")
        makeZip(zip, mapOf("a.txt" to "hello", "sub/b.txt" to "world", "sub/c.txt" to "x".repeat(500)))

        val nativeOut = File(dir, "native").apply { mkdirs() }
        val kotlinOut = File(dir, "kotlin").apply { mkdirs() }

        val nNative = OmniNative.extractZip(zip, nativeOut)
        val nKotlin = ArchiveConverter.extract(zip, "zip", kotlinOut)

        assertEquals("文件数应一致", nKotlin, nNative)
        assertEquals(3, nNative)
        assertEquals(File(kotlinOut, "a.txt").readText(), File(nativeOut, "a.txt").readText())
        assertEquals(File(kotlinOut, "sub/b.txt").readText(), File(nativeOut, "sub/b.txt").readText())
        assertEquals(File(kotlinOut, "sub/c.txt").length(), File(nativeOut, "sub/c.txt").length())
    }

    @Test
    fun 原生打包可被Kotlin解压() {
        val dir = dir("pack")
        val src = File(dir, "src").apply { mkdirs() }
        File(src, "x.txt").writeText("X")
        File(src, "d").mkdirs()
        File(src, "d/y.txt").writeText("Y")

        val outZip = File(dir, "packed.zip")
        val n = OmniNative.packZip(src, outZip)
        assertEquals(2, n)
        assertTrue("产物应非空", outZip.length() > 0)

        val out = File(dir, "out").apply { mkdirs() }
        ArchiveConverter.extract(outZip, "zip", out)
        assertEquals("X", File(out, "x.txt").readText())
        assertEquals("Y", File(out, "d/y.txt").readText())
    }

    // ---------------------------------------------------------------- 安全（关键）

    @Test
    fun 原生拒绝ZipSlip穿越() {
        val dir = dir("slip")
        val zip = File(dir, "evil.zip")
        makeZip(zip, mapOf("../escaped-native.txt" to "pwned"))
        val out = File(dir, "out").apply { mkdirs() }

        val e = runCatching { OmniNative.extractZip(zip, out) }.exceptionOrNull()
        assertTrue("必须拒绝 ../ 穿越，实际：$e", e != null)
        assertTrue(
            "错误应标识为路径不安全：${e?.message}",
            e!!.message!!.contains("UNSAFE_PATH"),
        )
        assertTrue("不应在目标目录外写文件", !File(dir, "escaped-native.txt").exists())
    }

    @Test
    fun 原生拒绝绝对路径() {
        val dir = dir("abs")
        val zip = File(dir, "evil.zip")
        makeZip(zip, mapOf("/tmp/absolute-native.txt" to "pwned"))
        val e = runCatching { OmniNative.extractZip(zip, File(dir, "out")) }.exceptionOrNull()
        assertTrue("必须拒绝绝对路径：$e", e != null)
        assertTrue(e!!.message!!.contains("UNSAFE_PATH"))
    }

    @Test
    fun 原生拒绝损坏归档() {
        val dir = dir("corrupt")
        val bad = File(dir, "bad.zip").apply { writeText("not a zip at all") }
        val e = runCatching { OmniNative.extractZip(bad, File(dir, "out")) }.exceptionOrNull()
        assertTrue("应识别为损坏：$e", e != null)
        assertTrue(e!!.message!!.contains("CORRUPT_ARCHIVE"))
    }

    @Test
    fun 原生拒绝超多条目() {
        val dir = dir("many")
        val zip = File(dir, "many.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            repeat(ArchiveConverter.MAX_ENTRIES + 1) { i ->
                z.putNextEntry(ZipEntry("f$i.txt"))
                z.write(1)
                z.closeEntry()
            }
        }
        val e = runCatching { OmniNative.extractZip(zip, File(dir, "out")) }.exceptionOrNull()
        assertTrue("必须限制条目数：$e", e != null)
        assertTrue(e!!.message!!.contains("ARCHIVE_LIMIT"))
    }

    // ---------------------------------------------------------------- 差分（Rust vs Kotlin）

    /** 用指定后端解压并返回「相对路径 → 内容」的映射。 */
    private fun extractTree(zip: File, out: File, native: Boolean): Map<String, String> {
        val saved = ArchiveConverter.useNativeZipBackend
        ArchiveConverter.useNativeZipBackend = native
        try {
            ArchiveConverter.extract(zip, "zip", out)
        } finally {
            ArchiveConverter.useNativeZipBackend = saved
        }
        return out.walkTopDown()
            .filter { it.isFile }
            .associate { it.relativeTo(out).path.replace('\\', '/') to it.readText() }
    }

    private fun assertSameTree(name: String, zip: File) {
        // 注意：不能再用 dir(...) —— 它会 deleteRecursively 把刚生成的 zip 一起删掉。
        val base = zip.parentFile!!
        val kOut = File(base, "out-$name-k").apply { deleteRecursively(); mkdirs() }
        val rOut = File(base, "out-$name-r").apply { deleteRecursively(); mkdirs() }
        val kTree = extractTree(zip, kOut, native = false)
        val rTree = extractTree(zip, rOut, native = true)
        assertEquals("$name：文件树应完全一致", kTree, rTree)
    }

    @Test
    fun 差分_普通压缩包() {
        val dir = dir("diff-normal")
        val zip = File(dir, "a.zip")
        makeZip(zip, mapOf("a.txt" to "hello", "sub/b.txt" to "world", "sub/deep/c.txt" to "x".repeat(300)))
        assertSameTree("normal", zip)
    }

    @Test
    fun 差分_空文件() {
        val dir = dir("diff-emptyfile")
        val zip = File(dir, "b.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("empty.txt"))
            z.closeEntry()
            z.putNextEntry(ZipEntry("normal.txt"))
            z.write("content".toByteArray())
            z.closeEntry()
        }
        assertSameTree("emptyfile", zip)
    }

    @Test
    fun 差分_中间含dotdot两条路径都拒绝() {
        // Android 的 ZipInputStream 会拒绝任何含 `..` 的条目名（SafeZipPathValidatorCallback）；
        // Rust 侧同样拒绝。JVM 的 java.util.zip 不校验，所以这条只能在设备上验证。
        val dir = dir("diff-innerdotdot")
        val zip = File(dir, "c.zip")
        makeZip(zip, mapOf("a/../b.txt" to "safe"))

        val kErr = runCatching {
            ArchiveConverter.useNativeZipBackend = false
            ArchiveConverter.extract(zip, "zip", File(dir, "k").apply { mkdirs() })
        }.exceptionOrNull()
        val rErr = runCatching {
            ArchiveConverter.useNativeZipBackend = true
            ArchiveConverter.extract(zip, "zip", File(dir, "r").apply { mkdirs() })
        }.exceptionOrNull()
        assertTrue("Kotlin 路径应拒绝含 .. 的条目：$kErr", kErr != null)
        assertTrue("Rust 路径应拒绝含 .. 的条目：$rErr", rErr != null)
    }

    @Test
    fun 差分_含目录条目() {
        // 目录条目也计入返回值，两边必须一致
        val dir = dir("diff-dirs")
        val zip = File(dir, "d.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("dir/"))
            z.closeEntry()
            z.putNextEntry(ZipEntry("dir/file.txt"))
            z.write("x".toByteArray())
            z.closeEntry()
        }
        assertSameTree("dirs", zip)
    }

    @Test
    fun 差分_空压缩包() {
        val dir = dir("diff-empty")
        val zip = File(dir, "e.zip")
        ZipOutputStream(zip.outputStream()).use { it.finish() }
        assertSameTree("empty", zip)
    }

    // ---------------------------------------------------------------- 性能

    @Test
    fun zip解压性能对照() {
        val dir = dir("perf")
        val zip = File(dir, "perf.zip")
        // 用**接近不可压缩**的伪随机数据：真实媒体的压缩比通常在 1.0–1.2，
        // 而全 "abcabc…" 这类数据压缩比上百倍，会让两端都变成「写 240MB 磁盘」的 IO 测试。
        val rnd = java.util.Random(42)
        ZipOutputStream(zip.outputStream().buffered()).use { z ->
            repeat(100) { i ->
                z.putNextEntry(ZipEntry("dir$i/file.bin"))
                val payload = ByteArray(200 * 1024).also { rnd.nextBytes(it) }
                z.write(payload)
                z.closeEntry()
            }
        }
        println("[perf] zip 大小: ${"%.2f".format(zip.length() / 1024.0 / 1024.0)} MB, 200 条目")

        fun runOnce(native: Boolean, tag: String): Long {
            val out = File(dir, "out-$tag").apply { deleteRecursively(); mkdirs() }
            val t0 = System.nanoTime()
            if (native) OmniNative.extractZip(zip, out) else ArchiveConverter.extract(zip, "zip", out)
            val dt = System.nanoTime() - t0
            out.deleteRecursively()
            return dt
        }

        repeat(1) { runOnce(true, "warm") }
        val kr = (1..2).map { runOnce(false, "k$it") }.average().toLong()
        val nr = (1..2).map { runOnce(true, "n$it") }.average().toLong()
        println("[perf] zip 解压 Kotlin: ${kr / 1_000_000.0} ms")
        println("[perf] zip 解压 Rust:   ${nr / 1_000_000.0} ms")
        println("[perf] 加速比: ${"%.2f".format(kr.toDouble() / nr.toDouble())}x")
        assertTrue("结果不应离谱", nr < kr * 10)
    }
}
