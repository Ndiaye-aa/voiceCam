plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.ndiaye.voicecam"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.ndiaye.voicecam"
        minSdk = 34
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        // Aparelho único (Galaxy S25): só arm64. Corta as libs nativas de Vosk/ONNX das outras ABIs.
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        release {
            // Uso pessoal: assinatura debug é suficiente para instalar no S25.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":service"))
    implementation(libs.androidx.core)
    implementation(libs.coroutines.android)
    implementation(libs.shizuku.api)
}
