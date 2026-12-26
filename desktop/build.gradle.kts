import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// WearLab for Windows: reads a backup of the phone app and shows it with the phone's own screens and analysis. See docs/desktop.md.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

sourceSets["main"].kotlin.srcDirs("../shared/src/main/kotlin", "../common/src/main/java")
sourceSets["main"].resources.srcDir("../phone-gateway/src/main/assets") // the sample

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.org.json)
    implementation(libs.coroutines.swing)
    testImplementation(libs.junit)
}

tasks.withType<Test>().configureEach { jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8"); maxHeapSize = "2g" }

compose.desktop.application {
    mainClass = "com.wearlab.watch.phone.DesktopKt"
    jvmArgs += listOf("-Xmx1500m", "-Dfile.encoding=UTF-8")
    nativeDistributions {
        targetFormats(TargetFormat.Msi)
        packageName = "WearLab"
        packageVersion = "0.10.0"
        description = "WearLab for Windows"
        vendor = "WearLab"
        windows { iconFile.set(project.file("wearlab.ico")); perUserInstall = true; menu = true; shortcut = true; dirChooser = true; upgradeUuid = "5b1f7c0e-6f0a-4a57-9b52-3a5d1c7e9f21" }
    }
}
