plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.baseline.coach"
    compileSdk = 36
    defaultConfig {
        // "./gradlew assembleDebug -Pside" builds a second app that installs next to the real one, for trying things out without touching recordings.
        applicationId = if (project.hasProperty("side")) "com.baseline.coach.side" else "com.baseline.coach"
        minSdk = 29; targetSdk = 36
        versionCode = 4; versionName = "0.3.1"
    }
    buildFeatures { compose = true }
// Android runs debuggable apps without its optimiser, several times slower. "-Pfast" keeps the test tools but lets it work at full speed.
    buildTypes { debug { isDebuggable = !project.hasProperty("fast") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests.all { it.testLogging { showStandardStreams = true } } }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-ui:1.7.1")
    // Bundled model: works offline, nothing is uploaded.
    implementation("com.google.mlkit:pose-detection:18.0.0-beta5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
