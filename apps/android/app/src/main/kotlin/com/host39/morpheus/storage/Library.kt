package com.host39.morpheus.storage

import android.content.Context
import androidx.core.content.edit
import com.host39.morpheus.alarm.AlarmScheduler
import com.host39.morpheus.alarm.AlarmStore
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.PhoneScheduler
import com.host39.morpheus.clips.ClipCleanup
import com.host39.morpheus.clips.ClipStore
import com.host39.morpheus.night.NightDatabase
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.Settings
import com.host39.morpheus.night.WatchStore
import com.host39.morpheus.recording.canListen
import com.host39.morpheus.sync.Account
import com.host39.morpheus.sync.AccountStore
import com.host39.morpheus.sync.KeyStorage
import com.host39.morpheus.sync.SyncStateFile
import com.host39.morpheus.sync.VaultMemoryStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Everything the app keeps for one person, in files of its own. Only [alarms] can be read before
 * the user unlocks the phone.
 *
 * @property id begins the name of each file
 */
class Library(context: Context, val id: String, scheduler: AlarmScheduler) {
    private val nightDatabase by lazy { NightDatabase(context, "$id-nights.db") }
    val clips: ClipStore by lazy {
        ClipStore(
            File(context.noBackupFilesDir, "sound-clips/$id"),
            allowed = { settings.preferences.value.listens && canListen(context) },
            schedule = { ClipCleanup.schedule(context) },
        )
    }
    val nights: NightStore by lazy { NightStore(nightDatabase, clips) }
    val watch: WatchStore by lazy { WatchStore(nightDatabase, nights) }
    val settings: Settings by lazy { Settings(context, "$id-settings") { clips.enable(false) } }
    val alarms: Alarms by lazy {
        Alarms(context, AlarmStore(context, "$id-alarms.db"), scheduler)
    }
    val account: AccountStore by lazy { AccountStore(context, "$id-account") }
    val encryptionKey: KeyStorage by lazy { KeyStorage(context, "$id-key") }
    val vaultMemory: VaultMemoryStore by lazy { VaultMemoryStore(context) }
    val syncState: SyncStateFile by lazy { SyncStateFile(context, "$id-sync.json") }
}

/** One library per account, and one of them in use. The first exists before any account. */
class Libraries(private val context: Context) {
    // Alarms ring before the phone is unlocked, so the choice has to be readable by then.
    private val saved =
        context
            .createDeviceProtectedStorageContext()
            .getSharedPreferences("libraries", Context.MODE_PRIVATE)
    private val opened = mutableMapOf<String, Library>()
    private val selected = MutableStateFlow(open(saved.getString(CURRENT, null) ?: FIRST))

    val current: StateFlow<Library> = selected.asStateFlow()

    /** The first library whose account fits, or null when there is none. */
    fun find(fits: (Account) -> Boolean): Library? =
        listIds().map(::open).find { library -> library.account.state.value?.let(fits) ?: false }

    /** The phone may have switched accounts since the clips were saved. */
    fun expireClips() {
        listIds().forEach { open(it).clips.refresh() }
    }

    fun create(): Library {
        val id = UUID.randomUUID().toString()
        saved.edit(commit = true) { putStringSet(ALL, listIds() + id) }
        return open(id)
    }

    /** From now on only the alarms of [library] ring. */
    fun select(library: Library) {
        saved.edit(commit = true) { putString(CURRENT, library.id) }
        selected.value = library
        library.alarms.wake()
    }

    private fun listIds(): Set<String> = saved.getStringSet(ALL, null) ?: setOf(FIRST)

    @Synchronized
    private fun open(id: String): Library =
        opened.getOrPut(id) { Library(context, id, PhoneScheduler(context)) }

    private companion object {
        const val FIRST = "first"
        const val ALL = "all"
        const val CURRENT = "current"
    }
}
