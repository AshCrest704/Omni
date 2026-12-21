package com.ashcrest.omni.core.common.native

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Kotlin 与 Rust 原生核心（`libomni_native.so`）之间的**唯一**桥接点。
 *
 * 业务模块（转换器、压缩包、解析器……）只允许通过本类访问 Rust，不得各自
 * `System.loadLibrary` 或各自写错误处理（开发文档 4.2）。
 *
 * ## ABI 版本校验
 *
 * Rust 侧导出 `nativeAbiVersion()`。动态库加载后立即比对 [ABI_VERSION]：
 * 不一致说明 APK 里打包的 `.so` 与当前 Kotlin 代码不是同一次构建的，
 * 继续调用会得到无法解释的返回值 —— 所以这里**直接抛异常**，让问题在
 * 第一次使用原生能力时明确暴露，而不是静默产生错误数据。
 *
 * ## 失败即回退
 *
 * 原生库可能因构建/ABI 缺失（例如开发机未跑 Cargo、非 arm64 设备而项目只打
 * arm64-v8a）。[isAvailable] 为 false 时调用方必须走纯 Kotlin 实现，
 * 这是刻意的降级路径，不是异常。
 */
object OmniNative {

    /** 原生 ABI 版本；必须与 `rust/src/lib.rs` 的 `ABI_VERSION` 一致。 */
    const val ABI_VERSION: Int = 5

    private const val LIBRARY_NAME = "omni_native"

    /** 统一错误码；与 `rust/src/error.rs` 的常量一一对应。 */
    object Error {
        const val OK = 0
        const val INVALID_ARG = -1
        const val IO = -2
        const val BUFFER_TOO_SMALL = -3
        const val INTERNAL = -4
        const val UNSUPPORTED = -5
        /** 压缩包条目路径不安全（zip-slip / 绝对路径） */
        const val UNSAFE_PATH = -7
        /** 压缩包超出条目数或体积上限 */
        const val ARCHIVE_LIMIT = -8
        /** 压缩包损坏或不是合法 ZIP */
        const val CORRUPT_ARCHIVE = -9
    }

    /**
     * 原生库是否可用且 ABI 匹配。
     *
     * 首次访问触发加载（只尝试一次，失败结果缓存）；加载失败或 ABI 不匹配时
     * 之后每次访问都直接返回 false，不会反复尝试加载。
     */
    val isAvailable: Boolean get() = ensureLoaded()

    private var loadError: String? = null

    /** 最近一次加载/ABI 校验失败的原因（成功时为 null），用于日志与排障。 */
    val unavailableReason: String? get() { ensureLoaded(); return loadError }

    @Volatile
    private var loaded = false

    @Volatile
    private var available = false

    @Synchronized
    private fun ensureLoaded(): Boolean {
        if (loaded) return available
        // 先置 loaded，避免 nativeAbiVersion() 内部（若未来有回调）重入递归；
        // 校验失败时 available 保持 false。
        try {
            System.loadLibrary(LIBRARY_NAME)
            val actual = nativeAbiVersion()
            available = actual == ABI_VERSION
            if (!available) {
                loadError = "ABI 版本不匹配：Kotlin=$ABI_VERSION，Rust=$actual（请重新构建 native 库）"
            }
        } catch (t: Throwable) {
            available = false
            loadError = "加载 $LIBRARY_NAME 或 ABI 校验失败：${t.message}"
        }
        loaded = true
        return available
    }

    /** Rust 侧语义版本串（仅用于日志，不参与 ABI 校验）。 */
    val nativeVersion: String? get() = if (ensureLoaded()) nativeVersion() else null

    // ---------------------------------------------------------------- JNI 声明

    private external fun nativeAbiVersion(): Int

    private external fun nativeVersion(): String


    /**
     * 对 fd 做流式 SHA-256，结果以 ASCII 小写 hex 写进 [out]，返回写入字节数或负错误码。
     *
     * 要求调用方传入的是**自己持有并已 dup 的副本**：Rust 会接管并关闭该 fd。
     */
    private external fun nativeSha256Fd(fd: Int, out: ByteArray): Int

    /**
     * 流式数据格式转换。
     *
     * @param toJson true = JSONL → JSON 数组；false = JSON 数组 → JSONL
     * @return 写入的记录数（>=0）或负错误码
     *
     * 两个 fd 的所有权都转移给 Rust 并在返回前关闭。
     */
    private external fun nativeConvertData(
        inFd: Int,
        outFd: Int,
        toJson: Boolean,
        pretty: Boolean,
    ): Int

    /**
     * 流式解压 ZIP 到目录，返回文件数或负错误码。
     * 安全约束（zip-slip、条目数、解压总量）由 Rust 实时执行。
     */
    private external fun nativeExtractZip(zipPath: String, targetDir: String): Int

    /**
     * 字幕格式转换。成功返回转换结果；失败返回 null（调用方回退 Kotlin 实现）。
     * 用 String 传参：字幕是纯文本、体积小，走 JNI 字符串比文件往返更直接。
     */
    private external fun nativeConvertSubtitle(text: String, from: String, to: String): String?

    /** 把目录打包成 ZIP，返回条目数或负错误码。 */
    private external fun nativePackZip(sourceDir: String, outputZip: String): Int

    // ---------------------------------------------------------------- 文件传输

    /**
     * 生成设备身份，返回 `指纹|证书PEM|私钥PEM`（PEM 内不含 `|`）；失败返回 null。
     *
     * 私钥只在本地私有目录保存，绝不上报、不写日志。
     */
    private external fun nativeTransferIdentity(): String?

    /**
     * TLS 服务端：阻塞监听并完成**一次**接收。
     *
     * @return `文件名|大小|sha256`；失败返回 null，原因见 [nativeTransferLastError]
     */
    private external fun nativeTransferServe(
        bindAddr: String,
        destDir: String,
        certPem: String,
        keyPem: String,
        deviceName: String,
        trustedFingerprints: String,
    ): String?

    /**
     * TLS 客户端：按 [serverFingerprint] 钉扎校验服务端证书后发送一个文件。
     *
     * @return 0 成功；负数为错误码（见 [Error]），原因见 [nativeTransferLastError]
     */
    private external fun nativeTransferSend(
        addr: String,
        serverFingerprint: String,
        filePath: String,
        deviceName: String,
    ): Int

    /** 取本线程最近一次传输失败的中文原因（读取后清空）。 */
    private external fun nativeTransferLastError(): String

    /** 由证书 PEM 计算 SHA-256 指纹；失败返回 null。 */
    private external fun nativeTransferFingerprint(certPem: String): String?

    /** 生成配对码（二维码内容）；失败返回 null。 */
    private external fun nativeTransferPairingCode(
        host: String,
        port: Int,
        fingerprint: String,
        deviceName: String,
    ): String?

    /** 解析配对码为 `host|port|fingerprint|deviceName`；非法返回 null。 */
    private external fun nativeTransferParsePairingCode(code: String): String?

    /** 一次会话接收多个文件；返回多行 `名字|大小|sha256`。 */
    private external fun nativeTransferServeMulti(
        bindAddr: String,
        destDir: String,
        certPem: String,
        keyPem: String,
        deviceName: String,
        trustedFingerprints: String,
        allowOverwrite: Boolean,
    ): String?

    /** 一次会话发送多个文件（换行分隔的路径列表）；返回 0 成功。 */
    private external fun nativeTransferSendMulti(
        addr: String,
        serverFingerprint: String,
        filePaths: String,
        deviceName: String,
    ): Int

    /** 进度快照：`phase|bytes|total|fileIndex|fileCount`。 */
    private external fun nativeTransferProgress(): String

    /** 请求取消当前传输。 */
    private external fun nativeTransferCancel(): Int

    /** 暂停当前传输（挂起，连接与偏移保留）。 */
    private external fun nativeTransferPause(): Int

    /** 继续被暂停的传输。 */
    private external fun nativeTransferResume(): Int

    /** 群发：targets 每行 `addr=fingerprint`；返回每行 `taskId|status|error|sentFiles`。 */
    private external fun nativeTransferSendGroup(
        targets: String,
        filePaths: String,
        deviceName: String,
    ): String?

    /** 群发进度：每行 `taskId|phase|bytes|total|idx|count|status|error`。 */
    private external fun nativeTransferGroupProgress(): String

    /** 目录同步预览：返回每行 `kind|path|size|sha256`。 */
    private external fun nativeSyncPreview(
        addr: String,
        serverFingerprint: String,
        localRoot: String,
        deviceName: String,
    ): String?

    /** 目录同步执行（只上传，不删除）。 */
    private external fun nativeSyncApply(
        addr: String,
        serverFingerprint: String,
        localRoot: String,
        relativePaths: String,
        deviceName: String,
    ): Int

    // ---------------------------------------------------------------- 公开能力


    /**
     * 计算 [stream] 的 SHA-256（小写 hex），以**流式**方式读取（内存占用与文件大小无关）。
     *
     * 实现要点：
     * - 从 `FileInputStream` 取原始 fd → `dup` 一份副本交给 Rust；
     * - Rust 接管副本并在返回前关闭它；原始流仍由本函数关闭；
     * - 不把整个文件读入内存 —— 这是与旧的「`readBytes()` 后哈希」的关键差别。
     *
     * @throws IOException 流不可用或原生返回错误时
     */
    fun sha256(stream: InputStream): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        if (stream !is FileInputStream) {
            throw IOException("sha256 需要 FileInputStream（可直接取 fd）；当前为 ${stream.javaClass.name}")
        }
        val originalFd = stream.fd
        if (originalFd == null) throw IOException("FileInputStream 没有有效 fd")
        val dupFd = try {
            dupFd(originalFd)
        } catch (t: Throwable) {
            throw IOException("dup(fd) 失败：${t.message}", t)
        }
        val out = ByteArray(64)
        val n = nativeSha256Fd(dupFd, out)
        if (n < 0) {
            // dupFd 交给 Rust 后由其关闭；若是 nativeSha256Fd 参数校验提前拒绝，
            // 它不会接管 fd，需要在这里兜底关闭，避免泄漏。
            if (n == Error.INVALID_ARG) closeQuietly(dupFd)
            throw IOException("nativeSha256Fd 失败：${errorName(n)}")
        }
        if (n != out.size) throw IOException("nativeSha256Fd 返回长度异常：$n")
        return String(out, Charsets.US_ASCII)
    }

    /** 对本地 [File] 计算 SHA-256（流式）。 */
    fun sha256(file: File): String = FileInputStream(file).use { sha256(it) }

    /**
     * 对已打开的 [ParcelFileDescriptor] 计算 SHA-256。
     *
     * PFD 可能被 `FileInputStream(pfd.fileDescriptor)` 共享底层 fd，因此同样先 dup；
     * 不关闭调用方的原 fd（调用方仍持有 [ParcelFileDescriptor] 的生命周期）。
     */
    fun sha256(pfd: ParcelFileDescriptor): String {
        val fd = pfd.fileDescriptor ?: throw IOException("ParcelFileDescriptor 已关闭")
        return FileInputStream(fd).use { sha256(it) }
    }

    /**
     * 流式数据格式转换，读写都走文件描述符（不把文件读进内存）。
     *
     * @param input 已打开的输入流，需能取到 fd（`FileInputStream`）
     * @param output 已打开的输入流，需能取到 fd
     * @param toJson true = JSONL/NDJSON → JSON 数组；false = JSON 数组 → JSONL
     * @param pretty 仅 `toJson = true` 生效：每条记录前换行并两空格缩进
     * @return 处理的记录数
     *
     * @throws IOException 原生不可用、fd 不可用或数据非法时
     */
    fun convertData(
        input: InputStream,
        output: java.io.OutputStream,
        toJson: Boolean,
        pretty: Boolean = false,
    ): Int {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        if (input !is FileInputStream) {
            throw IOException("convertData 需要 FileInputStream 作为输入；当前为 ${input.javaClass.name}")
        }
        if (output !is java.io.FileOutputStream) {
            throw IOException("convertData 需要 FileOutputStream 作为输出；当前为 ${output.javaClass.name}")
        }
        val inOriginal = input.fd ?: throw IOException("输入流没有有效 fd")
        val outOriginal = output.fd ?: throw IOException("输出流没有有效 fd")

        val inFd = dupFd(inOriginal)
        val outFd = try {
            dupFd(outOriginal)
        } catch (t: Throwable) {
            closeQuietly(inFd)
            throw IOException("复制输出 fd 失败：${t.message}", t)
        }

        val result = nativeConvertData(inFd, outFd, toJson, pretty)
        if (result < 0) {
            // 参数非法时 Rust 未接管 fd，需在这里关闭避免泄漏。
            if (result == Error.INVALID_ARG) {
                closeQuietly(inFd)
                closeQuietly(outFd)
            }
            throw IOException("nativeConvertData 失败：${errorName(result)}")
        }
        return result
    }

    /**
     * 流式解压 ZIP 到 [targetDir]，返回解出的文件数。
     *
     * @throws IOException 原生不可用、路径不安全、超出限制或归档损坏时。
     *   调用方应捕获后回退 Kotlin 实现（回退是刻意的降级路径）。
     */
    fun extractZip(zip: File, targetDir: File): Int {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        val n = nativeExtractZip(zip.absolutePath, targetDir.absolutePath)
        if (n < 0) throw IOException("nativeExtractZip 失败：${errorName(n)}")
        return n
    }

    /**
     * 字幕格式转换（SRT / VTT / ASS / LRC / TXT）。
     *
     * @return 转换结果；原生不可用或转换失败时返回 null，调用方应回退 Kotlin 实现。
     */
    fun convertSubtitle(text: String, from: String, to: String): String? {
        if (!ensureLoaded()) return null
        return runCatching { nativeConvertSubtitle(text, from, to) }.getOrNull()
    }

    /** 把 [sourceDir] 打包为 [outputZip]，返回条目数。 */
    fun packZip(sourceDir: File, outputZip: File): Int {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        val n = nativePackZip(sourceDir.absolutePath, outputZip.absolutePath)
        if (n < 0) throw IOException("nativePackZip 失败：${errorName(n)}")
        return n
    }

    // ---------------------------------------------------------------- 文件传输

    /**
     * 生成设备身份，返回 `指纹 / 证书PEM / 私钥PEM`。
     *
     * @throws IOException 原生不可用或生成失败时。
     */
    fun transferIdentity(): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        return nativeTransferIdentity()
            ?: throw IOException("生成传输身份失败：${nativeTransferLastError().ifBlank { "未知原因" }}")
    }

    /**
     * 取本线程最近一次传输失败的原因（读取后清空）；没有则为空串。
     *
     * 必须在**同一个线程**调用（原生侧是线程局部存储）。
     */
    fun transferLastError(): String =
        if (ensureLoaded()) runCatching { nativeTransferLastError() }.getOrDefault("") else ""

    /**
     * 由证书 PEM 计算 SHA-256 指纹（小写 hex）。
     *
     * 身份存储用它从磁盘证书重算指纹，避免 DataStore 缓存与文件不一致。
     */
    fun transferFingerprint(certPem: String): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        return nativeTransferFingerprint(certPem)
            ?: throw IOException("计算证书指纹失败：${nativeTransferLastError().ifBlank { "未知原因" }}")
    }

    /**
     * TLS 服务端：阻塞监听并完成**一次**接收。
     *
     * @return `文件名 / 大小 / sha256`（三段以 `|` 分隔）
     * @throws IOException 监听失败、握手失败、被拒绝或校验失败时。
     */
    fun transferServe(
        bindAddr: String,
        destDir: String,
        certPem: String,
        keyPem: String,
        deviceName: String,
        trustedClientFingerprints: List<String> = emptyList(),
    ): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        return nativeTransferServe(
            bindAddr,
            destDir,
            certPem,
            keyPem,
            deviceName,
            trustedClientFingerprints.joinToString(","),
        )
            ?: throw IOException("接收失败：${nativeTransferLastError().ifBlank { "未知原因" }}")
    }

    /**
     * TLS 客户端：按 [serverFingerprint] 钉扎校验服务端证书后发送一个文件。
     *
     * @throws IOException 指纹不匹配、连接失败或被对方拒绝时。
     */
    fun transferSend(
        addr: String,
        serverFingerprint: String,
        filePath: String,
        deviceName: String,
    ) {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        val code = nativeTransferSend(addr, serverFingerprint, filePath, deviceName)
        if (code != Error.OK) {
            throw IOException(
                "发送失败（${errorName(code)}）：${nativeTransferLastError().ifBlank { "未知原因" }}",
            )
        }
    }

    /**
     * 生成配对码（二维码内容）。
     *
     * @throws IOException 指纹/端口非法时
     */
    fun transferPairingCode(
        host: String,
        port: Int,
        fingerprint: String,
        deviceName: String,
    ): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        return nativeTransferPairingCode(host, port, fingerprint, deviceName)
            ?: throw IOException("生成配对码失败：${nativeTransferLastError().ifBlank { "未知原因" }}")
    }

    /**
     * 解析配对码，返回 `host / port / fingerprint / deviceName` 四段。
     *
     * @throws IOException 配对码格式非法时
     */
    fun transferParsePairingCode(code: String): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        return nativeTransferParsePairingCode(code)
            ?: throw IOException("配对码解析失败：${nativeTransferLastError().ifBlank { "格式不正确" }}")
    }

    /**
     * 一次会话接收多个文件。
     *
     * @return 每项 `Received` 行（`名字|大小|sha256`）
     */
    fun transferServeMulti(
        bindAddr: String,
        destDir: String,
        certPem: String,
        keyPem: String,
        deviceName: String,
        trustedClientFingerprints: List<String> = emptyList(),
        allowOverwrite: Boolean = false,
    ): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        return nativeTransferServeMulti(
            bindAddr,
            destDir,
            certPem,
            keyPem,
            deviceName,
            trustedClientFingerprints.joinToString(","),
            allowOverwrite,
        ) ?: throw IOException("接收失败：${nativeTransferLastError().ifBlank { "未知原因" }}")
    }

    /**
     * 一次会话发送多个文件。
     *
     * @throws IOException 有文件失败或被拒绝时
     */
    fun transferSendMulti(
        addr: String,
        serverFingerprint: String,
        filePaths: List<String>,
        deviceName: String,
    ) {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        require(filePaths.isNotEmpty()) { "没有待发送的文件" }
        val code = nativeTransferSendMulti(
            addr,
            serverFingerprint,
            filePaths.joinToString("\n"),
            deviceName,
        )
        if (code != Error.OK) {
            throw IOException(
                "发送失败（${errorName(code)}）：${nativeTransferLastError().ifBlank { "未知原因" }}",
            )
        }
    }

    /** 读取当前传输进度快照。 */
    fun transferProgress(): String =
        if (ensureLoaded()) runCatching { nativeTransferProgress() }.getOrDefault("idle|0|0|0|0")
        else "idle|0|0|0|0"

    /** 请求取消当前传输（块边界生效）。 */
    fun transferCancel() {
        if (ensureLoaded()) runCatching { nativeTransferCancel() }
    }

    /** 暂停当前传输（挂起，恢复后从块边界继续）。 */
    fun transferPause() {
        if (ensureLoaded()) runCatching { nativeTransferPause() }
    }

    /** 继续被暂停的传输。 */
    fun transferResume() {
        if (ensureLoaded()) runCatching { nativeTransferResume() }
    }

    /**
     * 群发（阶段 4）：并发向多个目标发送同一批文件。
     *
     * @param targets addr → 指纹（指纹必须由用户逐设备确认过）
     * @return 每个目标一行 `taskId|status|error|sentFiles`
     */
    fun transferSendGroup(
        targets: List<Pair<String, String>>,
        filePaths: List<String>,
        deviceName: String,
    ): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        require(targets.isNotEmpty()) { "没有群发目标" }
        require(filePaths.isNotEmpty()) { "没有待发送的文件" }
        return nativeTransferSendGroup(
            targets.joinToString("\n") { (addr, fp) -> "$addr=$fp" },
            filePaths.joinToString("\n"),
            deviceName,
        ) ?: throw IOException("群发失败：${nativeTransferLastError().ifBlank { "未知原因" }}")
    }

    /** 群发进度快照（每行一个目标）。 */
    fun transferGroupProgress(): String =
        if (ensureLoaded()) runCatching { nativeTransferGroupProgress() }.getOrDefault("")
        else ""

    /**
     * 目录同步预览：拉对端清单 → 扫本地 → 算差异。
     *
     * @return 每行 `kind|path|size|sha256`（kind: added / modified / deleted）
     */
    fun syncPreview(
        addr: String,
        serverFingerprint: String,
        localRoot: String,
        deviceName: String,
    ): String {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        return nativeSyncPreview(addr, serverFingerprint, localRoot, deviceName)
            ?: throw IOException("同步预览失败：${nativeTransferLastError().ifBlank { "未知原因" }}")
    }

    /** 目录同步执行：把指定相对路径的文件推给对端。 */
    fun syncApply(
        addr: String,
        serverFingerprint: String,
        localRoot: String,
        relativePaths: List<String>,
        deviceName: String,
    ) {
        check(ensureLoaded()) { unavailableReason ?: "native 不可用" }
        require(relativePaths.isNotEmpty()) { "没有需要同步的文件" }
        val code = nativeSyncApply(
            addr,
            serverFingerprint,
            localRoot,
            relativePaths.joinToString("\n"),
            deviceName,
        )
        if (code != Error.OK) {
            throw IOException("同步失败（${errorName(code)}）：${nativeTransferLastError().ifBlank { "未知原因" }}")
        }
    }

    // ---------------------------------------------------------------- 内部工具

    /**
     * `dup(2)`：复制一个文件描述符，返回的新 fd 独立于原 fd 的生命周期。
     *
     * 这里用 `ParcelFileDescriptor.dup`（Android 框架提供的稳定 API）而不是手写
     * `Os.dup` 绑定 —— 前者跨 API 版本行为一致且不需要额外 JNI 声明。
     */
    private fun dupFd(fd: java.io.FileDescriptor): Int {
        val pfd = ParcelFileDescriptor.dup(fd)
        return try {
            // 取出 detach 后的 fd：之后由 Rust 关闭；PFD 自身不再持有它。
            pfd.detachFd()
        } catch (t: Throwable) {
            runCatching { pfd.close() }
            throw t
        }
    }

    private fun closeQuietly(fd: Int) {
        runCatching {
            val pfd = ParcelFileDescriptor.adoptFd(fd)
            pfd.close()
        }
    }

    /** 错误码 → 可读名（日志与异常信息用）。 */
    fun errorName(code: Int): String = when (code) {
        Error.OK -> "OK"
        Error.INVALID_ARG -> "INVALID_ARG"
        Error.IO -> "IO"
        Error.BUFFER_TOO_SMALL -> "BUFFER_TOO_SMALL"
        Error.INTERNAL -> "INTERNAL"
        Error.UNSUPPORTED -> "UNSUPPORTED"
        Error.UNSAFE_PATH -> "UNSAFE_PATH"
        Error.ARCHIVE_LIMIT -> "ARCHIVE_LIMIT"
        Error.CORRUPT_ARCHIVE -> "CORRUPT_ARCHIVE"
        else -> "UNKNOWN($code)"
    }
}
