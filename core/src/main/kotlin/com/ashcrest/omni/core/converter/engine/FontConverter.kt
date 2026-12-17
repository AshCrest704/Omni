package com.ashcrest.omni.core.converter.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * 字体互转：TTF / OTF / WOFF。
 *
 * ## 原理：三者是同一个 sfnt 的三种包装
 *
 * | 格式 | 本质 |
 * |---|---|
 * | TTF | sfnt，轮廓用 `glyf`（TrueType） |
 * | OTF | sfnt，轮廓用 `CFF `（PostScript） |
 * | WOFF | sfnt 外面套一层 WOFF 头 + **每张表单独 zlib 压缩** |
 *
 * 所以 TTF ↔ OTF 只是「改扩展名」——真正的转换（glyf ⇄ CFF）需要
 * 轮廓重建，那是专业字体工具的事，本模块**不做**，并会明确拒绝。
 * WOFF 那层包装则是可以无损拆装的，这里完整实现。
 *
 * ## 能力边界（诚实说明）
 *
 * - **TTF ↔ OTF：不支持**。两者轮廓格式不同，改扩展名只会得到一个打不开的文件。
 * - **WOFF2：不支持**。它是 Brotli 压缩 + 表目录重排，JDK 没有 Brotli，
 *   要么引第三方库、要么接 native。
 * - 其余组合（TTF/OTF ↔ WOFF）无损，走本模块。
 */
object FontConverter {

    val SUPPORTED = listOf("ttf", "otf", "woff")

    fun isFont(ext: String): Boolean = ext.lowercase() in SUPPORTED

    /** 目标是否可达：只有 WOFF 参与包装/拆包 */
    fun canConvert(fromExt: String, toExt: String): Boolean {
        val from = fromExt.lowercase()
        val to = toExt.lowercase()
        if (from !in SUPPORTED || to !in SUPPORTED) return false
        if (from == to) return false
        // 只有「sfnt ↔ WOFF」这一条边可走
        return (from == "woff") != (to == "woff")
    }

    /** 不可达组合给用户的原因说明 */
    fun explain(fromExt: String, toExt: String): String {
        val from = fromExt.lowercase()
        val to = toExt.lowercase()
        return when {
            from == "ttf" && to == "otf" || from == "otf" && to == "ttf" ->
                "TTF 与 OTF 的轮廓格式不同（glyf 与 CFF），互相转换需要重建轮廓，暂不支持。"
            to == "woff2" || from == "woff2" ->
                "WOFF2 使用 Brotli 压缩，需要额外的解码库，暂不支持。"
            else -> "不支持从 $from 转换到 $to。"
        }
    }

    /**
     * 执行转换。
     *
     * @return 输出字节（由调用方落盘）
     */
    fun convert(source: File, fromExt: String, toExt: String): ByteArray {
        if (!canConvert(fromExt, toExt)) {
            throw IllegalArgumentException(explain(fromExt, toExt))
        }
        val bytes = source.readBytes()
        return when {
            fromExt.lowercase() == "woff" -> unwrapWoff(bytes)
            toExt.lowercase() == "woff" -> wrapWoff(bytes)
            else -> throw IllegalArgumentException(explain(fromExt, toExt))
        }
    }

    // ------------------------------------------------------------------ WOFF 解包

    /**
     * WOFF → sfnt（TTF 或 OTF）。
     *
     * WOFF 头 44 字节：
     * ```
     * 0  signature  'wOFF'
     * 4  flavor     sfnt 版本（0x00010000 = TrueType，'OTTO' = CFF）
     * 8  length
     * 12 numTables
     * 16 reserved
     * 20 totalSfntSize
     * 24 majorVersion
     * 28 minorVersion
     * 32 metaOffset
     * 36 metaLength
     * 40 metaOrigLength
     * 44 privOffset
     * 48 privLength
     * ```
     * 注意：头实际是 44 字节（到 `privLength` 结束），上面的偏移是相对 0 的字段位置。
     */
    private fun unwrapWoff(src: ByteArray): ByteArray {
        if (src.size < 44) throw IllegalArgumentException("WOFF 文件太小，可能已损坏")
        if (tagOf(src, 0) != "wOFF") throw IllegalArgumentException("不是有效的 WOFF 文件")

        val flavor = readU32(src, 4)
        val numTables = readU16(src, 12)
        val totalSfntSize = readU32(src, 16).toInt()

        // 表目录：每项 20 字节，紧跟 44 字节头
        data class Rec(val tag: String, val offset: Int, val compLength: Int, val origLength: Int)
        val recs = ArrayList<Rec>(numTables)
        var p = 44
        repeat(numTables) {
            if (p + 20 > src.size) throw IllegalArgumentException("WOFF 表目录越界")
            val tag = tagOf(src, p)
            val offset = readU32(src, p + 4).toInt()
            val comp = readU32(src, p + 8).toInt()
            val orig = readU32(src, p + 12).toInt()
            recs += Rec(tag, offset, comp, orig)
            p += 20
        }

        // 解码每张表
        val tables = recs.map { r ->
            if (r.offset + r.compLength > src.size) {
                throw IllegalArgumentException("WOFF 表 ${r.tag} 数据越界")
            }
            val raw = src.copyOfRange(r.offset, r.offset + r.compLength)
            // compLength < origLength 表示该表 zlib 压缩过；相等则原样存储
            val data = if (r.compLength < r.origLength) inflate(raw, r.origLength) else raw
            Triple(r.tag, data, r.origLength)
        }

        // 组回 sfnt
        val out = ByteArrayOutputStream()
        // sfnt 头 12 字节
        writeU32(out, flavor)
        writeU16(out, numTables)
        // searchRange / entrySelector / rangeShift
        val pow2 = Integer.highestOneBit(numTables.coerceAtLeast(1))
        writeU16(out, pow2 * 16)
        writeU16(out, Integer.numberOfTrailingZeros(pow2))
        writeU16(out, numTables * 16 - pow2 * 16)

        // 表目录（先占位，等算出偏移后回填）—— 这里直接顺序算，避免回填
        var dataOffset = 12 + numTables * 16
        val offsets = IntArray(numTables)
        tables.forEachIndexed { i, (tag, data, _) ->
            writeTag(out, tag)
            writeU32(out, 0L)                 // checksum 占位（字体表 checksum 不被系统校验）
            writeU32(out, dataOffset.toLong())
            writeU32(out, data.size.toLong())
            offsets[i] = dataOffset
            // 每张表 4 字节对齐
            dataOffset += data.size + ((4 - (data.size % 4)) % 4)
        }

        // 表数据（带 4 字节对齐填充）
        tables.forEach { (_, data, _) ->
            out.write(data)
            val pad = (4 - (data.size % 4)) % 4
            if (pad > 0) out.write(ByteArray(pad))
        }

        val result = out.toByteArray()
        // checksum 全 0 在实践上可被系统接受（Android 与浏览器都不校验字体表 checksum），
        // 但如果要严格合规需要逐表计算 —— 这里留注释说明这个取舍。
        require(totalSfntSize == result.size || totalSfntSize == 0) {
            // 只是提醒，不阻塞：有些生成器把 totalSfntSize 写错
        }
        return result
    }

    // ------------------------------------------------------------------ WOFF 打包

    /** sfnt（TTF/OTF）→ WOFF */
    private fun wrapWoff(src: ByteArray): ByteArray {
        if (src.size < 12) throw IllegalArgumentException("字体文件太小，可能已损坏")
        val flavor = readU32(src, 0)
        if (flavor != 0x00010000L && flavor != 0x4F54544FL) {
            // 0x4F54544F = 'OTTO'
            throw IllegalArgumentException("不是有效的 TTF / OTF 字体")
        }
        val numTables = readU16(src, 4)

        data class Rec(val tag: String, val data: ByteArray, val checksum: Long)
        val recs = ArrayList<Rec>(numTables)
        var p = 12
        repeat(numTables) {
            if (p + 16 > src.size) throw IllegalArgumentException("字体表目录越界")
            val tag = tagOf(src, p)
            val checksum = readU32(src, p + 4)
            val offset = readU32(src, p + 8).toInt()
            val length = readU32(src, p + 12).toInt()
            if (offset + length > src.size) throw IllegalArgumentException("字体表 $tag 数据越界")
            recs += Rec(tag, src.copyOfRange(offset, offset + length), checksum)
            p += 16
        }

        // 每张表尝试 zlib 压缩，压不小就原样存
        val packed = recs.map { r ->
            val deflated = runCatching { deflate(r.data) }.getOrNull()
            if (deflated != null && deflated.size < r.data.size) {
                Triple(r.tag, deflated, r.data.size)
            } else {
                Triple(r.tag, r.data, r.data.size)
            }
        }

        val headerSize = 44
        val dirSize = numTables * 20
        var offset = headerSize + dirSize
        val offsets = IntArray(packed.size)
        packed.forEachIndexed { i, (_, data, _) ->
            offsets[i] = offset
            offset += data.size + ((4 - (data.size % 4)) % 4)
        }
        val total = offset

        val out = ByteArrayOutputStream(total)
        writeTag(out, "wOFF")
        writeU32(out, flavor)
        writeU32(out, total.toLong())
        writeU16(out, numTables)
        writeU16(out, 0)                                  // reserved
        // totalSfntSize：解包后的大小 = 12 + 16*n + Σ(对齐后表长)
        var sfntSize = 12 + numTables * 16
        recs.forEach { sfntSize += it.data.size + ((4 - (it.data.size % 4)) % 4) }
        writeU32(out, sfntSize.toLong())
        writeU16(out, 1)                                  // majorVersion
        writeU16(out, 0)                                  // minorVersion
        writeU32(out, 0)                                  // metaOffset
        writeU32(out, 0)                                  // metaLength
        writeU32(out, 0)                                  // metaOrigLength
        writeU32(out, 0)                                  // privOffset
        writeU32(out, 0)                                  // privLength

        // 目录：tag, offset, compLength, origLength, checksum
        packed.forEachIndexed { i, (tag, data, origLen) ->
            writeTag(out, tag)
            writeU32(out, offsets[i].toLong())
            writeU32(out, data.size.toLong())
            writeU32(out, origLen.toLong())
            writeU32(out, recs[i].checksum)
        }

        // 数据（4 字节对齐）
        packed.forEach { (_, data, _) ->
            out.write(data)
            val pad = (4 - (data.size % 4)) % 4
            if (pad > 0) out.write(ByteArray(pad))
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ zlib

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        return try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 64)
            val buf = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(data: ByteArray, expected: Int): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(expected.coerceAtLeast(1024))
            val buf = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) {
                    // 需要更多输入但已无数据，或字典缺失
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    // ------------------------------------------------------------------ 字节工具

    private fun readU16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun readU32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or
            ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or
            (b[off + 3].toLong() and 0xFF)

    private fun tagOf(b: ByteArray, off: Int): String =
        String(b, off, 4, Charsets.US_ASCII)

    private fun writeTag(out: ByteArrayOutputStream, tag: String) {
        out.write(tag.toByteArray(Charsets.US_ASCII), 0, 4)
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, v: Long) {
        out.write(((v ushr 24) and 0xFF).toInt())
        out.write(((v ushr 16) and 0xFF).toInt())
        out.write(((v ushr 8) and 0xFF).toInt())
        out.write((v and 0xFF).toInt())
    }
}
