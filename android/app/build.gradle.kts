plugins { id("com.android.application"); kotlin("android") }

// CI đặt VERSION_NAME theo tag; 1.2.3 -> versionCode 10203
val appVersion = System.getenv("VERSION_NAME") ?: "1.0.0"
val keystore: String? = System.getenv("KEYSTORE_FILE")

android {
    namespace = "espauto.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "espauto.hud"; minSdk = 29; targetSdk = 35
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        versionCode = appVersion.split(".").fold(0) { a, p -> a * 100 + p.toInt() }; versionName = appVersion
    }
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore); storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "esphud"; keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
        buildTypes.getByName("release") { signingConfig = signingConfigs.getByName("release") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true; aidl = true; viewBinding = true }
    buildTypes.getByName("debug") { applicationIdSuffix = ".debug" } // cài song song với bản phát hành
    lint { checkReleaseBuilds = false }
}
dependencies {
    implementation(project(":core"))
    implementation("com.google.android.material:material:1.13.0")
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1") // nối gỡ lỗi Wi-Fi của chính máy này
    implementation("org.conscrypt:conscrypt-android:2.5.3")
}
