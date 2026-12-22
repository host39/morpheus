package com.host39.morpheus.sensortest

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.safeDrawingPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text("Sensor Test", style = MaterialTheme.typography.headlineMedium)
                        NightSection()
                        ToneSection()
                    }
                }
            }
        }
    }
}

@Composable
private fun NightSection() {
    val context = LocalContext.current
    val live by TestService.progress.collectAsStateWithLifecycle()
    val saved = remember { TestProgress.load(context) }
    val progress = live ?: saved
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Night", style = MaterialTheme.typography.titleLarge)
            if (progress != null) ProgressTable(progress)
            if (progress?.running == true) {
                Button(onClick = { TestService.stop(context) }, Modifier.fillMaxWidth()) {
                    Text("Stop")
                }
            } else {
                if (progress != null) ExportButton()
                StartForm(replaces = progress != null)
            }
        }
    }
}

@Composable
private fun StartForm(replaces: Boolean) {
    val context = LocalContext.current
    var placement by rememberSaveable { mutableStateOf(Placement.BESIDE_PILLOW) }
    var keepAwake by rememberSaveable { mutableStateOf(true) }
    val askNotifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // The test runs without the notification too.
            TestService.start(context, placement, keepAwake)
        }

    Column {
        Placement.entries.forEach { option ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(option == placement, role = Role.RadioButton) {
                        placement = option
                    }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = option == placement, onClick = null)
                Text(option.label)
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .toggleable(keepAwake, role = Role.Switch) { keepAwake = it }
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Keep The Processor Awake")
            Switch(checked = keepAwake, onCheckedChange = null)
        }
    }
    Button(
        onClick = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                TestService.start(context, placement, keepAwake)
            }
        },
        Modifier.fillMaxWidth(),
    ) {
        Text(if (replaces) "Start New Test And Delete The Last" else "Start Test")
    }
}

@Composable
private fun ProgressTable(progress: TestProgress) {
    val seconds = maxOf(progress.elapsedMs / 1000, 1)
    TableRow("Placement", progress.placement.label)
    TableRow("Processor", if (progress.keepAwake) "Kept Awake" else "Allowed To Sleep")
    TableRow("Duration", "${seconds / 3600}h ${seconds / 60 % 60}m")
    TableRow("Samples", "${progress.samples} (${progress.samples / seconds} per second)")
    TableRow("Longest Gap", "${progress.longestGapMs / 1000.0} s")
    TableRow("Gaps Over ${TestProgress.GAP_MS / 1000} s", "${progress.gaps}")
    TableRow("Stopped By The System", "${progress.restarts} times")
    TableRow(
        "Battery",
        "${progress.batteryStart}% to ${progress.batteryNow}%" +
            if (progress.charged) ", charged" else "",
    )
}

@Composable
private fun TableRow(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}

@Composable
private fun ExportButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    val save =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/gzip"),
        ) { target ->
            if (target != null) {
                scope.launch {
                    val copied = runCatching {
                        withContext(Dispatchers.IO) {
                            val output =
                                checkNotNull(context.contentResolver.openOutputStream(target))
                            output.use { TestLog.find(context).inputStream().copyTo(it) }
                        }
                    }
                    result = if (copied.isSuccess) "Saved" else "The File Could Not Be Saved"
                }
            }
        }
    OutlinedButton(onClick = { save.launch("sensor-test.csv.gz") }, Modifier.fillMaxWidth()) {
        Text(result ?: "Save The Readings")
    }
}

@Composable
private fun ToneSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<Result<ToneReport>?>(null) }
    var running by remember { mutableStateOf(false) }

    fun run() {
        running = true
        scope.launch {
            report = withContext(Dispatchers.IO) { runCatching { ToneTest(context).run() } }
            running = false
        }
    }

    val askMicrophone =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) run()
        }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sonar", style = MaterialTheme.typography.titleLarge)
            Text(
                "Plays quiet, very high tones for ten seconds and listens for them. Set the media " +
                    "volume to half and unplug headphones. Nothing is recorded to the phone.",
            )
            report
                ?.onSuccess { ToneTable(it) }
                ?.onFailure { Text("The Microphone Is In Use Or Not Available") }
            Button(
                enabled = !running,
                onClick = {
                    val permission = Manifest.permission.RECORD_AUDIO
                    val granted =
                        ContextCompat.checkSelfPermission(context, permission) ==
                            PackageManager.PERMISSION_GRANTED
                    if (granted) run() else askMicrophone.launch(permission)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (running) "Listening" else "Test Speaker And Microphone")
            }
        }
    }
}

@Composable
private fun ToneTable(report: ToneReport) {
    TableRow(
        "Android Says, Microphone",
        if (report.claimsMicrophone) "Supported" else "Not Supported",
    )
    TableRow("Android Says, Speaker", if (report.claimsSpeaker) "Supported" else "Not Supported")
    report.tones.forEach { tone ->
        TableRow(
            "${tone.frequencyHz / 1000.0} kHz",
            "%.0f dB, ".format(tone.gainDb) + if (tone.heard) "Heard" else "Not Heard",
        )
    }
}
