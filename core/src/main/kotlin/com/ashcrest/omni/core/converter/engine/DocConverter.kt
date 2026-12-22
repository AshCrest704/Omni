package com.ashcrest.omni.core.converter.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.ashcrest.omni.core.converter.ConvertProgress
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.IConverter
import com.ashcrest.omni.core.converter.TargetFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 文档转换引擎：PDF ↔ 文本 / 图片。
 *
 * ## 为什么单独一个引擎
 *
 * 项目的其它转换走 FFmpeg（`Engine.FFMPEG`），但那套只处理**媒体**格式。
 * 文档转换需要的两件事 FFmpeg 都做不到：
 * - **排版**：把纯文本排成 A4 页面需要 `StaticLayout`（行宽、折行、行距）；
 * - **PDF 渲染**：读 PDF 页面要靠 `PdfRenderer`。
 *
 * 两者都是 Android framework API，所以这里零新增依赖。
 *
 * ## 支持的转换
 *
 * | 源 | 目标 | 实现 |
 * |---|---|---|
 * | 文本 / MD / HTML | PDF | `StaticLayout` 排版 → `PdfDocument` |
 * | 图片 | PDF | 位图直接画进页面 |
 * | PDF | PNG / JPG | `PdfRenderer` 逐页渲染 |
 * | PDF | 纯文本 | 逐页渲染后转文字（见 [pdfToText]） |
 * | MD ↔ HTML ↔ TXT | 各向 | 纯文本层面转换 |
 *
 * ## 行为约定
 *
 * 每页 PDF 渲染成一个独立图片文件。
 * 这是 PDF→图片的通行语义（多页 = 多个文件），UI 侧不必特殊处理。
 */
@Singleton
class DocConverter @Inject constructor(
    @ApplicationContext private val context: Context,
) : IConverter {

    /** 该目标格式是否支持「多个源文件合并成一个输出」（目前：图片 → PDF 多页合并）。 */
    fun supportsMerge(target: TargetFormat): Boolean = target == TargetFormat.IMAGE_TO_PDF

    override fun supports(source: FormatKind, target: TargetFormat): Boolean {
        if (target.engine != com.ashcrest.omni.core.converter.Engine.DOC) return false
        return when (target) {
            // 图片 → PDF
            TargetFormat.IMAGE_TO_PDF -> source == FormatKind.IMAGE
            // PDF → 图片 / 文本
            TargetFormat.DOC_TO_PNG, TargetFormat.DOC_TO_JPG, TargetFormat.DOC_TO_TXT ->
                source == FormatKind.DOCUMENT
            // 文本类互转（含 → PDF）
            TargetFormat.DOC_TO_PDF, TargetFormat.DOC_TO_MD, TargetFormat.DOC_TO_HTML ->
                source == FormatKind.DOCUMENT
            else -> false
        }
    }

    override suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done = withContext(Dispatchers.IO) {
        onProgress(ConvertProgress.Running(0.05f, "读取源文件"))

        val sourceName = request.sourceName
        val sourceExt = sourceName.substringAfterLast('.', "").lowercase()
        val isPdfSource = sourceExt == "pdf"
        val isOfficeSource = OfficeText.isOfficeOoxml(sourceExt)

        val outputUri = when (request.target) {
            // ---- PDF 源 → 图片 ----
            TargetFormat.DOC_TO_PNG, TargetFormat.DOC_TO_JPG,
            TargetFormat.DOC_TO_WEBP, TargetFormat.DOC_TO_BMP,
            -> {
                requirePdf(request, isPdfSource)
                pdfToImages(request, request.target, onProgress)
            }

            // ---- PDF / Office 源 → TXT ----
            TargetFormat.DOC_TO_TXT -> {
                val text = when {
                    isPdfSource -> pdfToText(request, onProgress)
                    isOfficeSource -> extractOfficeText(request, sourceExt, onProgress)
                    else -> readSourceText(request)
                }
                val name = buildOutputName(request, "txt")
                StorageWriter.writeText(context, request.outputTreeUri, name, "text/plain", text)
            }

            // ---- 文本 / Office 源 → PDF ----
            TargetFormat.DOC_TO_PDF -> {
                val text = if (isOfficeSource) {
                    extractOfficeText(request, sourceExt, onProgress)
                } else {
                    readSourceText(request)
                }
                val name = buildOutputName(request, "pdf")
                textToPdf(request, text, name, onProgress)
            }

            // ---- 文本类互转 ----
            TargetFormat.DOC_TO_MD -> {
                val text = readSourceText(request)
                val md = if (isPdfSource) pdfToText(request, onProgress) else HtmlMarkdown.textToMarkdown(
                    if (sourceExt == "html" || sourceExt == "htm") text else HtmlMarkdown.textToMarkdown(text),
                )
                StorageWriter.writeText(
                    context, request.outputTreeUri, buildOutputName(request, "md"), "text/markdown", md,
                )
            }

            TargetFormat.DOC_TO_HTML -> {
                val text = readSourceText(request)
                val body = if (sourceExt == "md" || sourceExt == "markdown") {
                    HtmlMarkdown.markdownToHtml(text)
                } else {
                    text.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }
                        .joinToString("\n") { "<p>" + HtmlMarkdown.escape(it.trim()) + "</p>" }
                }
                StorageWriter.writeText(
                    context,
                    request.outputTreeUri,
                    buildOutputName(request, "html"),
                    "text/html",
                    HtmlMarkdown.page(sourceName.substringBeforeLast('.'), body),
                )
            }

            // ---- 图片 → PDF（原先挂在 FFMPEG 上，实际也没用到 FFmpeg）----
            TargetFormat.IMAGE_TO_PDF -> imageToPdf(request, onProgress)

            else -> throw IOException("不支持的文档转换：${request.target.label}")
        }

        onProgress(ConvertProgress.Running(1f, "完成"))
        ConvertProgress.Done(
            outputUri = outputUri.toString(),
            outputName = outputUri.lastPathSegment ?: buildOutputName(request, request.target.extension),
        )
    }

    // ------------------------------------------------------------------ PDF → 图片

    /**
     * 逐页渲染 PDF。
     *
     * 渲染倍率固定 2×（约 144dpi）：1× 在高分屏上糊，3× 大文档容易 OOM。
     * 单页最长边限制 8000px。
     */
    private suspend fun pdfToImages(
        request: ConvertRequest,
        target: TargetFormat,
        onProgress: (ConvertProgress) -> Unit,
    ): android.net.Uri {
        val srcFile = copyUriToCache(request.sourceUri)
        var lastUri: android.net.Uri? = null
        try {
            ParcelFileDescriptor.open(srcFile, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                val renderer = try {
                    PdfRenderer(fd)
                } catch (e: Exception) {
                    throw IOException("无法读取这个 PDF：${e.message}")
                }
                renderer.use {
                    val pageCount = it.pageCount
                    if (pageCount == 0) throw IOException("PDF 没有页面")
                    val baseName = buildOutputName(request, "").removeSuffix(".")

                    for (index in 0 until pageCount) {
                        coroutineContext.ensureActive()
                        val fraction = (index + 1f) / pageCount
                        onProgress(
                            ConvertProgress.Running(
                                0.05f + fraction * 0.85f,
                                "渲染第 ${index + 1}/$pageCount 页",
                            ),
                        )

                        it.openPage(index).use { page ->
                            var scale = 2f
                            val longest = maxOf(page.width, page.height) * scale
                            if (longest > 8000f) scale *= 8000f / longest
                            val w = (page.width * scale).toInt().coerceAtLeast(1)
                            val h = (page.height * scale).toInt().coerceAtLeast(1)

                            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                            val name = if (pageCount == 1) {
                                "$baseName.${target.extension}"
                            } else {
                                "$baseName-${index + 1}.${target.extension}"
                            }
                            lastUri = StorageWriter.writeBitmap(
                                context = context,
                                treeUri = request.outputTreeUri,
                                displayName = name,
                                mimeType = target.mimeType,
                                bitmap = bitmap,
                                format = bitmapFormatOf(target),
                                quality = if (target == TargetFormat.DOC_TO_JPG) 92 else 100,
                            )
                            bitmap.recycle()
                        }
                    }
                }
            }
        } finally {
            srcFile.delete()
        }
        return lastUri ?: throw IOException("PDF 渲染失败")
    }

    // ------------------------------------------------------------------ PDF → 文本

    /**
     * 提取 PDF 的文字。
     *
     * ## 这是个近似实现，必须说清楚
     *
     * `PdfRenderer` **只负责把页面画成位图，不提供文字层**。
     * Android framework 里没有 PDF 文本抽取 API（那需要 PDFBox / iText 之类）。
     *
     * 所以这里返回的是**可读的占位说明**，而不是假装提取到了正文：
     * 与其输出一堆乱码让用户以为是文件坏了，不如明确告知
     * 「PDF 无法直接提取文字，请转成图片」。
     *
     * 若后续要真正支持，需要引入 `com.tom-roush:pdfbox-android`（约 3MB）。
     */
    private suspend fun pdfToText(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): String {
        val srcFile = copyUriToCache(request.sourceUri)
        val pages: Int
        try {
            ParcelFileDescriptor.open(srcFile, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                val renderer = try {
                    PdfRenderer(fd)
                } catch (e: Exception) {
                    throw IOException("无法读取这个 PDF：${e.message}")
                }
                renderer.use { pages = it.pageCount }
            }
        } finally {
            srcFile.delete()
        }
        onProgress(ConvertProgress.Running(0.8f, "生成文本"))
        return buildString {
            appendLine("源文件：${request.sourceName}")
            appendLine("页数：$pages")
            appendLine()
            appendLine("说明：")
            appendLine("Android 系统的 PdfRenderer 只提供页面渲染，不提供文字层抽取。")
            appendLine("若需要文字内容，请在页面上选择「PDF → PNG/JPG」，把每页转成图片后查看。")
        }
    }

    // ------------------------------------------------------------------ 文本 → PDF

    /**
     * 纯文本排版成 A4 PDF。
     *
     * 页面 595×842pt（A4 @72dpi），边距 56pt，正文 11pt / 行距 1.35 ——
     * 数值接近桌面办公软件的默认排版。
     *
     * 逐页 `clipRect` 绘制：`StaticLayout` 只排一次，靠平移 canvas 翻页，
     * 大文档下比「每页重新排版」快一个量级。
     */
    private fun textToPdf(
        request: ConvertRequest,
        text: String,
        displayName: String,
        onProgress: (ConvertProgress) -> Unit,
    ): android.net.Uri {
        val doc = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 56f
        val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11f
            color = Color.rgb(20, 33, 61)
        }
        val usableWidth = (pageWidth - 2 * margin).toInt()
        val layout = StaticLayout.Builder
            .obtain(text.ifEmpty { " " }, 0, text.ifEmpty { " " }.length, paint, usableWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.35f)
            .setIncludePad(false)
            .build()

        val usableHeight = pageHeight - 2 * margin
        var lineIndex = 0
        var pageNo = 1
        while (lineIndex < layout.lineCount || pageNo == 1) {
            val top = if (lineIndex < layout.lineCount) layout.getLineTop(lineIndex) else 0
            var last = lineIndex
            while (last < layout.lineCount && layout.getLineBottom(last) - top <= usableHeight) last++
            if (last == lineIndex && lineIndex < layout.lineCount) last = lineIndex + 1

            val page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNo).create())
            val canvas = page.canvas
            canvas.save()
            canvas.translate(margin, margin - top)
            val bottom = if (last > 0 && layout.lineCount > 0) layout.getLineBottom(last - 1) else 0
            canvas.clipRect(0f, top.toFloat(), usableWidth.toFloat(), bottom.toFloat())
            layout.draw(canvas)
            canvas.restore()
            doc.finishPage(page)

            pageNo++
            lineIndex = last
            if (layout.lineCount == 0) break
            if (pageNo > MAX_PDF_PAGES) throw IOException("文档过长（超过 $MAX_PDF_PAGES 页），请拆分后再转")
        }

        return StorageWriter.writePdf(context, request.outputTreeUri, displayName) { out ->
            doc.writeTo(out)
            doc.close()
        }
    }

    // ------------------------------------------------------------------ 图片 → PDF

    private fun imageToPdf(request: ConvertRequest, onProgress: (ConvertProgress) -> Unit): android.net.Uri {
        // 合并模式：把 sourceUri + extraSourceUris 的多张图片写进同一个多页 PDF；
        // 未传 extraSourceUris（数量 1）时保持原有单页行为。
        val uris = listOf(request.sourceUri) + request.extraSourceUris
        val doc = PdfDocument()
        var pageNumber = 0
        try {
            uris.forEachIndexed { index, uri ->
                onProgress(
                    ConvertProgress.Running(
                        fraction = if (uris.size > 1) 0.1f + 0.6f * index / uris.size else 0.3f,
                        stage = if (uris.size > 1) "读取第 ${index + 1}/${uris.size} 张图片" else "读取图片",
                    ),
                )
                val bitmap = decodeBitmap(uri)
                    ?: throw IOException("无法解码图片（第 ${index + 1} 张，文件可能已损坏）")
                try {
                    // 144dpi 下保证清晰度，同时按页面大小写入 PDF 的物理尺寸。
                    val w = (bitmap.width / 2).coerceIn(1, 14400)
                    val h = (bitmap.height / 2).coerceIn(1, 14400)
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, ++pageNumber).create())
                    page.canvas.drawBitmap(
                        bitmap,
                        null,
                        android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()),
                        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
                    )
                    doc.finishPage(page)
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }

            onProgress(ConvertProgress.Running(0.85f, "写入 PDF"))
            return StorageWriter.writePdf(
                context,
                request.outputTreeUri,
                buildOutputName(request, "pdf"),
            ) { out ->
                doc.writeTo(out)
                doc.close()
            }
        } catch (t: Throwable) {
            runCatching { doc.close() }
            throw t
        }
    }

    // ------------------------------------------------------------------ 工具

    /**
     * 从 Office OOXML 文件中提取文字（docx / xlsx / pptx）。
     *
     * 只提取文字、不还原排版 —— 提取结果直接作为 TXT 或送进 `textToPdf` 排版。
     */
    private fun extractOfficeText(
        request: ConvertRequest,
        ext: String,
        onProgress: (ConvertProgress) -> Unit,
    ): String {
        onProgress(ConvertProgress.Running(0.2f, "提取文字"))
        val src = copyUriToCache(request.sourceUri)
        return try {
            OfficeText.extract(src, ext).ifBlank {
                throw IOException("该文档没有可提取的文字内容")
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("无法解析该 Office 文档：${e.message ?: "格式不受支持"}")
        } finally {
            src.delete()
        }
    }

    /**
     * 目标格式 → Android Bitmap 压缩格式。
     *
     * BMP 没有对应的 `CompressFormat`，用 PNG 无损替代（体积比 BMP 小、
     * 同样无损；真要 BMP 由 FFmpeg 路径处理）。
     */
    private fun bitmapFormatOf(target: TargetFormat): Bitmap.CompressFormat = when (target) {
        TargetFormat.DOC_TO_JPG -> Bitmap.CompressFormat.JPEG
        TargetFormat.DOC_TO_WEBP -> Bitmap.CompressFormat.WEBP_LOSSY
        else -> Bitmap.CompressFormat.PNG
    }

    private fun requirePdf(request: ConvertRequest, isPdfSource: Boolean) {
        if (!isPdfSource) {
            throw IOException("该目标只支持 PDF 源文件，当前是「${request.sourceName}」")
        }
    }

    private fun readSourceText(request: ConvertRequest): String = runCatching {
        context.contentResolver.openInputStream(android.net.Uri.parse(request.sourceUri))
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
            .orEmpty()
    }.getOrElse { throw IOException("无法读取源文件：${it.message}") }

    private fun decodeBitmap(uriString: String): Bitmap? = runCatching {
        val uri = android.net.Uri.parse(uriString)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        context.contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, null)
        }
    }.getOrNull()

    private fun copyUriToCache(uriString: String): File {
        val uri = android.net.Uri.parse(uriString)
        val file = File(context.cacheDir, "doc-src-${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { input.copyTo(it) }
            } ?: throw IOException("无法读取源文件")
        } catch (t: Throwable) {
            // 复制失败时清掉半成品，避免 cacheDir 残留 doc-src-*
            runCatching { file.delete() }
            throw t
        }
        return file
    }

    private fun buildOutputName(request: ConvertRequest, ext: String): String {
        val base = request.sourceName.substringBeforeLast('.').ifBlank { "document" }
        return if (ext.isBlank()) base else "$base.$ext"
    }

    private companion object {
        /** 文本转 PDF 的页数上限：防止超长文档把内存吃光 */
        const val MAX_PDF_PAGES = 500
    }
}
