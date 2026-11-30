import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "com.thapp.gamebooster.privileged"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        minSdk = 24
        // Export only Binder/Root boundary rules to the consuming app.
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures { aidl = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions.jvmTarget.set(JvmTarget.JVM_17) }

dependencies {
    api(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation("com.github.topjohnwu.libsu:core:6.0.0")
    implementation("com.github.topjohnwu.libsu:service:6.0.0")
    // No third-party ADB transport. Cryptographic primitives only:
    // SPAKE2 is an independently versioned crypto primitive (GPL-3.0;
    // verify redistribution obligations before a commercial release).
    implementation("com.github.Flyfish233:spake2-java:1.1.1")
    // API 30 lacks public platform TLS exporter; Conscrypt provides it.
    // Keep prebuilt 16 KiB ELF aligned across all APK ABIs (2.9.0+).
    implementation(libs.conscrypt.android)
    // X.509 generation for an AndroidKeyStore-encrypted portable TLS fallback.
    implementation(libs.okhttp.tls)
    implementation("com.squareup.okio:okio:3.17.0")
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
