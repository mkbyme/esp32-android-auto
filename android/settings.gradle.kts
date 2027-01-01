pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\.MuntashirAkon.*") } } // chỉ cho thư viện adb
    }
}
rootProject.name = "esp-hud"
include(":core")
if (System.getenv("CORE_ONLY") == null) include(":app")
