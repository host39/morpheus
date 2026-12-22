package com.host39.morpheus.alarm

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeTest {
    private val reader = BarcodeReader()

    @Test
    fun readsACodeWhicheverWayThePhoneIsHeld() {
        for ((format, text) in
            mapOf(BarcodeFormat.EAN_13 to "4006381333931", BarcodeFormat.QR_CODE to "bathroom")) {
            val picture = draw(format, text)
            assertEquals(text, reader.read(picture))
            assertEquals(text, reader.read(picture.turn()))
            assertEquals(text, reader.read(picture.turn().turn()))
        }
    }

    @Test
    fun readsNothingFromAnEmptyPicture() {
        assertNull(reader.read(Brightness(ByteArray(640 * 480) { 100 }, 640, 480)))
    }

    private fun draw(format: BarcodeFormat, text: String): Brightness {
        val (width, height) = 640 to 480
        val code = MultiFormatWriter().encode(text, format, width, height)
        val pixels =
            ByteArray(width * height) {
                if (code[it % width, it / width]) 20 else 220.toByte()
            }
        return Brightness(pixels, width, height)
    }
}
