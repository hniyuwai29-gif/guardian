plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Firebase plugin remains optional until
// google-services.json is added.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.sunny.guardian.parent"

    compileSdk = 36

    defaultConfig {
        applicationId = "com.sunny.guardian.parent"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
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

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.firebase.functions)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Firebase Task await() support — REQUIRED by
    // UsageReportRepository (kotlinx.coroutines.tasks.await).
    // :core declares it as implementation, so it is NOT
    // visible here transitively; it must be declared here.
    implementation(libs.kotlinx.coroutines.play.services)

    // QR generation only
    implementation("com.google.zxing:core:3.5.3")

    // Activity lifecycle
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")

    debugImplementation(libs.androidx.compose.ui.tooling)
}
