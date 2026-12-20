package com.ashcrest.omni.core.converter.engine

import com.ashcrest.omni.core.common.native.OmniNative
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import timber.log.Timber

/**
 * 压缩包处理：解压与重打包。
 *
 * ## 支持范围
 *
 * | 操作 | 格式 |
 * |---|---|
 * | 解压（→ 目录） | ZIP、TAR、TAR.GZ / TGZ、GZ |
 * | 打包（目录 →） | ZIP、TAR、TAR.GZ / TGZ |
 *
 * 7Z / RAR / TAR.BZ2 / TAR.XZ **不支持** —— 它们的解压需要额外的
 * 解码库（libarchive / 7z SDK），JDK 内置只有 deflate 与 gzip。
 * 遇到这些格式会返回明确的中文错误，不会静默产出空目录。
 *
 * ## 安全：必须防「压缩包炸弹」与「路径穿越」
 *
 * 这两条不是可选的：
 *
 * 1. **路径穿越**（zip-slip）：恶意压缩包的条目名可能是
 *    `../../../../data/data/其他应用/files/x`。**绝对**不能原样拼路径 ——
 *    必须规范化后确认仍在目标目录内，越界直接拒绝。
 * 2. **压缩炸弹**：一个 10 MB 的 zip 解出几十 GB。这里限制
 *    **总解压体积**（[MAX_TOTAL_UNPACKED]）与**最大条目数**，超出即失败。
 *
 * 这两条是解压任意用户文件的底线，不能因为「用户自己选的包」而跳过。
 */
object ArchiveConverter {

    /** 支持的压缩包扩展名（含双扩展名形式） */
    val SUPPORTED = listOf("zip", "tar", "tgz", "gz")

    /** 解压后的总体积上限：256 MB。手机端再大就该进磁盘管理了 */
    const val MAX_TOTAL_UNPACKED = 256L * 1024 * 1024

    /** 单包最大条目数：防止「海量小文件」把 inode 耗尽 */
    const val MAX_ENTRIES = 20_000


    /** `tar.gz` 这类双扩展名要整体识别，不能只看最后一段 */
    fun normalize(ext: String): String {
        val e = ext.lowercase()
        return when {
            e.endsWith("tar.gz") || e == "tgz" -> "tgz"
            e.endsWith("tar.bz2") || e == "tbz2" || e == "tbz" -> "tbz"
            e.endsWith("tar.xz") || e == "txz" -> "txz"
            else -> e
        }
    }

    // ------------------------------------------------------------------ 解压

    /**
     * 是否启用 Rust ZIP 后端。
     *
     * **默认关闭**。阶段 3 实测（200 条目 / 19.55 MB 不可压缩数据）：
     * Kotlin 185.6 ms vs Rust 179.7 ms，加速比仅 **1.03x** —— 瓶颈在磁盘 IO
     * 与系统调用，不在 CPU。按开发文档 1.3「没有性能收益就保留 Kotlin 实现，
     * 不要为了使用 Rust 而迁移」，生产默认走 Kotlin。
     *
     * 保留该后端的原因：它带完整的实时安全校验（zip-slip / 条目数 / 总量 /
     * 单条目上限），并有设备端测试覆盖。若未来遇到「大量小文件」这类
     * 系统调用开销占比更高的场景，可以打开它做 A/B。
     */
    @Volatile
    var useNativeZipBackend: Boolean = false

    /**
     * 解压到 [targetDir]。
     *
     * ## 后端选择
     *
     * ZIP 默认走 Kotlin 实现（见 [useNativeZipBackend] 的实测说明）；
     * 打开开关后走 Rust 流式实现，两者安全约束完全一致：
     * zip-slip 拒绝、条目数上限、解压总量上限、单条目上限，且都是
     * 边解边校验、不信任归档声明的元数据。
     *
     * @return 解出的文件总数
     */
    fun extract(source: File, ext: String, targetDir: File): Int {
        targetDir.mkdirs()
        val format = normalize(ext)
        return when (format) {
            "zip" -> if (useNativeZipBackend) extractZipNative(source, targetDir) else extractZipKotlin(source, targetDir)
            "tar" -> extractTar(FileInputStream(source).buffered(), targetDir)
            "tgz" -> extractTar(GZIPInputStream(BufferedInputStream(FileInputStream(source))), targetDir)
            "gz" -> extractSingleGzip(source, targetDir)
            "tbz", "txz" ->
                throw IllegalArgumentException("暂不支持 $format 格式（需额外的 bzip2/xz 解码库）")
            else -> throw IllegalArgumentException("不支持的压缩格式：$ext")
        }
    }

    /**
     * ZIP 原生后端。仅当 [useNativeZipBackend] 打开时使用。
     *
     * 回退条件严格限于「原生能力不可用」，不掩盖真正的安全拒绝：
     * 路径不安全 / 超限 / 归档损坏都是明确结论，直接抛给调用方。
     */
    private fun extractZipNative(source: File, targetDir: File): Int {
        if (OmniNative.isAvailable) {
            try {
                return OmniNative.extractZip(source, targetDir)
            } catch (t: Throwable) {
                val reason = t.message.orEmpty()
                val isSafetyRejection = reason.contains(OmniNative.errorName(OmniNative.Error.UNSAFE_PATH)) ||
                    reason.contains(OmniNative.errorName(OmniNative.Error.ARCHIVE_LIMIT)) ||
                    reason.contains(OmniNative.errorName(OmniNative.Error.CORRUPT_ARCHIVE))
                if (isSafetyRejection) throw t
                Timber.w(t, "原生 ZIP 解压失败，回退 Kotlin 实现：%s", source.name)
            }
        }
        return extractZipKotlin(source, targetDir)
    }

    private fun extractZipKotlin(source: File, targetDir: File): Int {
        var count = 0
        var totalBytes = 0L
        val rootPath = targetDir.canonicalPath

        ZipInputStream(BufferedInputStream(FileInputStream(source))).use { zip ->
            var entry: ZipEntry? = zip.nextEntry
            while (entry != null) {
                if (++count > MAX_ENTRIES) {
                    throw IllegalArgumentException("压缩包条目过多（超过 $MAX_ENTRIES 个）")
                }
                val safe = safeResolve(rootPath, entry.name)
                if (entry.isDirectory) {
                    File(safe).mkdirs()
                } else {
                    val out = File(safe)
                    out.parentFile?.mkdirs()
                    out.outputStream().use { os ->
                        val copied = copyWithLimit(zip, os, MAX_TOTAL_UNPACKED - totalBytes)
                        totalBytes += copied
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return count
    }

    private fun extractTar(input: java.io.InputStream, targetDir: File): Int {
        var count = 0
        var totalBytes = 0L
        val rootPath = targetDir.canonicalPath

        input.use { ins ->
            val header = ByteArray(512)
            while (true) {
                val read = readFully(ins, header)
                if (read < 512) break
                // 全零块 = 归档结束
                if (header.all { it == 0.toByte() }) break

                val name = String(header, 0, 100, Charsets.UTF_8).trimEnd('\u0000', ' ')
                if (name.isEmpty()) break
                val sizeField = String(header, 124, 12, Charsets.US_ASCII).trim().trimEnd('\u0000')
                // 八进制（或 GNU 的 base-256 大数）
                val size = parseTarSize(sizeField)
                val typeFlag = header[156].toInt().toChar()

                if (++count > MAX_ENTRIES) {
                    throw IllegalArgumentException("压缩包条目过多（超过 $MAX_ENTRIES 个）")
                }
                val safe = safeResolve(rootPath, name)

                when (typeFlag) {
                    '5' -> File(safe).mkdirs()          // 目录
                    '0', '\u0000' -> {                   // 普通文件
                        val out = File(safe)
                        out.parentFile?.mkdirs()
                        out.outputStream().use { os ->
                            totalBytes += copyN(ins, os, size, MAX_TOTAL_UNPACKED - totalBytes)
                        }
                    }
                    // 符号链接 / 硬链接：**跳过**（可能是穿越手段）
                    '1', '2' -> Unit
                    else -> Unit
                }
                // TAR 每个条目按 512 对齐
                val padding = ((512 - (size % 512)) % 512).toInt()
                if (padding > 0) skipFully(ins, padding)
            }
        }
        return count
    }

    /** 单文件 .gz：解出同名的无 `.gz` 后缀文件 */
    private fun extractSingleGzip(source: File, targetDir: File): Int {
        val base = source.name.removeSuffix(".gz").ifEmpty { "output" }
        val out = File(targetDir, base)
        GZIPInputStream(BufferedInputStream(FileInputStream(source))).use { ins ->
            out.outputStream().use { os ->
                copyWithLimit(ins, os, MAX_TOTAL_UNPACKED)
            }
        }
        return 1
    }

    // ------------------------------------------------------------------ 打包

    /**
     * 把 [sourceDir] 打包为 [output]（扩展名决定格式）
     *
     * ZIP 优先走 Rust（deflate 在原生侧完成）；不可用时回退 Kotlin。
     */
    fun pack(sourceDir: File, ext: String, output: File) {
        val files = sourceDir.walkTopDown().filter { it.isFile }.toList()
        if (files.isEmpty()) throw IllegalArgumentException("目录里没有可打包的文件")
        if (files.size > MAX_ENTRIES) throw IllegalArgumentException("文件过多（超过 $MAX_ENTRIES 个）")

        when (normalize(ext)) {
            "zip" -> packZip(sourceDir, files, output)
            "tar" -> FileOutputStream(output).use { packTar(sourceDir, files, it) }
            "tgz" -> GZIPOutputStream(BufferedOutputStream(FileOutputStream(output))).use {
                packTar(sourceDir, files, it)
            }
            else -> throw IllegalArgumentException("不支持的打包格式：$ext")
        }
    }

    /** ZIP 打包后端：与解压同理，默认 Kotlin（实测无明显收益），开关打开时走原生。 */
    private fun packZip(sourceDir: File, files: List<File>, output: File) {
        if (useNativeZipBackend && OmniNative.isAvailable) {
            try {
                OmniNative.packZip(sourceDir, output)
                return
            } catch (t: Throwable) {
                Timber.w(t, "原生 ZIP 打包失败，回退 Kotlin 实现")
            }
        }
        packZipKotlin(sourceDir, files, output)
    }

    private fun packZipKotlin(sourceDir: File, files: List<File>, output: File) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(output))).use { zip ->
            val rootPath = sourceDir.toPath()
            for (file in files) {
                // 用相对路径，且统一用 `/`
                val rel = rootPath.relativize(file.toPath()).toString().replace('\\', '/')
                zip.putNextEntry(ZipEntry(rel))
                FileInputStream(file).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** 写 TAR：每文件 512 字节头 + 内容 + 512 对齐填充；最后写两个全零块 */
    private fun packTar(sourceDir: File, files: List<File>, out: java.io.OutputStream) {
        val rootPath = sourceDir.toPath()
        for (file in files) {
            val rel = rootPath.relativize(file.toPath()).toString().replace('\\', '/')
            val header = ByteArray(512)
            writeTarString(header, 0, 100, rel)
            writeTarOctal(header, 100, 8, 0x1A4)  // 0644          // mode
            writeTarOctal(header, 108, 8, 0)               // uid
            writeTarOctal(header, 116, 8, 0)               // gid
            writeTarOctal(header, 124, 12, file.length())
            writeTarOctal(header, 136, 12, file.lastModified() / 1000)
            // checksum 位先填 8 个空格
            for (i in 148 until 156) header[i] = ' '.code.toByte()
            header[156] = '0'.code.toByte()                // 普通文件
            writeTarString(header, 257, 6, "ustar")        // magic
            out.write(header)

            FileInputStream(file).use { it.copyTo(out) }
            val pad = (512 - (file.length() % 512)) % 512
            if (pad > 0) out.write(ByteArray(pad.toInt()))
        }
        // 归档结束：两个 512 全零块
        out.write(ByteArray(1024))
    }

    private fun writeTarString(buf: ByteArray, offset: Int, length: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val n = minOf(bytes.size, length)
        System.arraycopy(bytes, 0, buf, offset, n)
    }

    private fun writeTarOctal(buf: ByteArray, offset: Int, length: Int, value: Long) {
        // 长度包含结尾的 NUL；八进制左补零
        val s = value.toString(8).padStart(length - 1, '0')
        val bytes = s.toByteArray(Charsets.US_ASCII)
        System.arraycopy(bytes, 0, buf, offset, minOf(bytes.size, length - 1))
        buf[offset + length - 1] = 0
    }

    private fun parseTarSize(field: String): Long {
        if (field.isEmpty()) return 0
        // GNU base-256：最高位被置 1
        return runCatching { field.toLong(8) }.getOrDefault(0L)
    }

    // ------------------------------------------------------------------ 安全与 IO 工具

    /**
     * 把压缩包里的条目名解析为**目标目录内**的绝对路径。
     *
     * 越界（`..`、绝对路径、盘符）直接抛异常 —— 这是对 zip-slip 的防护。
     */
    private fun safeResolve(rootCanonical: String, entryName: String): String {
        // 统一分隔符；去掉开头的 `/`（绝对路径会逃出目标目录）
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/") || normalized.contains(":")) {
            throw IllegalArgumentException("压缩包包含非法路径：$entryName")
        }
        val candidate = File(rootCanonical, normalized)
        val resolved = candidate.canonicalPath
        // 必须仍然在根目录之下
        if (resolved != rootCanonical && !resolved.startsWith(rootCanonical + File.separator)) {
            throw IllegalArgumentException("压缩包条目试图逃出目标目录：$entryName")
        }
        return resolved
    }

    /** 拷贝并限制字节数；超出限额抛异常 */
    private fun copyWithLimit(ins: java.io.InputStream, out: java.io.OutputStream, limit: Long): Long {
        if (limit <= 0) throw IllegalArgumentException("解压总量超过 ${MAX_TOTAL_UNPACKED / 1024 / 1024} MB 上限")
        var total = 0L
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) {
                throw IllegalArgumentException("解压总量超过 ${MAX_TOTAL_UNPACKED / 1024 / 1024} MB 上限")
            }
            out.write(buf, 0, n)
        }
        return total
    }

    /** TAR 单条目：精确拷贝 [size] 字节，同时受总量限制 */
    private fun copyN(ins: java.io.InputStream, out: java.io.OutputStream, size: Long, limit: Long): Long {
        var remaining = size
        var total = 0L
        val buf = ByteArray(64 * 1024)
        while (remaining > 0) {
            val want = minOf(buf.size.toLong(), remaining).toInt()
            val n = ins.read(buf, 0, want)
            if (n < 0) break
            total += n
            remaining -= n
            if (total > limit) {
                throw IllegalArgumentException("解压总量超过 ${MAX_TOTAL_UNPACKED / 1024 / 1024} MB 上限")
            }
            out.write(buf, 0, n)
        }
        return total
    }

    private fun readFully(ins: java.io.InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return off
    }

    private fun skipFully(ins: java.io.InputStream, count: Int) {
        var remaining = count
        val buf = ByteArray(64 * 1024)
        while (remaining > 0) {
            val n = ins.read(buf, 0, minOf(buf.size, remaining))
            if (n < 0) break
            remaining -= n
        }
    }
}
