plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.host39.morpheus.wear"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.host39.morpheus.wear"
        // Wear OS 3.
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        // The ones that the sleep rules are built for. Many watches are 32 bit.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    sourceSets { named("main") { res.directories.add("../brand") } }
}

dependencies {
    implementation(project(":link"))
    implementation(project(":recorder"))
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.concurrent)
    implementation(libs.core)
    implementation(libs.coroutines)
    implementation(libs.lifecycle.runtime)
    implementation(libs.protolayout)
    implementation(libs.serialization.json)
    implementation(libs.tiles)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.ongoing)

    testImplementation(libs.junit)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.test.runner)
    debugImplementation(libs.compose.ui.test.manifest)
}
