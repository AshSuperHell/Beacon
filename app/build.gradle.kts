import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("com.google.devtools.ksp")
}

val localSecrets = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

fun secret(name: String, fallback: String = ""): String =
    (localSecrets.getProperty(name) ?: fallback).replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "cn.beacon"
    // ADK 2.2.0's Android artifacts require compiling against API 37.
    compileSdk = 37
    defaultConfig {
        applicationId = "cn.beacon.study"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "0.8.0"
        buildConfigField("String", "DEEPSEEK_API_KEY", "\"${secret("deepseek.api.key")}\"")
        buildConfigField("String", "DEEPSEEK_BASE_URL", "\"${secret("deepseek.base.url", "https://api.deepseek.com")}\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            if (keystoreProps.isNotEmpty()) signingConfig = signingConfigs.getByName("release")
        }
    }
    packaging {
        // ADK and its Google dependencies ship overlapping licence, index and signature files.
        resources.excludes += setOf(
            "META-INF/AL2.0",
            "META-INF/LGPL2.1",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/INDEX.LIST",
            "META-INF/DEPENDENCIES",
            "META-INF/*.SF",
            "META-INF/*.DSA",
            "META-INF/*.RSA",
            "META-INF/versions/**/module-info.class",
            "module-info.class",
        )
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":icons"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    ksp("androidx.room:room-compiler:2.8.5")

    // Google ADK (Kotlin). The OpenAI-compatible model client talks to DeepSeek's endpoint.
    implementation("com.google.adk:google-adk-kotlin-core:2.2.0")
    implementation("com.google.adk:google-adk-kotlin-integrations-openai:2.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
