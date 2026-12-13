plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "ui.feice.mochi.icons"
    compileSdk = 36
    defaultConfig { minSdk = 23 }
    sourceSets["main"].setRoot("../../mochi-compose/mochi-icons/src/main")
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    api(project(":mochi"))
    implementation(platform(libs.androidx.compose.bom))
}
