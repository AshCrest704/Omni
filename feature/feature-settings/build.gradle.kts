plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.ashcrest.omni.feature.settings"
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
    implementation(libs.androidx.core.ktx)
    implementation(libs.timber)
    implementation(project(":core:common"))
    implementation(project(":core:ui"))
    implementation(project(":core:network"))
    implementation(project(":core:datastore"))
    implementation(project(":core:database"))
    implementation(project(":core:downloader"))
    implementation(project(":core:system"))
    implementation(project(":parser:parser-core"))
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
    implementation(libs.kotlinx.serialization.json)
    ksp(libs.hilt.compiler)
    // 覆盖 dagger-compiler 传递的 2.3.21：其内置解析器最高只认元数据 2.4.0，
    // Kotlin 2.5.0 编译产物会触发 Hilt 的 Metadata 版本异常
    ksp(libs.kotlin.metadata.jvm)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
