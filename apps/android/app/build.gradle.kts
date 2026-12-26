plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val ciDebugKeystore = providers.environmentVariable("MORPHEUS_CI_DEBUG_KEYSTORE")

android {
    namespace = "com.host39.morpheus"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.host39.morpheus"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        // The 32 bit libraries are for watches.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    if (ciDebugKeystore.isPresent) {
        val ciSigning =
            signingConfigs.getByName("debug").apply {
                storeFile = file(ciDebugKeystore.get())
                storeType = "JKS"
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        buildTypes.getByName("debug") { signingConfig = ciSigning }
    }
    buildFeatures { compose = true }
    // Fonts and icons that the watch shows too.
    sourceSets { named("main") { res.directories.add("../brand") } }
}

// CI builds this only after the regular debug APK, with the same signing key.
if (providers.gradleProperty("playFreeUpgradeTest").isPresent) {
    androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) { variant ->
        variant.outputs.forEach { output -> output.versionCode.set(output.versionCode.get() + 1) }
    }
}

dependencies {
    implementation(project(":link"))
    implementation(project(":recorder"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.camera.camera2)
    implementation(libs.camera.view)
    implementation(libs.core)
    implementation(libs.coroutines)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.litert) {
        // Only fetches models through Google Play. The app brings its own.
        exclude(group = "com.google.android.play")
    }
    implementation(libs.zxing)

    testImplementation(libs.junit)
    testImplementation(libs.test.coroutines)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.test.runner)
    debugImplementation(libs.compose.ui.test.manifest)
}
