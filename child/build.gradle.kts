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
    namespace = "com.sunny.guardian.child"

    compileSdk = 36

    defaultConfig {
        applicationId = "com.sunny.guardian.child"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "1.12.0"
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

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    // CameraControl.enableTorch returns a Guava ListenableFuture; the class
    // must be on the compile classpath to call it.
    implementation("androidx.concurrent:concurrent-futures:1.2.0")
    implementation(libs.androidx.lifecycle.service)

    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Firebase Task await() support — REQUIRED by
    // UsageUploadWorker and LocationUploadWorker
    // (kotlinx.coroutines.tasks.await).
    // :core declares it as implementation, so it is NOT
    // visible here transitively; it must be declared here.
    implementation(libs.kotlinx.coroutines.play.services)

    implementation("com.google.mlkit:image-labeling:17.0.9")

    // Existing usage tracking
    implementation("androidx.work:work-runtime-ktx:2.11.0")

    // QR scanner
    implementation(
        "com.journeyapps:zxing-android-embedded:4.3.0"
    )

    // Location services
    implementation(
        "com.google.android.gms:play-services-location:21.3.0"
    )

    // Activity lifecycle
    implementation(
        "androidx.lifecycle:lifecycle-runtime-ktx:2.9.4"
    )

    debugImplementation(libs.androidx.compose.ui.tooling)
}
