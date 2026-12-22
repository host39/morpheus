package com.host39.morpheus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.recorder.SoundReader
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Positions in the output of the model. */
private const val SPEECH = 0
private const val SINE_WAVE = 495

@RunWith(AndroidJUnit4::class)
class SoundModelTest {
    private val model = Phone.app.soundModel

    @Test
    fun namesSoundsWithoutANetwork() {
        val random = Random(1)
        val noise =
            model.judge(FloatArray(SoundReader.SAMPLES) { random.nextFloat() * 0.02f - 0.01f })
        val tone =
            model.judge(
                FloatArray(SoundReader.SAMPLES) { sin(2 * PI * 440 * it / 16_000).toFloat() },
            )

        assertEquals(521, noise.size)
        assertTrue(tone[SINE_WAVE] > 0.9f)
        assertTrue(noise[SINE_WAVE] < 0.1f)
        assertTrue(noise[SPEECH] < 0.1f)
    }
}
