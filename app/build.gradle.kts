// RUTA EXACTA: app/build.gradle.kts
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Properties as JavaProperties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.detekt)
}

// Firebase is opt-in until the real project configuration is installed.
val crashlyticsEnabled = providers.gradleProperty("ENABLE_CRASHLYTICS").orNull == "true"
if (crashlyticsEnabled) {
    require(file("google-services.json").isFile) {
        "ENABLE_CRASHLYTICS requires app/google-services.json."
    }
    pluginManager.apply("com.google.gms.google-services")
    pluginManager.apply("com.google.firebase.crashlytics")
}

val releaseProperties = JavaProperties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun releaseSetting(name: String): String = providers.gradleProperty(name).orNull
    ?: releaseProperties.getProperty(name, "")
fun buildConfigString(value: String): String = "\"" + value
    .replace("\\", "\\\\").replace("\"", "\\\"")
    .replace("\n", "\\n").replace("\r", "\\r") + "\""

val releaseSha = releaseSetting("EXPECTED_RELEASE_SHA256")
val releaseAdAppId = releaseSetting("ADMOB_APPLICATION_ID")
val releaseAdUnitId = releaseSetting("ADMOB_REWARDED_AD_UNIT_ID")
val rewardsApi = releaseSetting("REWARDS_API_BASE_URL")
val rewardsPublicKey = releaseSetting("REWARDS_RECEIPT_PUBLIC_KEY")
val integrityProject = releaseSetting("PLAY_INTEGRITY_CLOUD_PROJECT_NUMBER")
// Certification is deliberately OFF until protocol coverage and Android
// device evidence exist. Neither successful compilation nor debug builds
// grant a production VPN transport capability.
val hybridProtocolValidated =
    releaseSetting("VPN_HYBRID_PROTOCOL_COVERAGE_VALIDATED") == "true"
val hybridDeviceValidated =
    releaseSetting("VPN_HYBRID_INSTRUMENTED_DEVICE_VALIDATED") == "true"

android {
    namespace = "com.thapp.gamebooster"
    // Android 7 (API 24) remains the installation minimum.
    // API 37 targeting is enabled for CI; device acceptance is still required
    // before publishing, especially for ADB LAN and VPN behavior.
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.thapp.gamebooster"
        minSdk = 24
        targetSdk = 37
        versionCode = 5
        versionName = "1.2.1"

        buildConfigField("String", "EXPECTED_RELEASE_SHA256", buildConfigString(releaseSha))
        buildConfigField("String", "REWARDS_API_BASE_URL", buildConfigString(rewardsApi))
        buildConfigField("String", "REWARDS_RECEIPT_PUBLIC_KEY", buildConfigString(rewardsPublicKey))
        buildConfigField("String", "PLAY_INTEGRITY_CLOUD_PROJECT_NUMBER", buildConfigString(integrityProject))
        buildConfigField("boolean", "VPN_HYBRID_PROTOCOL_VALIDATED", hybridProtocolValidated.toString())
        buildConfigField("boolean", "VPN_HYBRID_DEVICE_VALIDATED", hybridDeviceValidated.toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            manifestPlaceholders["admobApplicationId"] = "ca-app-pub-3940256099942544~3347511713"
            buildConfigField("String", "ADMOB_REWARDED_AD_UNIT_ID", buildConfigString("ca-app-pub-3940256099942544/5224354917"))
            // Opt-in shrinker acceptance test: no production credentials or signing required.
            // Normal debug builds remain unminified for instrumentation and diagnosis.
            if (providers.gradleProperty("VERIFY_DEBUG_R8").orNull == "true") {
                isMinifyEnabled = true
                proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "src/main/keepRules/rules.keep",
                )
            }
        }
        release {
            manifestPlaceholders["admobApplicationId"] = releaseAdAppId
            buildConfigField("String", "ADMOB_REWARDED_AD_UNIT_ID", buildConfigString(releaseAdUnitId))
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "src/main/keepRules/rules.keep",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
    }

    buildFeatures {
        aidl = true
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            merges += "META-INF/services/kotlinx.coroutines.CoroutineExceptionHandler"
            merges += "META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory"
        }
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":core"))
    implementation(project(":privileged"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.material3.window.sizes)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.play.services.ads)
    implementation(libs.user.messaging.platform)
    implementation(libs.google.play.integrity)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    // Override the older Espresso transitively brought by Compose UI Test.
    testImplementation(libs.androidx.espresso.core)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    // Test-only ephemeral local TLS server: no production crypto dependency.
    androidTestImplementation(libs.okhttp.tls)
    androidTestImplementation(libs.conscrypt.android)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    if (crashlyticsEnabled) {
        implementation(platform("com.google.firebase:firebase-bom:34.4.0"))
        implementation("com.google.firebase:firebase-crashlytics")
        implementation("com.google.firebase:firebase-crashlytics-ndk")
    }

    debugImplementation(libs.androidx.compose.ui.tooling)
    // Compose UI tests need the coroutine-test service in the target debug class loader.
    debugImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Gradle's externalNativeBuild does not package executable targets.
// Generate audited per-ABI ELF assets via an AGP variant asset producer.
abstract class GenerateGbDaemonAssets @Inject constructor(
    private val commands: ExecOperations,
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeSource: DirectoryProperty
    @get:Input abstract val sdkPath: Property<String>
    @get:Input abstract val nativeBuildType: Property<String>
    @get:Input abstract val minAndroidApi: Property<Int>
    @get:Input abstract val pinnedNdkVersion: Property<String>
    @get:Input abstract val pinnedCmakeVersion: Property<String>
    @get:Internal abstract val cmakeWorkDirectory: DirectoryProperty
    @get:OutputDirectory abstract val assetsDirectory: DirectoryProperty

    @TaskAction
    fun crossCompileAndPackage() {
        val sdk = File(sdkPath.get())
        val cmakeDir = File(sdk, "cmake/${pinnedCmakeVersion.get()}/bin")
        val executableExtension =
            if (System.getProperty("os.name").startsWith("Windows", true)) ".exe" else ""
        val cmake = File(cmakeDir, "cmake$executableExtension")
        val ninja = File(cmakeDir, "ninja$executableExtension")
        val toolchain = File(
            sdk, "ndk/${pinnedNdkVersion.get()}/build/cmake/android.toolchain.cmake")
        require(cmake.isFile && ninja.isFile && toolchain.isFile) {
            "Missing pinned CMake/NDK components (CMake " +
                "${pinnedCmakeVersion.get()}, NDK ${pinnedNdkVersion.get()})."
        }
        val output = assetsDirectory.get().asFile
        if (output.exists()) require(output.deleteRecursively()) {
            "Cannot reset generated daemon asset directory."
        }
        require(output.mkdirs()) { "Cannot create generated daemon assets." }
        val manifest = StringBuilder("format=GBD1\nminSdk=${minAndroidApi.get()}\n")
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")) {
            val buildFolder = File(cmakeWorkDirectory.get().asFile, abi)
            require(buildFolder.isDirectory || buildFolder.mkdirs()) {
                "Cannot create CMake directory for $abi."
            }
            commands.exec {
                commandLine(
                    cmake.absolutePath,
                    "-S", nativeSource.get().asFile.absolutePath,
                    "-B", buildFolder.absolutePath, "-G", "Ninja",
                    "-DCMAKE_TOOLCHAIN_FILE=${toolchain.absolutePath}",
                    "-DCMAKE_MAKE_PROGRAM=${ninja.absolutePath}",
                    "-DANDROID_ABI=$abi",
                    "-DANDROID_PLATFORM=android-${minAndroidApi.get()}",
                    "-DANDROID_STL=c++_static",
                    "-DCMAKE_BUILD_TYPE=${nativeBuildType.get()}",
                    "-DGB_BUILD_TESTS=OFF",
                    "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
                )
            }
            commands.exec {
                commandLine(cmake.absolutePath, "--build", buildFolder.absolutePath,
                    "--target", "gb_masterd", "--parallel", "2")
            }
            val executable = File(buildFolder, "gb_masterd")
            require(executable.isFile && executable.length() in 1..(32L * 1024 * 1024)) {
                "NDK did not emit a bounded Android executable for $abi."
            }
            val header = ByteArray(20)
            executable.inputStream().use { input ->
                require(input.read(header) == header.size) {
                    "Truncated ELF header for $abi."
                }
            }
            val elfType = (header[16].toInt() and 0xff) or
                ((header[17].toInt() and 0xff) shl 8)
            val elfClass = if (abi == "arm64-v8a" || abi == "x86_64") 2 else 1
            val elfMachine = when (abi) {
                "arm64-v8a" -> 183
                "armeabi-v7a" -> 40
                "x86_64" -> 62
                "x86" -> 3
                else -> error("Unsupported ABI: $abi")
            }
            val machine = (header[18].toInt() and 0xff) or
                ((header[19].toInt() and 0xff) shl 8)
            require(header[0] == 0x7f.toByte() &&
                header[1] == 'E'.code.toByte() &&
                header[2] == 'L'.code.toByte() &&
                header[3] == 'F'.code.toByte() &&
                header[4] == elfClass.toByte() &&
                header[5] == 1.toByte() && elfType == 3 &&
                machine == elfMachine) {
                "Unexpected ELF class or architecture for $abi."
            }
            val asset = File(output, "gamebooster-daemon-v2/$abi/gb_masterd")
            require(asset.parentFile.isDirectory || asset.parentFile.mkdirs())
            executable.copyTo(asset, overwrite = true)
            val digest = MessageDigest.getInstance("SHA-256")
            asset.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    digest.update(buffer, 0, size)
                }
            }
            val sha = digest.digest().joinToString("") {
                "%02x".format(it.toInt() and 0xff)
            }
            manifest.append("sha256.$abi=$sha\nsize.$abi=${asset.length()}\n")
        }
        File(output, "gamebooster-daemon-v2/manifest.properties")
            .writeText(manifest.toString(), Charsets.US_ASCII)
    }
}

val gameboosterSdkPath = providers.provider {
    val sdkProperty = rootProject.file("local.properties")
    val fromLocal = JavaProperties().apply {
        if (sdkProperty.isFile) sdkProperty.inputStream().use { load(it) }
    }.getProperty("sdk.dir")
    System.getenv("ANDROID_HOME")?.takeIf(String::isNotBlank)
        ?: System.getenv("ANDROID_SDK_ROOT")?.takeIf(String::isNotBlank)
        ?: fromLocal?.takeIf(String::isNotBlank)
        ?: error("Android SDK not found. Configure sdk.dir in local.properties.")
}

androidComponents {
    onVariants(selector().all()) { variant ->
        val variantName = variant.name
        val taskName = "generate${variantName.replaceFirstChar { it.uppercaseChar() }}GbDaemonAssets"
        val generator = tasks.register<GenerateGbDaemonAssets>(taskName) {
            nativeSource.set(rootProject.layout.projectDirectory.dir("native"))
            sdkPath.set(gameboosterSdkPath)
            pinnedNdkVersion.set("28.2.13676358")
            pinnedCmakeVersion.set("3.22.1")
            minAndroidApi.set(24)
            nativeBuildType.set(
                if (variant.buildType == "release") "Release" else "Debug")
            cmakeWorkDirectory.set(
                layout.buildDirectory.dir("generated/nativeDaemonCMake/$variantName"))
            assetsDirectory.set(
                layout.buildDirectory.dir("generated/assets/gbDaemon/$variantName"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            generator, GenerateGbDaemonAssets::assetsDirectory)
    }
}

// Robolectric SDK 37 on JDK 21: test JVM-only access for its FileDescriptor interceptor.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
}

tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

val validateReleaseConfiguration by tasks.registering {
    doLast {
        val backendUri = runCatching { URI(rewardsApi) }.getOrNull()
        require(
            backendUri?.scheme == "https" && !backendUri.host.isNullOrBlank() &&
                    backendUri.userInfo == null && backendUri.query == null && backendUri.fragment == null &&
                    backendUri.path in listOf("", "/") && !rewardsApi.contains("CONFIGURAR"),
        ) {
            "Configure REWARDS_API_BASE_URL with your deployed HTTPS Worker origin."
        }
        require(integrityProject.toLongOrNull()?.let { it > 0L } == true) {
            "Configure PLAY_INTEGRITY_CLOUD_PROJECT_NUMBER."
        }
        require(
            runCatching {
                val bytes = Base64.getDecoder().decode(rewardsPublicKey)
                val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes))
                (key as RSAPublicKey).modulus.bitLength() >= 2048
            }.getOrDefault(false),
        ) { "Configure REWARDS_RECEIPT_PUBLIC_KEY with the generated public key." }
        require(Regex("[A-Fa-f0-9]{64}").matches(releaseSha.replace(":", ""))) {
            "Configure EXPECTED_RELEASE_SHA256 with the production signing certificate."
        }
        require(
            Regex("ca-app-pub-[0-9]{16}~[0-9]{10}").matches(releaseAdAppId) &&
                    !releaseAdAppId.startsWith("ca-app-pub-3940256099942544"),
        ) {
            "Configure ADMOB_APPLICATION_ID with a production AdMob application ID."
        }
        require(
            Regex("ca-app-pub-[0-9]{16}/[0-9]{10}").matches(releaseAdUnitId) &&
                    !releaseAdUnitId.startsWith("ca-app-pub-3940256099942544"),
        ) {
            "Configure ADMOB_REWARDED_AD_UNIT_ID with a production rewarded ad unit."
        }
    }
}
// Release source-only guard. Runs ONLY when a future authorized release
// build is invoked; editing this project never runs Gradle or Android tools.
val validateReleaseBoundaries by tasks.registering {
    doLast {
        val manifest = file("src/main/AndroidManifest.xml")
            .readText(Charsets.UTF_8)
        val appScript = file("build.gradle.kts").readText(Charsets.UTF_8)
        val privilegedScript = project(":privileged")
            .file("build.gradle.kts").readText(Charsets.UTF_8)
        val catalog = rootProject.file("gradle/libs.versions.toml")
            .readText(Charsets.UTF_8)
        val propertiesText = rootProject.file("gradle.properties")
            .readText(Charsets.UTF_8)
        require(!manifest.contains("rikka.shizuku.ShizukuProvider") &&
            !manifest.contains("moe.shizuku.privileged.api")) {
            "Release must not expose a Shizuku provider or package query."
        }
        // Build this token from parts so the guard does not match its
        // own source text inside app/build.gradle.kts.
        val bannedDependency = "implementation(" + "libs.shizuku."
        require(!appScript.contains(bannedDependency) &&
            !privilegedScript.contains(bannedDependency) &&
            !catalog.contains("dev.rikka.shizuku")) {
            "Shizuku SDK dependency is not permitted in the production APK."
        }
        val appRules = file("src/main/keepRules/rules.keep")
        val privilegedRules = project(":privileged").file("consumer-rules.pro")
        require(appRules.isFile && privilegedRules.isFile) {
            "Scoped R8 rules for app and privileged AIDL are required."
        }
        require(privilegedRules.readText().contains("ICommandService") &&
            privilegedRules.readText().contains("TypedRootService")) {
            "Root Binder contract was not protected by consumer rules."
        }
        require(!propertiesText.contains("android.enableR8.fullMode=false") &&
            !propertiesText.contains("android.r8.optimizedResourceShrinking=false") &&
            !propertiesText.contains("android.r8.strictFullModeForKeepRules=false")) {
            "Do not globally disable or relax R8 for release."
        }
        val activeSources = listOf(
            file("src/main/java"),
            project(":privileged").file("src/main/java"),
        )
        val leaked = activeSources.asSequence()
            .filter { it.isDirectory }
            .flatMap { it.walkTopDown().filter { f ->
                f.isFile && (f.extension == "kt" || f.extension == "java")
            }.asSequence() }
            .filter { f ->
                val source = f.readText(Charsets.UTF_8)
                source.contains("import rikka.shizuku.") ||
                    source.contains("import moe.shizuku.")
            }.map { it.path }.toList()
        require(leaked.isEmpty()) {
            "Direct Shizuku SDK imports remain: ${leaked.joinToString()}"
        }
    }
}
// Static policy surface guard: passing it does NOT imply Play Console approval.
// Play declarations, user-consent video and device tests still require human review.
val validatePlayPolicyContracts by tasks.registering {
    doLast {
        val manifest = file("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        val accessibility = file("src/main/res/xml/gb2_accessibility_service.xml")
            .readText(Charsets.UTF_8)
        val tags = Regex("""(?s)<service\b[^>]*>""").findAll(manifest).map { it.value }.toList()
        val vpn = tags.singleOrNull { it.contains(".infrastructure.system_apis.LoopbackVpnFirewallService") }
        val assist = tags.singleOrNull { it.contains(".assist.GameAssistAccessibilityService") }
        require(vpn != null &&
            vpn.contains("""android:exported="true" """.trim()) &&
            vpn.contains("""android:permission="android.permission.BIND_VPN_SERVICE" """.trim())) {
            "VPN service must retain Android's BIND_VPN_SERVICE boundary."
        }
        require(assist != null &&
            assist.contains("""android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE" """.trim()) &&
            accessibility.contains("""android:canRetrieveWindowContent="false" """.trim()) &&
            accessibility.contains("""android:canPerformGestures="false" """.trim()) &&
            !accessibility.contains("""android:isAccessibilityTool="true" """.trim())) {
            "Accessibility scope or its protected service contract changed: review user disclosure."
        }
        val foregroundCount = tags.count { it.contains("""android:foregroundServiceType="specialUse" """.trim()) }
        val reasonCount = Regex("android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE")
            .findAll(manifest).count()
        require(foregroundCount > 0 && foregroundCount == reasonCount &&
            manifest.contains("android.permission.FOREGROUND_SERVICE_SPECIAL_USE")) {
            "All specialUse foreground services need an explicit in-manifest reason and permission."
        }
        require(listOf("QUERY_ALL_PACKAGES", "MANAGE_EXTERNAL_STORAGE", "REQUEST_INSTALL_PACKAGES")
            .none { manifest.contains("android.permission.$it") }) {
            "A newly sensitive package/storage permission requires explicit policy review."
        }
        val extraction = file("src/main/res/xml/data_extraction_rules.xml").readText(Charsets.UTF_8)
        require(!extraction.contains("gb_local_vip_v1") &&
            !extraction.contains("adb") && !extraction.contains("receipt")) {
            "Do not include local trust material in cross-device backup."
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    dependsOn(validateReleaseConfiguration, validateReleaseBoundaries, validatePlayPolicyContracts)
}

// Detekt remains active; permit stable package identifiers.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("detekt.yml"))
    // Existing findings are tracked individually; new or changed findings fail CI.
    // Do not switch ignoreFailures on or disable analysis while paying down debt.
    baseline = file("detekt-baseline.xml")
}
