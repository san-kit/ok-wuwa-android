// The root engine process: entry point (ServerMain), IPC server and Android adapters for :engine.
// Packaged into the APK; launched by the app through `su` + `app_process`.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.okww.server"
    compileSdk = 36
    defaultConfig {
        minSdk = 30
        // the engine reports the app's version (gradle.properties) in its hello and state
        buildConfigField("String", "ENGINE_VERSION_NAME", "\"${providers.gradleProperty("okww.versionName").get()}\"")
        buildConfigField("int", "ENGINE_VERSION_CODE", providers.gradleProperty("okww.versionCode").get())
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
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":engine"))
    api(project(":rootsys"))
    api("org.opencv:opencv:4.12.0")
    api("com.microsoft.onnxruntime:onnxruntime-android:1.24.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
}
