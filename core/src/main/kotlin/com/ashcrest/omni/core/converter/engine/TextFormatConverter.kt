package com.ashcrest.omni.core.converter.engine

import android.content.Context
import androidx.core.net.toUri
import com.ashcrest.omni.core.common.result.ignoreFailure
import com.ashcrest.omni.core.converter.ConvertProgress
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.Engine
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.IConverter
import com.ashcrest.omni.core.converter.TargetFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「文本类」转换器：数据、字幕、字体三种纯 Kotlin 引擎的共用实现。
 *
 * ## 为什么合成一个类
 *
 * 这三种转换的共同点：读文件 → 纯计算 → 写文件，**不碰媒体管线**。
 * 差异只在「调用哪个 `*Converter` 对象」。拆成三个类会重复同一套
 * 落盘/进度/异常包装逻辑四遍，所以统一在这里按 `target.engine` 分发。
 *
 * 压缩包例外 —— 它要解出**多个文件**并写进一个目录，落盘方式不同，
 * 因此单独由 [ArchiveConverterEngine] 处理。
 */
@Singleton
class TextFormatConverter @Inject constructor(
    @ApplicationContext private val context: Context,
) : IConverter {

    override fun supports(source: FormatKind, target: TargetFormat): Boolean =
        when (target.engine) {
            Engine.DATA -> source == FormatKind.DATA
            Engine.SUBTITLE -> source == FormatKind.SUBTITLE
            Engine.FONT -> {
                // 字体的可达性取决于具体格式组合（TTF↔OTF 不可达），
                // 这里只按大类放行，真正的校验在 convert 里给出明确原因
                source == FormatKind.FONT
            }
            else -> false
        }

    override suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done = withContext(Dispatchers.IO) {
        onProgress(ConvertProgress.Running(0.1f, "读取源文件"))

        val srcExt = request.sourceName.substringAfterLast('.', "").lowercase()
        val toExt = request.target.extension
        val srcFile = copyToCache(request.sourceUri)
        val outputName = buildOutputName(request)
        val tempOut = File(context.cacheDir, "conv-${System.nanoTime()}.$toExt")

        try {
            onProgress(ConvertProgress.Running(0.4f, stageLabel(request.target)))

            when (request.target.engine) {
                Engine.DATA -> {
                    // 有原生流式管道时走它（JSONL↔JSON），否则内部回退全量实现。
                    DataConverter.convertTo(srcFile, srcExt, toExt, tempOut)
                }
                Engine.SUBTITLE -> {
                    val text = SubtitleConverter.convert(srcFile, srcExt, toExt)
                    tempOut.writeText(text, Charsets.UTF_8)
                }
                Engine.FONT -> {
                    // 可达性校验在这里做，能给出「为什么不支持」而非泛泛的失败
                    if (!FontConverter.canConvert(srcExt, toExt)) {
                        throw IOException(FontConverter.explain(srcExt, toExt))
                    }
                    tempOut.writeBytes(FontConverter.convert(srcFile, srcExt, toExt))
                }
                else -> throw IOException("不支持的文本类转换：${request.target.label}")
            }

            if (!tempOut.exists() || tempOut.length() == 0L) {
                throw IOException("转换结果为空，请确认源文件格式正确")
            }

            onProgress(ConvertProgress.Running(0.9f, "写入文件"))
            val uri = StorageWriter.writeFile(
                context = context,
                treeUri = request.outputTreeUri,
                temp = tempOut,
                displayName = outputName,
                mimeType = request.target.mimeType,
            )
            onProgress(ConvertProgress.Running(1f, "完成"))
            ConvertProgress.Done(uri.toString(), outputName)
        } finally {
            ignoreFailure { srcFile.delete() }
            ignoreFailure { tempOut.delete() }
        }
    }

    /** SAF uri → 缓存文件（各转换器只接受 File） */
    private fun copyToCache(uriString: String): File {
        val uri = uriString.toUri()
        val file = File(context.cacheDir, "src-${System.nanoTime()}")
        try {
            context.contentResolver.openInputStream(uri)?.use { ins ->
                file.outputStream().use { ins.copyTo(it) }
            } ?: throw IOException("无法读取源文件")
        } catch (t: Throwable) {
            // 复制失败（读权限失效/中断/磁盘满）时不留半成品缓存；此前这个函数在
            // 外层 try 之前调用，失败后文件会一直留在 cacheDir
            runCatching { file.delete() }
            throw t
        }
        return file
    }

    private fun stageLabel(target: TargetFormat): String = when (target.engine) {
        Engine.DATA -> "转换数据格式"
        Engine.SUBTITLE -> "转换字幕"
        Engine.FONT -> "转换字体"
        else -> "转换中"
    }

    private fun buildOutputName(request: ConvertRequest): String {
        val base = request.sourceName.substringBeforeLast('.', request.sourceName)
        return "$base.${request.target.extension}"
    }
}
