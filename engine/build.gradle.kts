// Pure Kotlin/JVM automation engine. It is compiled against the desktop OpenCV / ONNX Runtime
// Java APIs (identical class names to the Android AARs) so the very same code runs:
//   * on the phone inside the root engine process (Android AARs supply the classes at runtime)
//   * on a desktop JVM in :devtools for testing against screenshots.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly("org.openpnp:opencv:4.9.0-0")
    compileOnly("com.microsoft.onnxruntime:onnxruntime:1.24.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    // Custom Script tasks (JavaScript, interpreted mode: no bytecode generation, works on ART).
    implementation("org.mozilla:rhino:1.7.15.1")

    testImplementation(kotlin("test"))
    testImplementation("org.openpnp:opencv:4.9.0-0")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.24.3")
}

tasks.test {
    useJUnitPlatform()
    workingDir = rootProject.projectDir
    // manual profiling tests (e.g. TriggerMemoryTest) read -Dokww.* properties
    System.getProperties().filterKeys { it.toString().startsWith("okww.") }.forEach { (k, v) -> systemProperty(k.toString(), v) }
    System.getProperty("okww.memtest.xmx")?.let { maxHeapSize = it }
}
