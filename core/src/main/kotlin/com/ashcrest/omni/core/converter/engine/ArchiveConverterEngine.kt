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
 * 压缩包「重打包」转换器。
 *
 * ## 为什么是「重打包」而不是「解压到目录」
 *
 * 项目的产物写出统一走 `StorageWriter`，它只写**单个文件**到
 * MediaStore / SAF tree —— 没有创建目录的能力，也不该为了解压
 * 去申请一棵树的写权限。
 *
 * 所以这里的语义是：**源压缩包 → 解到临时目录 → 按目标格式重新打包**。
 * - ZIP → TAR、TAR → TGZ、TGZ → ZIP 等互转，内容与目录结构保持不变；
 * - 产物仍是单个文件，落盘路径与其它转换完全一致；
 * - 想真正「取出里面的文件」，用户可以把产物再交给系统文件管理器解压。
 *
 * 这比「解出一堆文件到 Download」更可控 —— 后者在 Android 10+ 上
 * 需要逐文件插入 MediaStore，且用户很难知道文件散落到哪。
 *
 * ## 安全
 *
 * 解包阶段复用 `ArchiveConverter` 的防护：路径穿越（zip-slip）拒绝、
 * 解压总量与条目数上限。这些在解到临时目录时同样必要 ——
 * 临时目录也是应用私有空间，被写进奇怪路径同样危险。
 */
@Singleton
class ArchiveConverterEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) : IConverter {

    override fun supports(source: FormatKind, target: TargetFormat): Boolean =
        target.engine == Engine.ARCHIVE && source == FormatKind.ARCHIVE

    override suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done = withContext(Dispatchers.IO) {
        onProgress(ConvertProgress.Running(0.05f, "读取压缩包"))

        val srcExt = request.sourceName.substringAfterLast('.', "").lowercase()
        val toExt = request.target.extension
        // 源与目标同格式没有意义（Zip→Zip），提前拒绝并说明
        if (ArchiveConverter.normalize(srcExt) == ArchiveConverter.normalize(toExt)) {
            throw IOException("源文件已经是 ${toExt.uppercase()} 格式，无需重复压缩")
        }

        val srcFile = copyToCache(request.sourceUri)
        // 临时解包目录：应用 cache 下，随转换结束删除
        val workDir = File(context.cacheDir, "arc-${System.nanoTime()}")
        val tempOut = File(context.cacheDir, "arc-out-${System.nanoTime()}.$toExt")

        try {
            onProgress(ConvertProgress.Running(0.15f, "解压"))
            val count = runCatching {
                ArchiveConverter.extract(srcFile, srcExt, workDir)
            }.getOrElse { e ->
                throw IOException(e.message ?: "解压失败，文件可能已损坏")
            }
            if (count == 0) throw IOException("压缩包里没有文件")

            onProgress(ConvertProgress.Running(0.6f, "重新打包"))
            runCatching {
                ArchiveConverter.pack(workDir, toExt, tempOut)
            }.getOrElse { e ->
                throw IOException(e.message ?: "打包失败")
            }

            if (!tempOut.exists() || tempOut.length() == 0L) {
                throw IOException("打包结果为空，请重试")
            }

            onProgress(ConvertProgress.Running(0.9f, "写入文件"))
            val outputName = buildOutputName(request)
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
            // 递归清理临时解包目录
            ignoreFailure { workDir.deleteRecursively() }
        }
    }

    private fun copyToCache(uriString: String): File {
        val uri = uriString.toUri()
        val file = File(context.cacheDir, "arc-src-${System.nanoTime()}")
        try {
            context.contentResolver.openInputStream(uri)?.use { ins ->
                file.outputStream().use { ins.copyTo(it) }
            } ?: throw IOException("无法读取压缩包")
        } catch (t: Throwable) {
            // 复制失败时清掉半成品，避免 cacheDir 残留 arc-src-*
            runCatching { file.delete() }
            throw t
        }
        return file
    }

    private fun buildOutputName(request: ConvertRequest): String {
        val base = request.sourceName
            .substringBeforeLast(".tar.gz")
            .substringBeforeLast('.')
        return "$base.${request.target.extension}"
    }
}
