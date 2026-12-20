// Rust 原生核心（libomni_native.so）的构建集成 —— 由 core/build.gradle.kts apply。
//
// 为什么是单独的脚本而不是 build.gradle.kts 内联：
//   1. 这是「构建基础设施」，与模块依赖声明分开更易读；
//   2. 可独立禁用/替换（例如未来改用 cargo-ndk 插件）而不动业务依赖；
//   3. 不引入额外的 buildSrc / convention plugin 复杂度。
//
// 流程（对齐开发文档第 12 章）：
//   Gradle Build → 检查 Rust 工具链 → Cargo 编译（aarch64-linux-android）
//   → 拷贝 .so 到 build/rust/jniLibs/arm64-v8a → AGP 打包进 APK。
//
// 产物**不提交 Git**：每次构建由 Cargo 生成，.gitignore 已排除 target 与 build 目录。

import java.io.File
import org.gradle.api.GradleException

/** 在环境变量 / PATH / 约定开发环境目录里找可执行文件。 */
fun findExecutable(vararg names: String): File? {
    val pathDirs = System.getenv("PATH").orEmpty().split(File.pathSeparator)
    for (n in names) {
        val envDir = System.getenv("CARGO_HOME")?.takeIf { it.isNotBlank() }
        if (envDir != null) {
            File(envDir, "bin/$n").takeIf { it.isFile }?.let { return it }
        }
        pathDirs.forEach { d -> File(d, n).takeIf { it.isFile }?.let { return it } }
    }
    return null
}

/** 找 NDK：ANDROID_NDK_HOME / ANDROID_NDK_ROOT，或 SDK 下最高版本。 */
fun findNdkDir(): File? {
    for (key in listOf("ANDROID_NDK_HOME", "ANDROID_NDK_ROOT")) {
        System.getenv(key)?.takeIf { it.isNotBlank() }?.let {
            val f = File(it)
            if (f.isDirectory && File(f, "toolchains").isDirectory) return f
        }
    }
    val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: return null
    val ndkRoot = File(sdk, "ndk")
    if (!ndkRoot.isDirectory) return null
    return ndkRoot.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }
}

fun hostTag(): String = when {
    System.getProperty("os.name").startsWith("Windows") -> "windows-x86_64"
    System.getProperty("os.name").startsWith("Mac") -> "darwin-x86_64"
    else -> "linux-x86_64"
}

fun findAndroidClang(ndkBin: File): File? {
    if (!ndkBin.isDirectory) return null
    // Windows 上必须用 .cmd 包装：同名无扩展名的文件是给 Unix 用的 shell 脚本，
    // 直接 exec 会报「不是有效的 Win32 应用程序」(os error 193)。
    val wantCmd = hostTag() == "windows-x86_64"
    val pattern =
        if (wantCmd) Regex("""^aarch64-linux-android\d+-clang\.cmd$""")
        else Regex("""^aarch64-linux-android\d+-clang$""")
    return ndkBin.listFiles()
        ?.filter { f -> f.isFile && pattern.matches(f.name) }
        .orEmpty()
        .maxByOrNull { f ->
            Regex("""android(\d+)""").find(f.name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }
}

val rustSourceDir = layout.projectDirectory.dir("src/main/rust").asFile
val rustJniLibsDir = layout.buildDirectory.dir("rust/jniLibs").get().asFile

val buildRustNative by tasks.registering {
    group = "build"
    description = "Cargo 编译 Rust 原生核心（aarch64-linux-android），产出 libomni_native.so"

    val rustDir = rustSourceDir
    val outDir = rustJniLibsDir
    inputs.dir(rustDir)
    outputs.dir(outDir)

    doLast {
        val cargo = findExecutable("cargo.exe", "cargo")
            ?: throw GradleException(
                "未找到 cargo。请安装 Rust（rustup）并执行 rustup target add aarch64-linux-android。",
            )
        val ndk = findNdkDir()
            ?: throw GradleException("未找到 Android NDK。请设置 ANDROID_NDK_HOME 或在 SDK 安装 NDK。")
        val ndkBin = File(ndk, "toolchains/llvm/prebuilt/${hostTag()}/bin")
        val clang = findAndroidClang(ndkBin)
            ?: throw GradleException("NDK 下找不到 aarch64 clang：$ndkBin")

        val pb = ProcessBuilder(
            cargo.absolutePath, "build", "--release",
            "--target", "aarch64-linux-android",
            "--manifest-path", File(rustDir, "Cargo.toml").absolutePath,
        ).directory(rustDir).redirectErrorStream(true)
        val env = pb.environment()
        env["CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"] = clang.absolutePath
        env["CC_aarch64_linux_android"] = clang.absolutePath
        env["AR_aarch64_linux_android"] = File(ndkBin, "llvm-ar.exe")
            .takeIf { it.isFile }?.absolutePath ?: File(ndkBin, "llvm-ar").absolutePath
        env["ANDROID_NDK_HOME"] = ndk.absolutePath
        env["ANDROID_NDK_ROOT"] = ndk.absolutePath

        logger.lifecycle("[rust] cargo build --release --target aarch64-linux-android")
        val process = pb.start()
        val log = StringBuilder()
        process.inputStream.bufferedReader().forEachLine { log.appendLine(it) }
        val exit = process.waitFor()
        // 无论成功失败都把 cargo 输出逐行交给 logger：Gradle 的 daemon 会缓存
        // 并转发到控制台；只在慢路径（首次编译）出现，不会刷屏常态构建。
        log.toString().lineSequence().filter { it.isNotBlank() }.forEach { logger.lifecycle("[cargo] $it") }
        if (exit != 0) {
            throw GradleException("Rust 构建失败（exit=$exit）")
        }

        val built = File(rustDir, "target/aarch64-linux-android/release/libomni_native.so")
        if (!built.isFile) throw GradleException("Cargo 构建结束但找不到产物：${built.absolutePath}")
        val abiDir = File(outDir, "arm64-v8a").apply { mkdirs() }
        built.copyTo(File(abiDir, "libomni_native.so"), overwrite = true)
        logger.lifecycle("[rust] 产物 → ${File(abiDir, "libomni_native.so").absolutePath}")
    }
}

// 让 APK 构建依赖 Rust 产物。preBuild 是所有变体共用的前置任务，
// Gradle 自身的 up-to-date 检查会保证 Rust 未变时不重新编译。
tasks.named("preBuild") { dependsOn(buildRustNative) }
