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

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Omni"

include(":app")

include(":core:common")
include(":core:ui")
include(":core:network")
include(":core:datastore")
include(":core:database")
include(":core:downloader")
include(":core:system")
include(":core:converter")

include(":parser:parser-core")
include(":parser:parser-douyin")
include(":parser:parser-kuaishou")
include(":parser:parser-bilibili")
include(":parser:parser-xiaohongshu")
include(":parser:parser-weibo")
include(":parser:parser-netease")
include(":parser:parser-toutiao")
include(":parser:parser-pipixia")
include(":parser:parser-pipigaoxiao")
include(":parser:parser-zuiyou")
include(":parser:parser-doubao")
include(":parser:parser-jimeng")
include(":parser:parser-youtube")
include(":parser:parser-x")
include(":parser:parser-instagram")

include(":feature:feature-home")
include(":feature:feature-download")
include(":feature:feature-convert")
include(":feature:feature-settings")
