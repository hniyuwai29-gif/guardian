import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

fun buildConfigString(name: String): String {
    val value = localProperties.getProperty(name, "")
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
    return "\"$value\""
}

android {
    namespace = "com.sunny.guardian.core"

    compileSdk = 36

    defaultConfig {
        minSdk = 26
        buildConfigField("String", "SUPABASE_URL", buildConfigString("supabase.url"))
        buildConfigField("String", "SUPABASE_ANON_KEY", buildConfigString("supabase.anonKey"))
    }

    buildFeatures { buildConfig = true }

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
    api(libs.firebase.messaging)
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.storage)
    implementation(libs.ktor.okhttp)

    // Kotlin Coroutines
    api(libs.kotlinx.coroutines.core)

    // Firebase Task await() support
    implementation(libs.kotlinx.coroutines.play.services)
}
