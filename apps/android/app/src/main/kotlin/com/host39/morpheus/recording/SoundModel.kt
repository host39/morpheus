package com.host39.morpheus.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import kotlin.math.abs

/** Whether the user allowed the microphone. */
fun canListen(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

/**
 * Judges what a second of sound may be. The model is YAMNet, which runs on the phone and has 521
 * classes. The sleep rules pick the ones that matter.
 */
class SoundModel(context: Context) {
    private val model =
        CompiledModel.create(
            context.assets,
            "yamnet.tflite",
            CompiledModel.Options(Accelerator.CPU),
        )
    private val inputs = model.createInputBuffers()
    private val outputs = model.createOutputBuffers()

    /** Returns a score from 0 to 1 for every class. */
    fun judge(samples: FloatArray): List<Float> {
        // A phone across the bed hears quietly, and the model knows recordings at full volume.
        val peak = samples.maxOf(::abs)
        val gain = if (peak > 0) TARGET_PEAK / peak else 1f
        inputs[0].writeFloat(FloatArray(samples.size) { samples[it] * gain })
        model.run(inputs, outputs)
        return outputs[0].readFloat().asList()
    }

    private companion object {
        const val TARGET_PEAK = 0.5f
    }
}
