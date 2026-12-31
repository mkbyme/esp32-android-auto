pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "esp-hud"
include(":core")
if (System.getenv("CORE_ONLY") == null) include(":app")
