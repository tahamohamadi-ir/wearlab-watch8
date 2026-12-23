import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// One stable key for debug and release of both apps: an update never forces an uninstall (which would erase the data) and
// the Data Layer only connects apps with the same signature. The key lives outside the repo; see docs/signing.md.
val signing = Properties().apply {
    File(System.getProperty("user.home"), ".wearlab/keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    if (signing.containsKey("storeFile")) {
        val stable = signingConfigs.create("stable") {
            storeFile = File(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
        buildTypes.configureEach { signingConfig = stable }
    }
    namespace = "com.wearlab.watch.gateway"
    compileSdk = 35
    defaultConfig {
        // Must equal the watch app's applicationId: the Wearable Data Layer routes messages and
        // channels only between apps with the same package name and signing key.
        applicationId = "com.wearlab.watch"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":common"))
    implementation(libs.play.wearable)
    implementation(libs.coroutines.android)
}
