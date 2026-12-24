// 插件版本统一在这里声明（AGP / Kotlin），子模块只写插件 id，不再重复版本号。
pluginManagement {
    repositories {
        // 官方源优先：阿里云镜像对部分新构件（如 essenty 的 -android 构件）同步不全，
        // 放在前面会出现「POM 找得到、AAR 找不到」的直接失败，而不是回退到下一个仓库
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.aliyun.com/nexus/content/groups/public/")
        maven("https://www.jitpack.io")
    }
    plugins {
        id("com.android.application") version "9.5.3"
        // Kotlin 2.0+ 的 Compose 编译器插件；声明后会通过 KGP BOM 将 AGP 内置 Kotlin 对齐到同一版本
        id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://maven.aliyun.com/nexus/content/groups/public/")
        maven("https://www.jitpack.io")
    }
}

rootProject.name = "SLK2MP3"
include(":app")
