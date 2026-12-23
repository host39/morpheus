package com.host39.morpheus.wear

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.WatchEpoch
import com.host39.morpheus.wear.recording.RecordingStore
import com.host39.morpheus.wear.recording.WristRecording
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordingStoreTest {
    private val folder = Wrist.app.cacheDir.resolve("recordings-test")
    private val store = RecordingStore(folder)
    private val recording =
        WristRecording("a", false, startedAtMs = 5, startElapsedMs = 0, bootCount = 1)

    @After
    fun delete() {
        folder.deleteRecursively()
    }

    @Test
    fun keepsBatchesUntilTheyAreDeleted() {
        store.save(recording)
        val first = batch(0, 0.1f, 0.2f)
        val second = batch(2, 0.3f)
        val stored = store.append(store.append(recording, first), second)
        store.save(recording.copy(id = "b", startedAtMs = 1))

        assertEquals(3, stored.epochs)
        assertEquals(listOf("b", "a"), store.list().map { it.id })
        assertEquals(first, store.findBatch(stored, 0))
        assertEquals(second, store.findBatch(stored, 2))
        assertNull(store.findBatch(stored, 3))
        store.delete("a")
        assertEquals(listOf("b"), store.list().map { it.id })
    }

    @Test
    fun survivesACrashWhileItWrites() {
        val stored = store.append(recording, batch(0, 0.1f))
        // One batch was written but not counted, and another one only halfway.
        store.append(stored, batch(1, 0.9f, 0.9f))
        store.save(stored)
        folder.resolve("a.jsonl").appendText("\n{\"recording\":\"a\",\"fir")
        assertNull(store.findBatch(stored, 1))

        val continued = store.append(stored, batch(1, 0.2f))
        assertEquals(batch(1, 0.2f), store.findBatch(continued, 1))
    }

    private fun batch(first: Int, vararg means: Float) =
        Readings("a", first, means.map { WatchEpoch(it, it * 2) }, emptyList())
}
