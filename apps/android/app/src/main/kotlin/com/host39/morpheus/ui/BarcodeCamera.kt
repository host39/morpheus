package com.host39.morpheus.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.host39.morpheus.alarm.BarcodeReader
import com.host39.morpheus.alarm.Brightness
import java.util.concurrent.Executors

fun canUseCamera(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Picks the code that later stops the alarm. */
@Composable
fun BarcodeSetting(barcode: String?, onChange: (String) -> Unit) {
    val context = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    val askCamera =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            scanning = it
        }
    SettingRow(barcode?.let { "Code ${shorten(it)}" } ?: "No Code Chosen") {
        TextButton(
            onClick = {
                if (canUseCamera(context)) scanning = true
                else askCamera.launch(Manifest.permission.CAMERA)
            },
        ) {
            Text(if (barcode == null) "Scan" else "Change")
        }
    }
    if (scanning) {
        FullScreenDialog({ scanning = false }) {
            SkyScreen {
                Text("Scan The Code You Will Get Up For", color = SkyColors.Haze)
                Camera(Modifier.weight(1f)) {
                    scanning = false
                    onChange(it)
                }
                NightLink("Cancel") { scanning = false }
            }
        }
    }
}

/** Asks for the code [barcode], which waits somewhere away from the bed. */
@Composable
fun BarcodeScreen(
    title: String,
    barcode: String,
    onSolved: () -> Unit,
    onProblems: () -> Unit,
    links: @Composable RowScope.() -> Unit,
) {
    val canScan = canUseCamera(LocalContext.current)
    var wrong by remember { mutableStateOf(false) }
    // The camera may see the code again before the screen is gone.
    var solved by remember { mutableStateOf(false) }
    SkyScreen {
        Text(title, Modifier.padding(top = 24.dp), color = SkyColors.Haze)
        Text(
            "Scan Your Code",
            color = SkyColors.Cream,
            style = MaterialTheme.typography.headlineLarge,
        )
        Text(
            when {
                !canScan -> "Morpheus may not use the camera, so solve problems instead."
                wrong -> "That Is Another Code"
                else -> "It Ends With ${shorten(barcode)}"
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = SkyColors.Dawn,
            textAlign = TextAlign.Center,
        )
        if (canScan) {
            Camera(Modifier.weight(1f)) {
                wrong = it != barcode
                if (!wrong && !solved) {
                    solved = true
                    onSolved()
                }
            }
        }
        SkyButton("Solve Problems Instead", filled = !canScan, onProblems)
        Row(Modifier.fillMaxWidth(), content = links)
    }
}

@Composable
fun FullScreenDialog(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onClose,
        DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        content,
    )
}

/** Shows the camera and reports every code it sees. No picture is kept. */
@Composable
private fun Camera(modifier: Modifier, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val report by rememberUpdatedState(onCode)
    val controller = remember { LifecycleCameraController(context) }
    DisposableEffect(controller, owner) {
        val worker = Executors.newSingleThreadExecutor()
        val reader = BarcodeReader()
        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        controller.setImageAnalysisAnalyzer(worker) { picture ->
            val code = picture.use { reader.read(it.readBrightness()) }
            if (code != null) context.mainExecutor.execute { report(code) }
        }
        controller.bindToLifecycle(owner)
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            worker.shutdown()
        }
    }
    AndroidView(
        { PreviewView(it).apply { this.controller = controller } },
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large),
    )
}

/** Copies the brightness without the padding that cameras add to a row. */
private fun ImageProxy.readBrightness(): Brightness {
    val plane = planes[0]
    val pixels = ByteArray(width * height)
    for (row in 0..<height) {
        plane.buffer.position(row * plane.rowStride)
        plane.buffer.get(pixels, row * width, width)
    }
    return Brightness(pixels, width, height)
}

private fun shorten(barcode: String): String = barcode.takeLast(4)
