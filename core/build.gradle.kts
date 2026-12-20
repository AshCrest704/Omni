plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    // 合并前 8 个 core:* 模块的 namespace 分别是 ...core.common / .core.ui / ...
    // 合并后统一到 com.ashcrest.omni.core。**Kotlin 包名一个都没改**，
    // 仍然保留 com.ashcrest.omni.core.common / .core.ui / .core.downloader 等子包，
    // 所以所有 import、Hilt 绑定、Room 实体、ProGuard 规则全部原样有效。
    namespace = "com.ashcrest.omni.core"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 36
        // JNI 集成测试跑在设备上；测试 APK 与 app 用同一个 runner。
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    // 含原 core:ui，必须开 Compose
    buildFeatures { compose = true }

    // Rust 原生核心（libomni_native.so）的打包来源：
    // 由 rust.gradle.kts 的 buildRustNative 任务生成到 build/rust/jniLibs，
    // Gradle 只负责打包。Android SourceSet 的 jniLibs 不接受 Provider，
    // 这里取具体 File 路径；目录在任务执行前可能不存在，Gradle 会忽略缺失的 srcDir。
    sourceSets.getByName("main").jniLibs.srcDir(
        layout.buildDirectory.dir("rust/jniLibs").get().asFile,
    )

    // jniLibs 必须以传统方式（未压缩 + 页对齐）打包。
    //
    // 默认情况下 AGP 会把 .so 压进 APK 的一个特殊 zip 段，运行时通过
    // `base.apk!<n>` 定位；但 Android 15+ 要求 native 库页对齐，压缩存储时
    // 部分 ROM/翻译层会报 `dlopen failed: library "libomni_native.so" not found`。
    // 与 app 模块保持一致（FFmpegKitNext 同样要求 legacy packaging）。
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    testOptions {
        // MonetGlassThemeTest 直接驱动 Compose Runtime 跑最小组合。
        // Compose Runtime 在组合出错时会走 android.util.Log.e，而 android.jar 的
        // 单元测试桩默认抛 "not mocked"。returnDefaultValues 让这些桩返回默认值，
        // 这样单测不需要 Robolectric 也能跑起来（也不需要 android-all jar）。
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    api(libs.timber)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.javax.inject)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // 覆盖 dagger-compiler 传递的 2.3.21：其内置解析器最高只认元数据 2.4.0，
    // Kotlin 2.5.0 编译产物会触发 Hilt 的 Metadata 版本异常
    ksp(libs.kotlin.metadata.jvm)

    // ---- 原 core:network（api 暴露 okhttp，HttpFetcher 签名用到） ----
    api(libs.okhttp)
    api(libs.okhttp.logging)

    // ---- 原 core:datastore（api 暴露 preferences，SettingsRepository 公开签名用到） ----
    api(libs.androidx.datastore.preferences)

    // ---- 原 core:database ----
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // ---- 原 core:converter / core:downloader ----
    implementation(libs.androidx.documentfile)
    // FFmpeg（LGPL-3.0，仅 arm64-v8a）：ffmpeg-kit-next 9.0.2。
    //
    // 这一条依赖让转换能力从「只能换容器」扩展到「真正的全格式转码」：
    //   - 视频 → MP4 / MKV / MOV / WebM / GIF / 动图 WebP
    //   - 音频 → MP3 / M4A / FLAC / WAV / OGG / OPUS
    //   - 任意容器互转（含 mkv 输出、remux 不重编码）
    //   - 图片格式批量转换、字幕格式转换
    //
    // 该 AAR 不来自 Maven Central（上游不发布预编译包），而是由
    // .github/workflows/ffmpeg-kit-next.yml 构建后经
    // tools/fetch-ffmpeg-kit-next.ps1 拉到 third_party/maven。
    implementation(libs.ffmpeg.kit.next)

    // ---- 原 core:ui（Compose + Miuix + Coil，全部 api 暴露给 :feature / :app） ----
    // BOM 必须是 api(platform(...))：合并后 :core 的 Compose/Miuix 依赖通过 api
    // 传递给 :parser / :feature / :app，而 libs.androidx.compose.* 这些库坐标
    // 不带版本号（版本由 BOM 提供）。若 BOM 只留在 implementation 里，
    // 下游解析 :core 的 api 依赖时会拿到空版本 —— 报
    // "Could not find androidx.compose.material3:material3:"。
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.graphics)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)

    // Miuix：全量 UI 组件、设置行、符号图标、玻璃材质、导航
    api(libs.miuix.ui)
    api(libs.miuix.preference)
    api(libs.miuix.icons.symbol)
    api(libs.miuix.nav)
    api(libs.miuix.glass)
    api(libs.miuix.blur)
    api(libs.miuix.squircle)
    api(libs.miuix.material)
    api(libs.coil.compose)
    api(libs.coil.network.okhttp)
    // 视频帧解码：本地 content:// 视频缩略图需要 VideoFrameDecoder
    api(libs.coil.video)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // ---- 测试 ----
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // JNI 集成测试需要设备：验证 loadLibrary / ABI 校验 / fd 传递 / 哈希一致性
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

// Rust 原生核心（libomni_native.so）的 Cargo 构建。
// 单独成文件：属于构建基础设施，与业务依赖声明分开；产物不提交 Git。
apply(from = "rust.gradle.kts")
