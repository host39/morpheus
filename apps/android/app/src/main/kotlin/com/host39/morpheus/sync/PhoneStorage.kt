package com.host39.morpheus.sync

import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.client.Held
import com.host39.morpheus.client.Phone
import com.host39.morpheus.client.Standing
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.RecordingVersions
import com.host39.morpheus.records.Body
import com.host39.morpheus.records.Kind
import com.host39.morpheus.records.VersionedRecording
import com.host39.morpheus.storage.Library
import java.util.UUID

/** Id of the settings, because an account has only one of them. */
private val SETTINGS_ID = UUID(0, 0).toString()

/** Shows a library to the sync rules. An exception from here ends the sync with its message. */
class PhoneStorage(
    private val library: Library,
    private val memory: VaultMemoryStore = library.vaultMemory,
) : Phone {
    private val nights = library.nights
    private val alarms = library.alarms
    private val settings = library.settings

    override fun vaultUsername(): String = library.account.state.value?.username.orEmpty()

    override fun loadVaultMemory(place: String): String? = memory.read(place)

    override fun saveVaultMemory(place: String, memory: String) = this.memory.write(place, memory)

    override fun loadState(): String? = library.syncState.read()

    override fun saveState(state: String) = library.syncState.write(state)

    override fun loadKey(): String? = library.encryptionKey.read()

    override fun saveKey(key: String?) = library.encryptionKey.write(key)

    override fun list(): List<Held> = buildList {
        nights.listNights().mapTo(this) {
            Held(it.id, Body.Night(it.toRecord()), Standing.NORMAL)
        }
        alarms.state.value.alarms.mapTo(this) { (alarm) ->
            val standing = if (alarm.enabled) Standing.NEEDED else Standing.NORMAL
            Held(alarm.id, Body.Alarm(alarm.toRecord()), standing)
        }
        alarms.listRings(0, Long.MAX_VALUE).forEach { ring ->
            ring.toRecord()?.let { add(Held(ring.id, Body.Ring(it), Standing.NORMAL)) }
        }
        val record = settings.preferences.value.toRecord()
        val untouched = record == Preferences().toRecord()
        val standing = if (untouched) Standing.DEFAULT else Standing.NORMAL
        add(Held(SETTINGS_ID, Body.Settings(record), standing))
    }

    override fun listRecordings(): List<String> = nights.listRecordings()

    override fun readRecording(nightId: String): VersionedRecording? {
        val versions = nights.findVersions(nightId) ?: return null
        val readings = nights.readRecording(nightId, NightSource.RECORDED)
        return VersionedRecording(versions.movement, versions.sound, readings)
    }

    override fun replace(kind: Kind, id: String, old: Body?, new: Body?): Boolean =
        when (kind) {
            Kind.NIGHT ->
                nights.replaceNight(
                    id,
                    (old as Body.Night?)?.v1?.toNight(id),
                    (new as Body.Night?)?.v1?.toNight(id),
                )
            Kind.RECORDING -> addRecording(id, (new as Body.Recording?)?.v1)
            Kind.ALARM -> {
                val expected = (old as Body.Alarm?)?.v1
                val record = (new as Body.Alarm?)?.v1
                alarms.replace(id, { it?.toRecord() == expected }) { here: Alarm? ->
                    record?.toAlarm(id, here)
                }
            }
            Kind.RING ->
                alarms.replaceRing(
                    id,
                    isOld = { it?.toRecord() == (old as Body.Ring?)?.v1 },
                    (new as Body.Ring?)?.v1?.toRing(id),
                )
            Kind.SETTINGS -> {
                val expected = (old as Body.Settings?)?.v1
                val record = (new as Body.Settings?)?.v1
                settings.replace({ it.toRecord() == expected }) { here ->
                    record?.toPreferences(here) ?: here
                }
            }
        }

    /** Readings never change. They are deleted together with their night. */
    private fun addRecording(nightId: String, recording: VersionedRecording?): Boolean {
        if (recording == null) return nights.findVersions(nightId) == null
        val versions = RecordingVersions(recording.movementVersion, recording.soundVersion)
        return nights.addRecording(nightId, versions, recording.readings)
    }
}
