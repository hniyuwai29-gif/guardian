plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.sunny.guardian.core"

    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

dependencies {
    // Firebase BOM
    api(platform(libs.firebase.bom))

    // Firebase services
    api(libs.firebase.auth)
    api(libs.firebase.firestore)
    api(libs.firebase.storage)
    api(libs.firebase.messaging)
    api(libs.firebase.functions)

    // Kotlin Coroutines
    api(libs.kotlinx.coroutines.core)

    // Firebase Task await() support
    implementation(libs.kotlinx.coroutines.play.services)
}
