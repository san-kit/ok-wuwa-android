// Development-only container APK for the root engine: lets the engine be pushed and started over adb
// (CLASSPATH=<this apk> app_process ...) without building/installing the UI app. Never installed.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.okww.enginedev"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.okww.enginedev"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "dev"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    sourceSets["main"].assets.srcDirs("../app/src/main/assets")
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += setOf("META-INF/*.kotlin_module", "META-INF/AL2.0", "META-INF/LGPL2.1") }
    }
    androidResources { noCompress += listOf("onnx") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":server"))
}
