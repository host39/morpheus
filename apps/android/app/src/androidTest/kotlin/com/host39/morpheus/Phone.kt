package com.host39.morpheus

import android.Manifest
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileInputStream

/** Controls the phone around the app. */
object Phone {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    val app: MorpheusApplication
        get() = instrumentation.targetContext.applicationContext as MorpheusApplication

    fun allowNotifications() =
        instrumentation.uiAutomation.grantRuntimePermission(
            app.packageName,
            Manifest.permission.POST_NOTIFICATIONS,
        )

    fun allowMicrophone() =
        instrumentation.uiAutomation.grantRuntimePermission(
            app.packageName,
            Manifest.permission.RECORD_AUDIO,
        )

    fun setDarkTheme(dark: Boolean) = run("cmd uimode night ${if (dark) "yes" else "no"}")

    fun allowUsageAccess() = run("appops set ${app.packageName} GET_USAGE_STATS allow")

    fun turnScreenOff() = run("input keyevent KEYCODE_SLEEP")

    fun unlock() {
        run("input keyevent KEYCODE_WAKEUP")
        run("wm dismiss-keyguard")
    }

    /** Gradle copies the pictures to the computer, so that a person can look at them. */
    fun takeScreenshot(name: String) {
        val folder =
            InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        // The picture shows the screen, which is a few frames behind the app.
        instrumentation.uiAutomation.waitForIdle(300, 5_000)
        val picture = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use {
            picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun run(command: String) {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        // The command has ended once its output has.
        output.use { FileInputStream(it.fileDescriptor).bufferedReader().forEachLine {} }
    }
}
