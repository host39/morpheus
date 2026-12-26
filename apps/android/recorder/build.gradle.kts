plugins { alias(libs.plugins.android.library) }

android {
    namespace = "com.host39.morpheus.recorder"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 28 }
}

dependencies {
    api(project(":rules"))

    testImplementation(libs.junit)
}
