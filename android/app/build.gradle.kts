plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "espauto.app"
    compileSdk = 36
    defaultConfig { applicationId = "espauto.hud"; minSdk = 29; targetSdk = 35; versionCode = 1; versionName = "1.0" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    lint { checkReleaseBuilds = false }
}
dependencies { implementation(project(":core")) }
