// Root/shell-process system layer: screen capture through a mirrored virtual display and
// input injection through InputManager, using hidden framework APIs (approach from scrcpy,
// Apache-2.0, https://github.com/Genymobile/scrcpy).
// Written in plain Java so it can also be dexed standalone (no Kotlin stdlib) for on-device tests.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.okww.rootsys"
    compileSdk = 36
    defaultConfig {
        minSdk = 30
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
