plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.ndiaye.voicecam.audio"
    compileSdk = 35
    defaultConfig {
        minSdk = 34
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources { noCompress += listOf("onnx") }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api(project(":core:domain"))
    implementation(project(":core:app"))
    implementation(libs.coroutines.android)
    implementation(libs.vosk)
    implementation(libs.jna) { artifact { type = "aar" } }
    implementation(libs.onnxruntime)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
}
