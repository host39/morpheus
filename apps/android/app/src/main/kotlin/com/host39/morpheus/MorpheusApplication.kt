package com.host39.morpheus

import android.app.Application
import com.host39.morpheus.alarm.AlarmStore
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.PhoneScheduler
import com.host39.morpheus.night.NightDatabase
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.Settings
import com.host39.morpheus.recording.SoundModel

/** Builds what the screens and the recording service share. */
class MorpheusApplication : Application() {
    val nights: NightStore by lazy { NightStore(NightDatabase(this)) }
    val settings: Settings by lazy { Settings(this) }
    val soundModel: SoundModel by lazy { SoundModel(this) }
    val alarms: Alarms by lazy { Alarms(this, AlarmStore(this), PhoneScheduler(this)) }
}
