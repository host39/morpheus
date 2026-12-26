package com.host39.morpheus.clips

import com.host39.morpheus.domain.SoundKind
import com.host39.morpheus.recorder.SoundReader
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit.DAYS
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipStoreTest {
    @get:Rule val root = TemporaryFolder()

    private val night = UUID.randomUUID().toString()
    private var allowed = true
    private var time = DAYS.toMillis(10)
    private val samples = FloatArray(SoundReader.SAMPLES) { if (it == 0) 0.5f else 0f }

    private fun store(name: String = "first") =
        ClipStore(File(root.root, name), allowed = { allowed }, now = { time })

    private fun ClipStore.capture(
        id: String = night,
        ticket: ClipCapture = requireNotNull(begin(id)),
    ) {
        save(ticket, time++, SoundKind.COUGHING, samples)
    }

    @Test
    fun listeningAloneCannotSaveOrRecoverClips() {
        val store = store()
        assertNull(store.begin(night))
        store.capture(ticket = ClipCapture(night))
        assertTrue(root.root.listFiles()!!.isEmpty())
        store.enable(true)
        store.capture()
        val clip = store.state.value.clips.single()
        samples.fill(0f)
        val bytes = requireNotNull(store().read(clip))
        assertEquals(31200, bytes.size)
        assertArrayEquals(byteArrayOf(0, 64, 0, 0), bytes.take(4).toByteArray())
        val other = store("other")
        assertNull(other.begin(night))
        other.enable(true)
        assertNull(other.read(clip))
        other.delete()
        assertArrayEquals(bytes, store.read(clip))
    }

    @Test
    fun disablingOrDeletingInvalidatesAnInFlightWindow() {
        val store = store()
        store.enable(true)
        val ticket = requireNotNull(store.begin(night))
        store.capture()
        store.delete()
        store.capture(ticket = ticket)
        assertTrue(store.state.value.enabled)
        assertTrue(store.state.value.clips.isEmpty())
        store.capture()
        val next = requireNotNull(store.begin(night))
        store.enable(false)
        assertNull(store().begin(night))
        store.enable(true)
        store.capture(ticket = next)
        assertTrue(store.state.value.clips.isEmpty())
        store.capture()
        val revoked = requireNotNull(store.begin(night))
        allowed = false
        store.capture(ticket = revoked)
        allowed = true
        assertNull(store().begin(night))
        assertTrue(File(root.root, "first").listFiles()!!.isEmpty())
    }

    @Test
    fun checksPermissionAgainBeforePublishingTheFile() {
        var revokeAfter = Int.MAX_VALUE
        val folder = File(root.root, "first")
        val store = ClipStore(folder, allowed = { revokeAfter-- > 0 }, now = { time })
        store.enable(true)
        val ticket = requireNotNull(store.begin(night))
        revokeAfter = 1
        store.capture(ticket = ticket)
        assertFalse(store.state.value.enabled)
        assertTrue(folder.listFiles()!!.isEmpty())
    }

    @Test
    fun expiresOnReadAtExactlySevenDaysAndRejectsFutureFiles() {
        val store = store()
        store.enable(true)
        store.capture()
        val clip = store.state.value.clips.single()
        time = clip.savedMs + DAYS.toMillis(7) - 1
        assertTrue(store.read(clip) != null)
        time++
        assertNull(store().read(clip))
        store.capture()
        time -= 10
        assertNull(store.read(store.state.value.clips.single()))
    }

    @Test
    fun corruptConsentInterruptedWritesAndDamagedAudioFailClosed() {
        val store = store()
        store.enable(true)
        store.capture()
        val folder = File(root.root, "first")
        val clip = store.state.value.clips.single()
        val file = folder.listFiles()!!.single { it.name.startsWith(night) }
        file.writeBytes(ByteArray(file.length().toInt()))
        File(folder, "pending").writeText("incomplete")
        assertNull(store.read(clip))
        assertFalse(file.exists())
        assertFalse(File(folder, "pending").exists())
        store.capture()
        File(folder, "consent").writeText("yes")
        assertNull(store().begin(night))
        assertTrue(folder.listFiles()!!.isEmpty())
    }

    @Test
    fun cannotEnableWithoutPermissionStorageOrExpiry() {
        allowed = false
        store().enable(true)
        allowed = true
        assertNull(store().begin(night))
        val rejected = ClipStore(File(root.root, "first"), allowed = { true }, schedule = { false })
        rejected.enable(true)
        assertTrue(rejected.state.value.failed)
        assertNull(store().begin(night))
        File(root.root, "broken").writeText("unavailable")
        val broken = store("broken")
        broken.enable(true)
        assertTrue(broken.state.value.failed)
        assertNull(broken.begin(night))
    }

    @Test
    fun deletingAnOlderNightLeavesTheCurrentReaderActive() {
        val store = store()
        store.enable(true)
        val old = UUID.randomUUID().toString()
        store.capture(old)
        val tonight = requireNotNull(store.begin(night))
        store.capture(ticket = tonight)
        store.delete(old)
        store.capture(ticket = tonight)
        assertEquals(listOf(night, night), store.state.value.clips.map { it.night })
        store.delete(night)
        store.capture(ticket = tonight)
        assertTrue(store.state.value.clips.isEmpty())
    }

    @Test
    fun aDelayedWatchStopDropsLaterAndOverlappingWindows() {
        val store = store()
        store.enable(true)
        val reader = requireNotNull(store.begin(night))
        val started = time - 60_000
        val end = started + 30_000
        for (sample in listOf(started - 1, end - 975, end - 974, end, end + 10_000)) {
            store.save(reader, sample, SoundKind.COUGHING, samples)
        }
        assertEquals(5, store.state.value.clips.size)
        store.finish(night, started, 30_000)
        store.save(reader, started, SoundKind.COUGHING, samples)
        assertEquals(end - 975, store.state.value.clips.single().sampleMs)
        val reopened = store()
        reopened.refresh()
        assertEquals(store.state.value, reopened.state.value)
    }

    @Test
    fun aSchedulerFailureCannotSkipTheWatchCutoffOrANightDeletion() {
        var scheduled = true
        val store =
            ClipStore(
                File(root.root, "first"),
                allowed = { true },
                schedule = { scheduled },
                now = { time },
            )
        store.enable(true)
        val old = UUID.randomUUID().toString()
        store.capture(old)
        val reader = requireNotNull(store.begin(night))
        val started = time - 60_000
        store.save(reader, started + 59_025, SoundKind.COUGHING, samples)
        store.save(reader, started + 59_500, SoundKind.COUGHING, samples)
        val kept = store.state.value.clips.single { it.sampleMs == started + 59_025 }
        scheduled = false
        store.refresh()
        assertTrue(store.state.value.failed)
        store.finish(night, started, 60_000)
        store.delete(old)
        scheduled = true
        store.refresh()
        assertNull(store.read(kept))
        assertNull(store.begin(night))
        assertTrue(store.state.value.failed)
        val reopened = store()
        reopened.refresh()
        assertEquals(listOf(kept), reopened.state.value.clips)
        store.delete()
        assertFalse(store.state.value.failed)
        assertFalse(store.state.value.enabled)
    }

    @Test
    fun anUnwritableCutoffOrNightDeletionRevokesTheLibraryAcrossRestarts() {
        for (name in listOf("finish", "delete")) {
            val store = store(name)
            store.enable(true)
            store.capture()
            val clip = store.state.value.clips.single()
            val folder = File(root.root, name)
            val displaced = File(root.root, "displaced")
            assertTrue(folder.renameTo(displaced))
            folder.writeText("unavailable")
            if (name == "finish") store.finish(night, clip.sampleMs, 500) else store.delete(night)
            assertTrue(store.state.value.failed)
            assertTrue(folder.delete())
            assertTrue(displaced.renameTo(folder))
            val reopened = store(name)
            assertNull(reopened.read(clip))
            assertNull(reopened.begin(night))
            assertTrue(folder.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun aStopDuringTheFirstWindowLeavesNoAudio() {
        val store = store()
        store.enable(true)
        val started = time
        store.capture()
        store.finish(night, started, 974)
        assertTrue(store.state.value.clips.isEmpty())
    }

    @Test
    fun aFailedDeleteCannotRestoreConsentOrExposeRemainingFiles() {
        val store = store()
        store.enable(true)
        store.capture()
        val clip = store.state.value.clips.single()
        val folder = File(root.root, "first")
        // The entire folder becomes unavailable, including the consent marker.
        val displaced = File(root.root, "displaced")
        assertTrue(folder.renameTo(displaced))
        folder.writeText("unavailable")
        store.delete()
        assertTrue(store.state.value.failed)
        assertTrue(folder.delete())
        assertTrue(displaced.renameTo(folder))
        store.refresh()
        store.enable(true)
        assertTrue(store.state.value.failed)
        assertNull(store.read(clip))
        assertNull(store.begin(night))
        // A new process also rejects the original consent file once storage returns.
        assertNull(store().begin(night))
        store.delete()
        assertFalse(store.state.value.failed)
        assertTrue(folder.listFiles()!!.isEmpty())
        assertNull(store().begin(night))
    }

    @Test
    fun aPartialPurgeRevokesConsentBeforeRemovingAudio() {
        val store = store()
        store.enable(true)
        store.capture()
        val folder = File(root.root, "first")
        val obstacle = File(folder, "obstacle")
        obstacle.mkdir()
        val child = File(obstacle, "child")
        child.writeText("cannot unlink directory")
        store.enable(false)
        assertTrue(store.state.value.failed)
        assertFalse(File(folder, "consent").exists())
        assertTrue(child.delete())
        assertNull(store().begin(night))
        store.delete()
        assertFalse(store.state.value.failed)
    }

    @Test
    fun refreshRearmsCleanupWithoutStartingAnotherNight() {
        val store = store()
        store.enable(true)
        store.capture()
        var armed = false
        val reopened =
            ClipStore(
                File(root.root, "first"),
                allowed = { true },
                schedule = {
                    armed = true
                    true
                },
                now = { time },
            )
        reopened.refresh()
        assertTrue(armed)
        assertEquals(store.state.value, reopened.state.value)
    }

    @Test
    fun boundsNightsAndPhoneAndDeletesJustOneNight() {
        val first = store()
        first.enable(true)
        repeat(22) { first.capture() }
        assertEquals(20, first.state.value.clips.size)
        val next = UUID.randomUUID().toString()
        first.capture(next)
        first.delete(next)
        assertEquals(20, first.state.value.clips.size)
        val other = store("other")
        other.enable(true)
        repeat(4) {
            val id = UUID.randomUUID().toString()
            repeat(20) { other.capture(id) }
        }
        other.capture()
        first.refresh()
        assertEquals(19, first.state.value.clips.size)
        assertEquals(81, other.state.value.clips.size)
    }
}
