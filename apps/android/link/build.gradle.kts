plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.host39.morpheus.link"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 28 }
}

dependencies {
    implementation(libs.serialization.json)

    testImplementation(libs.junit)
}
