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

    // 主题的 JVM 单测（MonetGlassThemeTest）。
    // 只需要 Compose Runtime + JUnit：测试手写 Recomposer 驱动最小组合，
    // 不引 Robolectric（它要下载 android-all jar 并按 SDK 版本起沙箱，
    // 对「验证 CompositionLocal 是否下发」这件事是纯负担且更易碎）。
    // 真实壁纸取色仍需真机验证，见测试类 KDoc。
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
