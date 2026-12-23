package com.host39.morpheus.wear

import android.app.Application
import com.host39.morpheus.wear.phone.Connection
import com.host39.morpheus.wear.phone.ConnectionListener
import com.host39.morpheus.wear.phone.PhoneConnection
import com.host39.morpheus.wear.recording.RecordingStore

/** Builds what the screens, the tile and the service share. */
class WearApplication : Application() {
    val recordings: RecordingStore by lazy { RecordingStore(filesDir.resolve("recordings")) }
    val memory: Memory by lazy { Memory(this) }

    /** Tests put a phone of their own here. */
    var connect: (ConnectionListener) -> Connection = { PhoneConnection(this, it, memory) }

    override fun onCreate() {
        super.onCreate()
        WatchService.show(memory.plan)
    }
}
