pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // FFmpegKitNext 的 AAR：上游不发布预编译产物，本仓库 CI 自行构建后
        // 由 tools/fetch-ffmpeg-kit-next.ps1 落到这里（不入 git）。
        // 目录缺失时 Gradle 会静默跳过该仓库，随后在解析依赖时给出
        // 「Could not find com.arthenica:ffmpeg-kit-next:9.0.2」——此时按提示
        // 运行该脚本即可，报错信息里已写明来源。
        maven {
            name = "ffmpegKitNextLocal"
            url = uri(file("third_party/maven"))
        }
    }
}

rootProject.name = "Omni"

// 标准 5 模块结构（原 29 个 Gradle 模块合并而来）。
//
// **包名一律未变**：com.ashcrest.omni.core.* / .parser.* / .feature.* 的子包结构
// 与合并前完全一致，只是不再一一对应独立的 Gradle 模块。
//
// 依赖方向（单向，无环）：
//   :app → :feature → :parser → :core
//   :app → :parser / :core
//
// 关于 `com.ashcrest.omni.parser.core` 包为何物理位于 :core 模块：
//   :core 的 DownloadPlanner / MediaJob 以 MediaInfo / TrackVariant 作为**输入形态**，
//   原本通过 `api(project(":parser:parser-core"))` 引用；而 parser-core 又反向依赖
//   core:common / core:network。合并成两个模块后这会变成 :core ⇄ :parser 的循环依赖。
//   解法是把这个**纯数据契约包**下沉到 :core（它本来就只依赖 core:common /
//   core:network，是层级最低的一层），包名与源文件内容一行未改。
include(":app")
include(":core")
include(":parser")
include(":feature")

