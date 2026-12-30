// Omni
//
// 工具链基线：
//   Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0（AGP 9 内置 Kotlin 编译，不再应用
//   org.jetbrains.kotlin.android / kotlin("jvm") —— 见 https://kotl.in/gradle/agp-built-in-kotlin）
//
// minSdk 33 是依赖下限（Miuix 0.9.5-rc08 的 miuix-blur 声明 minSdkVersion 33）；
// targetSdk 37 / compileSdk 37.2 / 仅中文 / arm64-v8a
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
