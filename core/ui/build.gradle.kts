plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.ashcrest.omni.core.ui"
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
    api(project(":core:common"))
    implementation(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.graphics)
    api(libs.androidx.compose.ui.tooling.preview)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)
    // 刻意**不引入** material-icons-extended：
    // 它把约 5000 个矢量图标全部编进 dex，实测让 debug APK 增加约 30 MB，
    // 而本项目的图标全部来自 Miuix 的 miuix-icons-symbol（变量字体，几百 KB）。
    // 需要 Material 图标时按需引入单个 `material-icons-core` 图标。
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
    implementation(libs.kotlinx.coroutines.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
