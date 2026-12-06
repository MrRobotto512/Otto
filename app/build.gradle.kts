import java.util.Properties

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// A copy for other people carries no keys: build it with -PpublicBuild. Each person enters their own in Settings, Keys.
val publicBuild = project.hasProperty("publicBuild")
fun builtKey(name: String): String = if (publicBuild) "" else localProps.getProperty(name, "")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.cardash.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.cardash.app"
        minSdk = 26
        targetSdk = 34
        // raise both for every release: Android refuses an update whose versionCode is lower, and the updater compares versionName with the release tag
        versionCode = 5
        versionName = "0.5"
        // Kept out of source control: set tomtom.key in local.properties
        buildConfigField("String", "GEMINI_KEY", "\"${builtKey("gemini.key")}\"")
        // YouTube Data API key for "play the ... video": set youtube.key in local.properties. Blank = saved channels only.
        buildConfigField("String", "YOUTUBE_KEY", "\"${builtKey("youtube.key")}\"")
        buildConfigField("String", "TOMTOM_KEY", "\"${builtKey("tomtom.key")}\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // the health checks are replayed on a computer: Android calls they do not depend on return nothing there
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.maplibre.gl:android-sdk:11.5.2")
    // Offline speech recognition for the "Hey Otto" wake word
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    // QR scanner for entering a key: runs in Google Play services, so Otto needs no camera permission
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // the phone link: what the tablet and the Otto Companion phone app both speak
    implementation(project(":link"))
    // draws the pairing code for the phone to scan
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    // the real JSON reader, so vehicle packs are parsed in tests exactly as on the tablet
    testImplementation("org.json:json:20240303")
}
