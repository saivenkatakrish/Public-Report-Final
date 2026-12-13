import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services") apply false
}

val testServer = providers.gradleProperty("publicReportServer").getOrElse("")
require(testServer.all { it.isLetterOrDigit() || it in ":/.-[]" }) { "Invalid test server address" }

val hostedServer = providers.gradleProperty("publicReportHostedServer").getOrElse("").trim().trimEnd('/')
if (hostedServer.isNotEmpty()) {
    val origin = URI(hostedServer)
    require(
        origin.scheme.equals("https", ignoreCase = true) &&
            origin.host != null && origin.userInfo == null &&
            origin.rawPath.isNullOrEmpty() && origin.query == null && origin.fragment == null &&
            (origin.port == -1 || origin.port in 1..65535),
    ) { "publicReportHostedServer must be an HTTPS origin, such as https://api.example.com" }
}

val liveServer = providers.gradleProperty("publicReportLiveVoiceServer").getOrElse("").trim().trimEnd('/')
if (liveServer.isNotEmpty()) {
    val origin = URI(liveServer)
    require(
        origin.scheme == "https" && origin.host != null && origin.userInfo == null &&
            origin.rawPath.isNullOrEmpty() && origin.query == null && origin.fragment == null &&
            (origin.port == -1 || origin.port in 1..65535),
    ) { "publicReportLiveVoiceServer must be an HTTPS origin" }
}

if (liveServer.isNotEmpty()) {
    require(file("google-services.json").isFile) {
        "Add the Firebase Android config to android/app/google-services.json before enabling Gemini Live."
    }
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "in.publicreport.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        if (providers.gradleProperty("publicReportSeparateApp").orNull == "true") {
    applicationIdSuffix = ".redesign"
}
        applicationId = "in.publicreport.app"
        minSdk = 23
        targetSdk = 35
        versionCode = 11
        versionName = "1.1"
        buildConfigField("String", "DEFAULT_SERVER", "\"$testServer\"")
        buildConfigField("String", "HOSTED_SERVER", "\"$hostedServer\"")
        buildConfigField("String", "GEMINI_LIVE_SERVER", "\"$liveServer\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("com.google.firebase:firebase-auth:24.0.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
}
