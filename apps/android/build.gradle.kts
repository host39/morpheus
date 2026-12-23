plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    // Sets the Kotlin version that the Android plugin's built-in Kotlin uses.
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ktfmt) apply false
}

subprojects {
    apply(plugin = "com.ncorti.ktfmt.gradle")
    configure<com.ncorti.ktfmt.gradle.KtfmtExtension> { kotlinLangStyle() }

    // The apps have to work on devices without Google Play, so nothing may bring its libraries in.
    plugins.withId("com.android.application") {
        configurations.configureEach {
            resolutionStrategy.eachDependency {
                val needsPlay =
                    requested.group.startsWith("com.google.android.gms") ||
                        requested.group.startsWith("com.google.android.play") ||
                        requested.group.startsWith("com.google.firebase")
                if (needsPlay) throw GradleException("${requested.module} needs Google Play")
            }
        }
    }
}
