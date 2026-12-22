plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    // 原 4 个 feature:* 的 namespace 是 ...feature.home / .download / .convert / .settings。
    // 合并后统一到 com.ashcrest.omni.feature。**Kotlin 包名未变**，
    // 子包仍是 com.ashcrest.omni.feature.home 等，import 与 Hilt 绑定全部原样有效。
    namespace = "com.ashcrest.omni.feature"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 36
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures { compose = true }
}

dependencies {
    implementation(libs.timber)
    // 原 4 个模块都通过 implementation 依赖 core:* 与 parser:parser-core。
    // 合并后 :feature 只需要 :core 与 :parser 两个项目依赖。
    implementation(project(":core"))
    implementation(libs.zxing.core)
    implementation(libs.zxing.embedded)
    implementation(project(":parser"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    // rememberLauncherForActivityResult + ActivityResultContracts.OpenDocumentTree
    // （转换设置页的自定义输出目录选择器）在 activity-compose 里，不是 lifecycle。
    implementation(libs.androidx.activity.compose)
    implementation(libs.coil.compose)
    implementation(libs.hilt.android)
    // hiltViewModel() 来自 androidx.hilt.lifecycle.viewmodel.compose，
    // 由 hilt-navigation-compose 提供（包名不带 navigation，容易误判为无用）。
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    ksp(libs.hilt.compiler)
    // 覆盖 dagger-compiler 传递的 2.3.21：其内置解析器最高只认元数据 2.4.0，
    // Kotlin 2.5.0 编译产物会触发 Hilt 的 Metadata 版本异常
    ksp(libs.kotlin.metadata.jvm)

    // 纯 JVM 单测（应用列表的过滤/排序逻辑不依赖 Android 框架）
    testImplementation(libs.junit)
}
