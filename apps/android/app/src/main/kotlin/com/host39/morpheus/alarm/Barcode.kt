package com.host39.morpheus.alarm

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/** The brightness of a camera picture, one byte for every pixel. */
class Brightness(val pixels: ByteArray, val width: Int, val height: Int) {
    /** The same picture on its side. */
    fun turn(): Brightness {
        val turned = ByteArray(pixels.size)
        for (y in 0..<height) {
            for (x in 0..<width) turned[x * height + height - 1 - y] = pixels[y * width + x]
        }
        return Brightness(turned, height, width)
    }
}

/** Finds the text of a barcode or QR code, whichever way the phone is held. */
class BarcodeReader {
    private val reader =
        MultiFormatReader().apply { setHints(mapOf(DecodeHintType.TRY_HARDER to true)) }

    fun read(picture: Brightness): String? = decode(picture) ?: decode(picture.turn())

    private fun decode(picture: Brightness): String? {
        val (width, height) = picture.width to picture.height
        val source =
            PlanarYUVLuminanceSource(picture.pixels, width, height, 0, 0, width, height, false)
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: NotFoundException) {
            null
        } finally {
            reader.reset()
        }
    }
}
