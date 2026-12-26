import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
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
    namespace = "com.wearlab.watch"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.wearlab.watch"
        minSdk = 30
        targetSdk = 34
        versionCode = 13
        versionName = "0.10.0"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(files("libs/samsung-health-sensor-api-1.4.1.aar"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.activity.compose)
    implementation(project(":common"))
    implementation(libs.play.wearable)
    implementation(libs.coroutines.play)
    implementation(libs.coroutines.android)
    implementation(libs.health.services)
    implementation(libs.concurrent.futures)
    implementation(libs.guava)
    implementation(libs.tiles)
    implementation(libs.protolayout)
    implementation(libs.complications)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}

tasks.withType<Test>().configureEach {
    // The project folder name contains a non-ASCII dash; make the test JVM resolve it.
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8")
    // Screens are drawn to build/shots for a visual check: gradlew :watch-app:testDebugUnitTest --tests "*Shots*"
    systemProperty("roborazzi.test.record", "true")
    systemProperty("robolectric.graphicsMode", "NATIVE")
    maxHeapSize = "2g"
}
