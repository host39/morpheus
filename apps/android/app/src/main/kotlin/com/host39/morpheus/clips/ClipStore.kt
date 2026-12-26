package com.host39.morpheus.clips

import com.host39.morpheus.domain.SoundKind
import com.host39.morpheus.recorder.SoundReader
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.TimeUnit.DAYS
import java.util.zip.CRC32
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Absolute sample time keeps the link when the watch moves the start of the night back. */
data class Clip(val night: String, val sampleMs: Long, val kind: SoundKind, val savedMs: Long)

/** Only this reader of this night may submit a window. */
class ClipCapture internal constructor(val night: String)

data class ClipState(
    val enabled: Boolean = false,
    val clips: List<Clip> = emptyList(),
    val failed: Boolean = false,
)

/**
 * The library's own folder under noBackupFilesDir. Never part of a recording or setting. File
 * operations run on a worker thread. All libraries share the phone's space limit.
 */
class ClipStore(
    private val folder: File,
    private val allowed: () -> Boolean,
    private val schedule: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val consent = File(folder, "consent")
    private val revoked = File(folder.parentFile, "${folder.name}.revoked")
    private val current = MutableStateFlow(ClipState())
    val state = current.asStateFlow()
    private var active: ClipCapture? = null

    fun refresh() = access {
        inspect()
        // Android can clear persistent jobs on force-stop, even with no new night to record.
        if (current.value.enabled && !schedule()) throw IOException()
    }

    fun enable(on: Boolean) =
        access(cleanup = !on) {
            if (on && permitted()) return@access inspect()
            clear()
            if (on && allowed()) {
                if (!folder.mkdirs() && !folder.isDirectory) throw IOException()
                if (!schedule()) throw IOException()
                consent.writeText(OPT_IN)
            }
            inspect()
        }

    /** Delete all previews or those of one deleted night. Preserve consent only on success. */
    fun delete(night: String? = null) =
        access(cleanup = true) {
            if (night == null) {
                val restore = !current.value.failed && permitted()
                clear()
                if (restore) consent.writeText(OPT_IN)
                inspect()
            } else {
                remove(night) { true }
            }
        }

    /** The watch may report an earlier stop after several windows have already been saved. */
    fun finish(night: String, startedMs: Long, durationMs: Long) =
        access(cleanup = true) {
            remove(night) { clip ->
                val start = clip.sampleMs - startedMs
                start < 0 ||
                    durationMs < SoundReader.WINDOW_MS ||
                    start > durationMs - SoundReader.WINDOW_MS
            }
        }

    private fun remove(night: String, matches: (Clip) -> Boolean) {
        if (active?.night == night) active = null
        for (file in folder.files()) {
            val clip = parse(file) ?: continue
            if (clip.night == night && matches(clip)) file.remove()
        }
        // Removing one night's files cannot restore access after an earlier failure.
        if (!current.value.failed) inspect()
    }

    fun begin(night: String): ClipCapture? = access {
        inspect()
        if (!current.value.enabled || !validId(night)) return@access null
        if (!schedule()) throw IOException()
        ClipCapture(night).also { active = it }
    }

    /** Takes a copy of just the qualifying window before the reader reuses its array. */
    fun save(ticket: ClipCapture, sampleMs: Long, kind: SoundKind, samples: FloatArray) = access {
        if (ticket !== active || samples.size != SoundReader.SAMPLES) return@access
        val night = ticket.night
        if (!permitted()) {
            inspect()
            return@access
        }
        if (current.value.clips.count { it.night == night } >= PER_NIGHT) return@access
        val clip = Clip(night, sampleMs, kind, now())
        val bytes = ByteArray(BYTES)
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (sample in samples) {
            if (!sample.isFinite()) return@access
            pcm.put((sample * 32768).toInt().coerceIn(-32768, 32767).toShort())
        }
        val pending = File(folder, "pending")
        try {
            pending.writeBytes(bytes)
            if (!permitted()) {
                inspect()
                return@access
            }
            enforceLimit()
            if (!pending.renameTo(path(clip, checksum(bytes)))) throw IOException()
            inspect()
        } finally {
            bytes.fill(0)
            pending.remove()
        }
    }

    fun read(clip: Clip): ByteArray? = access {
        inspect()
        if (clip !in current.value.clips) return@access null
        val file = folder.files().firstOrNull { parse(it) == clip } ?: return@access null
        val bytes = file.readBytes()
        if (file == path(clip, checksum(bytes))) return@access bytes
        file.remove()
        inspect()
        null
    }

    private fun permitted(): Boolean =
        !revoked.exists() &&
            consent.isFile &&
            allowed() &&
            consent.length() == OPT_IN.length.toLong() &&
            consent.readText() == OPT_IN

    private fun inspect() {
        if (!permitted()) {
            clear()
            current.value = ClipState()
            return
        }
        val time = now()
        val clips =
            folder
                .files()
                .filter { it != consent }
                .mapNotNull { file ->
                    val clip = parse(file)
                    if (
                        clip == null ||
                            time < clip.savedMs ||
                            time - clip.savedMs >= MAX_AGE ||
                            file.length() != BYTES.toLong()
                    ) {
                        file.remove()
                        null
                    } else clip
                }
        current.value = ClipState(enabled = true, clips = clips)
    }

    private fun clear() {
        active = null
        // Invalidate consent before deleting audio. If unlinking fails but the file is writable,
        // truncating it still prevents a later process from trusting the old opt-in.
        if (consent.exists() && !consent.delete()) {
            consent.outputStream().use { it.fd.sync() }
        }
        folder.files().forEach { it.remove() }
        revoked.remove()
    }

    private fun enforceLimit() {
        val existing =
            requireNotNull(folder.parentFile)
                .files()
                .filter { it.isDirectory }
                .flatMap { it.files().asList() }
                .mapNotNull { file -> parse(file)?.let { file to it.savedMs } }
                .sortedByDescending { it.second }
        existing.drop(PHONE_LIMIT - 1).forEach { it.first.remove() }
    }

    private fun path(clip: Clip, checksum: Long) =
        File(folder, "${clip.night}.${clip.sampleMs}.${clip.kind.name}.${clip.savedMs}.$checksum")

    private fun parse(file: File): Clip? {
        val parts = file.name.split('.')
        if (parts.size != 5 || !validId(parts[0]) || parts[4].toLongOrNull() == null) return null
        val sample = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val kind = SoundKind.entries.find { it.name == parts[2] } ?: return null
        val saved = parts[3].toLongOrNull()?.takeIf { it > 0 } ?: return null
        return Clip(parts[0], sample, kind, saved)
    }

    private fun validId(id: String): Boolean = runCatching {
        UUID.fromString(id).toString() == id
    }
        .getOrDefault(false)

    private fun File.files() = if (!exists()) emptyArray() else listFiles() ?: throw IOException()

    private fun File.remove() {
        if (exists() && !delete()) throw IOException()
    }

    private fun checksum(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

    /** Storage failures must not stop motion tracking or enable recording. */
    private fun <T> access(cleanup: Boolean = false, action: () -> T): T? =
        synchronized(lock) {
            // Failed storage blocks use of clips, but must never block a cutoff or deletion.
            if (current.value.failed && !cleanup) return@synchronized null
            try {
                return@synchronized action()
            } catch (_: IOException) {
                // The folder may be full or unavailable.
            } catch (_: SecurityException) {
                // Permission may have changed.
            } catch (_: IllegalStateException) {
                // Android cannot accept a cleanup job.
            }
            active = null
            // The library folder may be inaccessible even if its parent is still writable.
            if (cleanup) runCatching { revoked.createNewFile() }
            current.value = ClipState(failed = true)
            null
        }

    private companion object {
        val lock = Any()
        const val OPT_IN = "save local previews"
        const val PER_NIGHT = 20
        const val PHONE_LIMIT = 100
        const val BYTES = SoundReader.SAMPLES * Short.SIZE_BYTES
        val MAX_AGE = DAYS.toMillis(7)
    }
}
