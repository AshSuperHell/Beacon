plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "ui.feice.mochi"
    compileSdk = 36
    defaultConfig { minSdk = 23 }
    sourceSets["main"].setRoot("../../mochi-compose/mochi-compose/src/main")
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.graphics)
    api(libs.androidx.compose.foundation)
    api(libs.kyant.capsule)
    implementation(libs.androidx.graphics.shapes)
    implementation(libs.kyant.backdrop)
    api(libs.kotlinx.collections.immutable)
    implementation(libs.materialkolor.utilities)
    implementation(libs.androidx.activity.compose)
}
