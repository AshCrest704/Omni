import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// ---------------------------------------------------------------------------
// 版本号：读取 version.properties，versionCode 每次 release 递增。
// **versionName 独立配置**（不再从 code 推导）。
//
// 为什么要解耦：versionCode 是给系统做升级判断的整数，必须单调递增；
// versionName 是给人看的语义版本，由开发者决定何时从 1.0.0 跳到 1.1.0。
// ---------------------------------------------------------------------------
val versionPropsFile = rootProject.file("version.properties")
val versionProps: Properties = Properties().apply {
    if (versionPropsFile.exists()) versionPropsFile.inputStream().use { load(it) }
}

/** 已发布版本的 code（本次构建在此基础 +1） */
val baseVersionCode: Int = versionProps.getProperty("versionCode")?.toIntOrNull() ?: 0

/** 语义版本名，直接取自 version.properties，与 code 无关 */
val appVersionName: String = versionProps.getProperty("versionName")?.takeIf { it.isNotBlank() } ?: "1.0.0"

/**
 * CI 构建标记：CI 用 `-PskipApkPublish`（非 Windows 也天然不发布）。
 *
 * 本地维护机构建会 +1 并在发布任务里回写 version.properties（= 本地最新构建版本号）；
 * CI 构建**不**回写，因此它直接沿用 version.properties 里已回写的值 ——
 * 这样 CI 产物的版本号与本地最新构建完全一致，不会再出现「本地 188、CI 187」的错位。
 */
val isCiBuild: Boolean =
    gradle.startParameter.projectProperties.containsKey("skipApkPublish") ||
        !System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

val buildVersionCode: Int = if (isCiBuild) baseVersionCode else baseVersionCode + 1
val buildVersionName: String = appVersionName

/**
 * Debug 构建的版本号：**与 release 同号，同样自增**。
 *
 * 需求原文是「code 版本从 1 开始每次构建增加 1 次」——
 * 所以 debug 也占号段，两者共用同一个 version.properties。
 *
 * 注意 **不能设成 0**：`versionCode = 0` 被 Android 视为无效，
 * `aapt` 会把它从清单里整个丢掉（表现为 `versionCode=''`），
 * 安装时直接报 `INSTALL_PARSE_FAILED_NO_CERTIFICATES` 或无法覆盖安装。
 */
val debugVersionCode: Int = buildVersionCode
val debugVersionName: String = appVersionName

// ---------------------------------------------------------------------------
// 签名配置
//
// 刻意**不放在项目目录内**：keystore.properties 含明文口令，
// 放在仓库根目录会持续触发敏感信息告警，也容易被误提交。
//
// 查找顺序：
//   1. 环境变量 OMNI_SIGNING_FILE 指定的路径
//   2. D:/Android/Key/omni-signing.properties（本机默认位置，项目外）
//   3. D:/Android/Key/keystore.properties（共用 AshCrest 密钥）
//
// 找不到时 release 构建退化为未签名，debug 构建不受影响。
// ---------------------------------------------------------------------------
val keystorePropsFile: File = run {
    val fromEnv = System.getenv("OMNI_SIGNING_FILE")?.takeIf { it.isNotBlank() }?.let(::File)
    when {
        fromEnv != null && fromEnv.exists() -> fromEnv
        File("D:/Android/Key/omni-signing.properties").exists() ->
            File("D:/Android/Key/omni-signing.properties")

        File("D:/Android/Key/keystore.properties").exists() ->
            File("D:/Android/Key/keystore.properties")

        else -> File("D:/Android/Key/omni-signing.properties")
    }
}
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val keystoreStoreFile: File? = keystoreProps.getProperty("storeFile")
    ?.takeIf { it.isNotBlank() }
    ?.let { File(it) }
    ?.takeIf { it.exists() }
val hasReleaseSigning = keystoreStoreFile != null

// ---------------------------------------------------------------------------
// debug 签名：`D:/Android/Key/debug-keystore.properties`（同样在仓库外）
//
// 用固定 debug 密钥而不是 AGP 默认的 `~/.android/debug.keystore`，
// 是为了让「本地产物」和「CI 产物」签名一致 —— 否则两者不能互相覆盖安装。
//
// CI 里通过环境变量注入（见 .github/workflows/ci.yml 的 Decode signing material）：
//   OMNI_DEBUG_SIGNING_FILE  指向解码后的 properties 文件
// ---------------------------------------------------------------------------
val debugKeystorePropsFile: File = run {
    val fromEnv = System.getenv("OMNI_DEBUG_SIGNING_FILE")?.takeIf { it.isNotBlank() }?.let(::File)
    when {
        fromEnv != null && fromEnv.exists() -> fromEnv
        File("D:/Android/Key/debug-keystore.properties").exists() ->
            File("D:/Android/Key/debug-keystore.properties")

        else -> File("D:/Android/Key/debug-keystore.properties")
    }
}
val debugKeystoreProps = Properties().apply {
    if (debugKeystorePropsFile.exists()) debugKeystorePropsFile.inputStream().use { load(it) }
}
val debugKeystoreFile: File? = debugKeystoreProps.getProperty("storeFile")
    ?.takeIf { it.isNotBlank() }
    ?.let { File(it) }
    ?.takeIf { it.exists() }
val hasDebugSigning = debugKeystoreFile != null

android {
    namespace = "com.ashcrest.omni"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.ashcrest.omni"
        minSdk = 33
        targetSdk = 37
        versionCode = buildVersionCode
        versionName = buildVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        // 仅 arm64-v8a（PROMPT.md 第 1 节）
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // 仅中文语言资源
    androidResources {
        localeFilters += listOf("zh")
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = keystoreStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
        // debug 也用自己的固定密钥（`AndroidDebug.jks`），而不是 AGP 默认的
        // `~/.android/debug.keystore` —— 后者每台机器/每个 runner 都不同，
        // 导致 CI 产出的 debug 包无法与本地包互相覆盖安装。
        create("debugKey") {
            if (hasDebugSigning) {
                storeFile = debugKeystoreFile
                storePassword = debugKeystoreProps.getProperty("storePassword")
                keyAlias = debugKeystoreProps.getProperty("keyAlias")
                keyPassword = debugKeystoreProps.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
            isDebuggable = true
            // 有固定 debug 密钥就用它，否则退回 AGP 自动生成的默认 debug 密钥
            signingConfig = if (hasDebugSigning) {
                signingConfigs.getByName("debugKey")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                // 没有正式密钥时退化为 debug 密钥，保证产物可安装
                // （CI 环境通过 Secrets 注入正式密钥，不会走到这里）
                if (hasDebugSigning) {
                    signingConfigs.getByName("debugKey")
                } else {
                    signingConfigs.getByName("debug")
                }
            }
        }
    }

    compileOptions {
        // miuix-nav 的内联函数按 JVM 21 编译；
        // 若本项目仍是 17，调用 rememberNavBackStack 会报
        // "Cannot inline bytecode built with JVM target 21 into ... JVM target 17"。
        // AGP 9 + JDK 25 工具链下 21 是安全的目标版本。
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE",
                "/META-INF/LICENSE.txt",
                "/META-INF/NOTICE",
                "/META-INF/NOTICE.txt",
                "/META-INF/*.kotlin_module",
                "kotlin/**",
            )
        }

        /**
         * FFmpegKit 必须用 legacy packaging（未压缩 .so）。
         *
         * ## 为什么
         *
         * Android 15+ 默认把 jniLibs 以**未对齐的压缩格式**打包，
         * 而 FFmpegKit 的 vendored 链接器和 `libc++_shared.so` 依赖 ELF 的
         * PT_LOAD 段按页对齐。压缩后加载会在 `dlopen` 阶段报：
         * `cannot locate symbol` / `RELRO` 段校验失败 / SIGSEGV。
         *
         * `useLegacyPackaging = true` 让 AGP 用传统方式（STORE 不压缩 + 页对齐）
         * 打包 .so，代价是 APK 体积增大（无法用 zip 压缩 native 库），
         * 但这是 FFmpegKit 官方要求的前置条件，不可省。
         */
        jniLibs {
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

/**
 * Debug 变体的版本号覆盖。
 *
 * buildType 块里没有 `versionCode`/`versionName` 属性（这是 defaultConfig 的），
 * 必须通过 variant API 在构建时覆盖。
 * 语义：debug **不占用号段**，始终等于 version.properties 的当前值
 * （也就是最近一次成功发布的版本），避免与随后发布的 release 撞号。
 */
androidComponents {
    onVariants { variant ->
        if (variant.buildType == "debug") {
            variant.outputs.forEach { output ->
                output.versionCode.set(debugVersionCode)
                output.versionName.set(debugVersionName)
            }
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":parser"))
    implementation(project(":feature"))

    // appcompat：themes.xml 的父主题 Theme.AppCompat.DayNight.NoActionBar 依赖它。
    // Kotlin 代码里没有 import，但**不能删** —— 删了 AAPT 链接会失败。
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.hilt.android)
    // hiltViewModel() 来自 androidx.hilt.lifecycle.viewmodel.compose，
    // 由 hilt-navigation-compose 提供（包名不带 navigation，容易误判为无用）。
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.timber)
    // HiddenApiBypass：仅用于解除 ApplicationInfo.setEnableOnBackInvokedCallback
    // 这一个 @SystemApi 的隐藏 API 拦截，让「预测性返回手势」开关在运行时真正生效。
    // 不是通用反射绕过工具，项目内其它地方禁止使用。
    implementation(libs.hiddenapibypass)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    ksp(libs.hilt.compiler)
    // 覆盖 dagger-compiler 传递的 2.3.21：其内置解析器最高只认元数据 2.4.0，
    // Kotlin 2.5.0 编译产物会触发 Hilt 的 Metadata 版本异常
    ksp(libs.kotlin.metadata.jvm)

    // JNI 集成测试（真机/模拟器）：验证 loadLibrary、ABI 校验与 fd 传递
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

// ---------------------------------------------------------------------------
// 产物落盘 + 版本号自增
//
// 用 finalizedBy 挂在 assemble 任务上：构建成功后才执行，失败不会误触发。
// 逻辑放在独立任务里，避免在配置阶段做 IO。
// ---------------------------------------------------------------------------
val apkRoot = "D:/Android/Apk/Omni Apk"

/**
 * 发布任务只在**维护者的 Windows 机器**上启用。
 *
 * 这些任务把 APK 复制到 `D:/Android/Apk/Omni Apk/{Release,Debug}` 并自增 versionCode —— 纯本地工作流：
 * - 路径是 Windows 绝对路径，Linux/macOS 上不存在（CI 会直接 FileNotFoundException）；
 * - 自增 versionCode 会改写 `version.properties`，CI 里没有意义且会污染工作区。
 *
 * 所以在非 Windows 环境（或显式传 `-PskipApkPublish`）下**不注册**这些任务，
 * 从根上避免 CI 因「本地发布脚本」失败。
 */
val isMaintainerMachine = System.getProperty("os.name").startsWith("Windows", ignoreCase = true) &&
        !gradle.startParameter.projectProperties.containsKey("skipApkPublish")

fun publishApk(variant: String, bumpVersion: Boolean = true) {
    val kind = if (variant == "release") "Release" else "Debug"
    val outDir = layout.buildDirectory.dir("outputs/apk/$variant").get().asFile
    val apk = outDir.listFiles { f ->
        f.isFile && f.extension.equals("apk", ignoreCase = true) && !f.name.contains("unsigned")
    }?.maxByOrNull { it.lastModified() } ?: run {
        println("[Omni] 未找到 $variant APK，跳过落盘")
        return
    }

    // 本地产物命名：软件名 + 版本名 + （code版本），如 Omni-1.0.0(188).apk；
    // debug 只在末尾追加 -debug（release 不加标签）。
    // CI 产物（.github/workflows/ci.yml）统一加 -release / -debug 标签，与本地不同。
    val suffix = if (variant == "release") "" else "-debug"
    val code = if (variant == "release") buildVersionCode else debugVersionCode
    val name = if (variant == "release") buildVersionName else debugVersionName
    val fileName = "Omni-${name}(${code})${suffix}.apk"
    val destRoot = File(apkRoot, kind)
    val historyDir = File(destRoot, "历史版本")
    historyDir.mkdirs()

    // 分类根目录只保留最新一版；历史版本子目录累积
    destRoot.listFiles { f -> f.isFile && f.extension.equals("apk", ignoreCase = true) }?.forEach { it.delete() }

    apk.copyTo(File(destRoot, fileName), overwrite = true)
    apk.copyTo(File(historyDir, fileName), overwrite = true)
    println("[Omni] 产物已落盘：${File(destRoot, fileName).absolutePath}")

    // versionCode 自增回写；debug 构建不占用号段。
    // versionName 原样保留 —— 它由开发者手动决定，构建流程不得覆盖。
    if (bumpVersion) {
        versionPropsFile.writeText(
            "versionCode=$buildVersionCode\nversionName=$appVersionName\n",
        )
        println("[Omni] versionCode 已回写为 $buildVersionCode，versionName 保持 $appVersionName")
    }
}

if (isMaintainerMachine) {
    tasks.register("publishReleaseApk") {
        group = "omni"
        description = "把 release APK 复制到 D:\\Android\\Apk\\Omni Apk\\Release 并自增 versionCode"
        doLast { publishApk("release") }
    }

    tasks.register("publishDebugApk") {
        group = "omni"
        description = "把 debug APK 复制到 D:\\Android\\Apk\\Omni Apk\\Debug 并自增 versionCode"
        doLast { publishApk("debug") }
    }

    tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy("publishReleaseApk") }
    tasks.matching { it.name == "assembleDebug" }.configureEach { finalizedBy("publishDebugApk") }
}
kotlin {
    jvmToolchain(25)
}
