plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.ashcrest.omni.core.converter"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 36
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures { compose = false }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.timber)
    api(project(":core:common"))
    api(project(":core:datastore"))
    // ConvertTaskDao 出现在 ConvertManager 的构造签名里，必须 api 暴露，
    // 否则 KSP 的 Hilt 处理步骤解析不到该类型
    api(project(":core:database"))
    implementation(project(":core:system"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // 覆盖 dagger-compiler 传递的 2.3.21：其内置解析器最高只认元数据 2.4.0，
    // Kotlin 2.5.0 编译产物会触发 Hilt 的 Metadata 版本异常
    ksp(libs.kotlin.metadata.jvm)

    // FFmpeg（LGPL-3.0，仅 arm64-v8a）
    //
    // 这一条依赖让转换能力从「只能换容器」扩展到「真正的全格式转码」：
    //   - 视频 → MP4 / MKV / MOV / WebM / GIF / 动图 WebP
    //   - 音频 → MP3 / M4A / FLAC / WAV / OGG / OPUS
    //   - 任意容器互转（含 mkv 输出、remux 不重编码）
    //   - 图片格式批量转换、字幕格式转换
    //
    // 代价：arm64 单 ABI 约 +15 MB（压缩后）。
    implementation(libs.ffmpeg.kit.full)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
