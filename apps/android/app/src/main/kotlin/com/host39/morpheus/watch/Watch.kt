package com.host39.morpheus.watch

import android.content.Context
import com.host39.morpheus.storage.Libraries
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The watch of this phone: which one it is, and the link to it. */
class Watch(context: Context, libraries: Libraries) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean()

    val settings = WatchSettings(context)
    val companion = WatchCompanion(context)
    val link =
        WatchLink(
            libraries,
            settings,
            { PhoneControl(context, it.nights, it.settings) },
            scope,
        )
    val listener by lazy { BluetoothListener(context, link) }

    /** The phone has to be unlocked, because the nights cannot be read before. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        link.start()
        scope.launch {
            settings.choice
                .map { it.address }
                .distinctUntilChanged()
                .collect { address ->
                    listener.listen(address)
                    address?.let(companion::observe)
                }
        }
    }

    /** Tries again after the user allowed something. */
    fun retry() {
        val address = settings.choice.value.address ?: return
        scope.launch {
            listener.listen(address)
            companion.observe(address)
        }
    }

    fun forget() {
        val choice = settings.choice.value
        settings.save(WatchChoice(alarm = choice.alarm))
        choice.address?.let(companion::forget)
    }
}
