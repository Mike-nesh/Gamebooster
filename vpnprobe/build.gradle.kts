plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.thapp.gamebooster.vpnprobe"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.thapp.gamebooster.vpnprobe"
        // Disposable VPN probe must install on the app's full API 24-37 range.
        // Platform-specific network APIs in the probe are runtime-guarded.
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    // Disposable, debuggable clones with distinct Android UIDs for
    // physical mixed BLOCK/ALLOW/THROTTLE acceptance only. Existing
    // :vpnprobe:assembleDebug and its normal application ID are unchanged.
    buildTypes {
        create("mixedAllow") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".laballow"
            isDebuggable = true
        }
        create("mixedBlock") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".labblock"
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
