package com.voluene.monobrowser.handoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodesTest {
    private val offer = PairingOffer(
        id = "0123456789abcdef0123456789abcdef", name = "Kitchen tablet", key = ByteArray(32) { it.toByte() },
        code = "ABCDEFGHJKMN", port = 40123, addrs = listOf("192.168.1.20", "10.0.0.5"),
    )

    @Test fun theModuleGridIsSquare() {
        val modules = QrCodes.encode(offer.toUri())!!
        assertTrue(modules.size >= 21)
        assertTrue(modules.all { it.size == modules.size })
        assertTrue("some modules are dark", modules.any { row -> row.any { it } })
    }

    @Test fun aPairingUriSurvivesDrawingAndReading() {
        val text = offer.toUri()
        val (pixels, width, height) = QrCodes.render(QrCodes.encode(text)!!, scale = 4)
        assertEquals(text, QrDecoder().decode(pixels, width, width, height))
    }

    @Test fun aRowStrideLargerThanTheWidthIsRead() {
        val text = "monobrowser-test-123"
        val (pixels, width, height) = QrCodes.render(QrCodes.encode(text)!!, scale = 5)
        val stride = width + 24
        val padded = ByteArray(stride * height) { 0x7F }
        for (y in 0 until height) System.arraycopy(pixels, y * width, padded, y * stride, width)
        assertEquals(text, QrDecoder().decode(padded, stride, width, height))
    }

    @Test fun anImageWithoutACodeGivesNull() {
        val blank = ByteArray(200 * 200) { 0xFF.toByte() }
        assertNull(QrDecoder().decode(blank, 200, 200, 200))
    }

    @Test fun nonsenseDimensionsGiveNull() {
        val decoder = QrDecoder()
        assertNull(decoder.decode(ByteArray(10), 5, 5, 5))
        assertNull(decoder.decode(ByteArray(100), 4, 10, 10))
        assertNull(decoder.decode(ByteArray(100), 10, 0, 10))
    }

    @Test fun theSameDecoderReadsOneFrameAfterAnother() {
        val decoder = QrDecoder()
        for (text in listOf("one", "two", "three")) {
            val (pixels, width, height) = QrCodes.render(QrCodes.encode(text)!!, scale = 4)
            assertEquals(text, decoder.decode(pixels, width, width, height))
        }
        assertNotNull(QrCodes.encode("x".repeat(500)))
    }

    @Test fun textThatCannotFitIsNull() {
        assertNull(QrCodes.encode("x".repeat(5000)))
    }
}
