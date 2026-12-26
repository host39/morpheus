package com.host39.morpheus

import android.app.Application
import android.os.UserManager
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.Settings
import com.host39.morpheus.recording.SoundModel
import com.host39.morpheus.storage.Libraries
import com.host39.morpheus.sync.Sync
import com.host39.morpheus.watch.Watch
import kotlin.concurrent.thread

/** Builds what the screens and the services share. */
class MorpheusApplication : Application() {
    val libraries: Libraries by lazy { Libraries(this) }
    val sync: Sync by lazy { Sync(this, libraries) }
    val watch: Watch by lazy { Watch(this, libraries) }
    val soundModel: SoundModel by lazy { SoundModel(this) }

    // Do not keep these: another account brings its own.
    val nights: NightStore
        get() = libraries.current.value.nights

    val settings: Settings
        get() = libraries.current.value.settings

    val alarms: Alarms
        get() = libraries.current.value.alarms

    override fun onCreate() {
        super.onCreate()
        // An alarm can start the app before the files of the user can be read.
        if (getSystemService(UserManager::class.java).isUserUnlocked) startUnlocked()
    }

    /** Starts what needs the files of the user. */
    fun startUnlocked() {
        thread { libraries.expireClips() }
        sync.start()
        watch.start()
    }
}
