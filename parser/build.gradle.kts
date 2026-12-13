plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.ashcrest.omni.parser"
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
    implementation(libs.timber)
    // 原 parser-core 对 core:common / core:network 是 api 暴露（IParser 的
    // MediaType / Platform / HttpFetcher 出现在公开签名里），合并后仍然 api，
    // 否则下游（:core 的 DownloadPlanner、:feature、:app）解析不到这些类型。
    api(project(":core"))
    api(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.javax.inject)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // 覆盖 dagger-compiler 传递的 2.3.21：其内置解析器最高只认元数据 2.4.0，
    // Kotlin 2.5.0 编译产物会触发 Hilt 的 Metadata 版本异常
    ksp(libs.kotlin.metadata.jvm)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
