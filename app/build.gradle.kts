import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/*
 * Release signing. Either a git-ignored keystore.properties in the project root:
 *     storeFile=keystore/release.jks
 *     storePassword=...
 *     keyAlias=...
 *     keyPassword=...
 * or the environment variables OKWW_KEYSTORE, OKWW_KEYSTORE_PASSWORD, OKWW_KEY_ALIAS and OKWW_KEY_PASSWORD (CI).
 * Without either, release builds are signed with the local debug key, which is fine for installing your own build.
 */
val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(prop: String, env: String): String? = signingProps.getProperty(prop) ?: System.getenv(env)
val releaseStore = signingValue("storeFile", "OKWW_KEYSTORE")?.let { rootProject.file(it) }?.takeIf { it.exists() }

android {
    namespace = "com.okww.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.okww.android"
        minSdk = 30
        targetSdk = 35
        versionCode = providers.gradleProperty("okww.versionCode").get().toInt()
        versionName = providers.gradleProperty("okww.versionName").get()
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (releaseStore != null) create("release") {
            storeFile = releaseStore
            storePassword = signingValue("storePassword", "OKWW_KEYSTORE_PASSWORD")
            keyAlias = signingValue("keyAlias", "OKWW_KEY_ALIAS")
            keyPassword = signingValue("keyPassword", "OKWW_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            // The root engine is started through app_process and uses reflection on hidden
            // framework APIs, so keep the code un-obfuscated.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
            // Same key as release (when there is one) so debug and release builds install over each other.
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = false
    }

    packaging {
        jniLibs {
            // The engine runs inside app_process (root) and loads .so files by absolute path,
            // so they must be extracted to nativeLibraryDir on install.
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf("META-INF/*.kotlin_module", "META-INF/AL2.0", "META-INF/LGPL2.1")
        }
    }

    androidResources {
        // Large ONNX models: store uncompressed so they can be read quickly.
        noCompress += listOf("onnx")
    }

    testOptions {
        unitTests {
            // UI screenshot tests (Robolectric + Roborazzi) render the real resources.
            isIncludeAndroidResources = true
            all { test ->
                test.systemProperty("roborazzi.test.record", "true")
                test.systemProperty("roborazzi.record.filePathStrategy", "relativePathFromRoborazziContextOutputDirectory")
                test.systemProperty("roborazzi.output.dir", rootProject.file("devshots/ui").absolutePath)
                test.maxHeapSize = "3g"
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Release APK under a versioned name in dist/: ./gradlew :app:distApk -> dist/OK-WUWA-<version>.apk
tasks.register<Copy>("distApk") {
    description = "Builds the release APK and copies it to dist/ with the version in its name."
    group = "distribution"
    dependsOn("assembleRelease")
    val version = providers.gradleProperty("okww.versionName")
    from(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    into(rootProject.layout.projectDirectory.dir("dist"))
    rename { "OK-WUWA-${version.get()}.apk" }
}

dependencies {
    // Root engine process code (+ :engine, :rootsys, OpenCV, ONNX Runtime) packaged into this APK.
    implementation(project(":server"))

    // Kotlin
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation("junit:junit:4.13.2")
    // UI screenshots on the JVM (no device needed): ./gradlew :app:testDebugUnitTest --tests '*UiShots*'
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.84.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.84.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // UI
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-service:2.9.4")
}
