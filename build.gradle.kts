// Top-level build file where you can add configuration options common to all sub-projects/modules.
// 工具链版本（AGP / Kotlin）在 settings.gradle.kts 的 pluginManagement 中声明，
// 依赖库版本在 app/build.gradle.kts 顶部统一维护。

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
