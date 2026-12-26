import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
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
        versionCode = 13
        versionName = "0.10.0"
    }
    // Screens, charts and the model are shared with the Windows app (see docs/desktop.md).
    sourceSets["main"].kotlin.srcDir("../shared/src/main/kotlin")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(project(":common"))
    implementation(libs.play.wearable)
    implementation(libs.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

tasks.withType<Test>().configureEach {
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8") // non-ASCII project folder
    // Screens are drawn to build/shots for a visual check: gradlew :phone-gateway:testDebugUnitTest --tests "*Shots*"
    systemProperty("roborazzi.test.record", "true")
    systemProperty("robolectric.graphicsMode", "NATIVE")
    maxHeapSize = "2g"
}
