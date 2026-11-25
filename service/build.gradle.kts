plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.ndiaye.voicecam.service"
    compileSdk = 35
    defaultConfig {
        minSdk = 34
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api(project(":core:domain"))
    api(project(":core:app"))
    api(project(":audio"))
    api(project(":camera:samsung"))
    api(project(":system:shizuku"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
}
