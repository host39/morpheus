package com.host39.morpheus.sync

import android.content.Context
import android.net.Uri
import com.host39.morpheus.client.ClientException
import com.host39.morpheus.client.ExportFile
import com.host39.morpheus.client.PhoneException
import com.host39.morpheus.client.exportRecords
import com.host39.morpheus.storage.Library
import java.io.BufferedWriter
import java.io.IOException

/** Writes everything in a library to [file]. Returns what went wrong, or null. It blocks. */
fun exportLibrary(context: Context, library: Library, file: Uri): String? =
    try {
        val stream = context.contentResolver.openOutputStream(file, "wt")
        if (stream == null) {
            "This file cannot be written."
        } else {
            stream.bufferedWriter().use { exportRecords(PhoneStorage(library), Lines(it)) }
            null
        }
    } catch (error: ClientException) {
        error.explain()
    } catch (error: IOException) {
        "The file is not complete: ${error.message}"
    } catch (error: SecurityException) {
        "This file cannot be written: ${error.message}"
    }

private class Lines(private val writer: BufferedWriter) : ExportFile {
    override fun writeLine(line: String) =
        try {
            writer.write(line)
            writer.write("\n")
        } catch (error: IOException) {
            throw PhoneException.Failed("The file is not complete: ${error.message}")
        }
}
