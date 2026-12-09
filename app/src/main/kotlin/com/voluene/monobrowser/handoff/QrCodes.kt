package com.voluene.monobrowser.handoff

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * QR codes for pairing, both directions with the same library (ZXing core, no Google Play Services): [encode] makes the
 * module grid the screen draws, [QrDecoder] reads camera frames. No Android classes: unit-tested on the JVM.
 */
object QrCodes {
    /** The modules of a QR code for [text] (true = dark), without the quiet zone (the drawing adds it). Null when it does not fit. */
    fun encode(text: String): Array<BooleanArray>? = try {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 0,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        Array(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix[x, y] } }
    } catch (e: Exception) {
        null
    }

    /** Quiet zone around a QR code, in modules (the specification asks for four). */
    const val QUIET_MODULES = 4

    /**
     * The 8-bit luminance image of [modules] at [scale] pixels per module with the quiet zone, dark = 0, light = 255
     * (what a camera would see; used to test the decoder against the encoder).
     */
    fun render(modules: Array<BooleanArray>, scale: Int = 4): Triple<ByteArray, Int, Int> {
        val size = (modules.size + 2 * QUIET_MODULES) * scale
        val pixels = ByteArray(size * size) { 0xFF.toByte() }
        for (y in modules.indices) for (x in modules[y].indices) {
            if (!modules[y][x]) continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                pixels[((y + QUIET_MODULES) * scale + dy) * size + (x + QUIET_MODULES) * scale + dx] = 0
            }
        }
        return Triple(pixels, size, size)
    }
}

/** Reads QR codes from the luminance plane of camera frames. One instance per analysing thread (the reader keeps state). */
class QrDecoder {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }

    /**
     * The text of the QR code in the image, or null when there is none. [luma] is the Y plane: [rowStride] bytes per row
     * (at least [width]), [height] rows. A code is the same upside down or turned, so frames need no rotation.
     */
    fun decode(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width || luma.size < rowStride * (height - 1) + width) return null
        return try {
            val source = PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false)
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (e: NotFoundException) {
            null
        } catch (e: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}
