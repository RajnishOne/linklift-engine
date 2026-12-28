package com.rjnsdev.linklift.engine.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer

class WebmHdrMetadataTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun element(id: String, body: ByteArray): ByteArray =
        bytes(id) + ByteBuffer.allocate(4).putInt(0x10000000 or body.size).array() + body

    private fun float4(value: Float) = ByteBuffer.allocate(4).putFloat(value).array()
    private fun float8(value: Double) = ByteBuffer.allocate(8).putDouble(value).array()

    private fun webm(luminance: ByteArray, unknownSegmentSize: Boolean = false): File {
        val mastering = element("55D0", element("55D9", luminance) + element("55DA", float4(0.005f)))
        val video = element("E0", element("B0", bytes("0A00")) + element("55B0", mastering))
        val tracks = element("1654AE6B", element("AE", element("D7", bytes("01")) + video))
        // A cluster whose payload looks like an out-of-range LuminanceMax must not be touched.
        val body = element("EC", ByteArray(20)) + tracks + element("1F43B675", element("55D9", float4(20000f)))
        val segment = if (unknownSegmentSize) bytes("1853806701FFFFFFFFFFFFFF") + body else element("18538067", body)
        return temp.newFile().apply { writeBytes(element("1A45DFA3", bytes("42868101")) + segment) }
    }

    private fun assertOnlyValueReplaced(before: ByteArray, after: ByteArray, old: ByteArray, new: ByteArray) {
        val at = before.indices.first { i ->
            i + old.size <= before.size && before.copyOfRange(i, i + old.size).contentEquals(old)
        }
        val expected = before.copyOf().also { new.copyInto(it, at) }
        assertArrayEquals(expected, after)
    }

    @Test
    fun lowers10000NitsInPlace() {
        for (unknownSize in listOf(false, true)) {
            val file = webm(float4(10000f), unknownSize)
            val before = file.readBytes()
            assertTrue(WebmHdrMetadata.clampMaxLuminance(file))
            assertOnlyValueReplaced(before, file.readBytes(), float4(10000f), float4(9999f))
            assertFalse("second run has nothing to do", WebmHdrMetadata.clampMaxLuminance(file))
        }
    }

    @Test
    fun supportsEightByteFloats() {
        val file = webm(float8(10000.0))
        val before = file.readBytes()
        assertTrue(WebmHdrMetadata.clampMaxLuminance(file))
        assertOnlyValueReplaced(before, file.readBytes(), float8(10000.0), float8(9999.0))
    }

    @Test
    fun leavesOtherFilesUntouched() {
        val normalHdr = webm(float4(1000f))
        val mp4 = temp.newFile().apply { writeBytes(bytes("0000001866747970") + "mp42".toByteArray() + ByteArray(40)) }
        val truncated = temp.newFile().apply { writeBytes(webm(float4(10000f)).readBytes().copyOf(60)) }
        val empty = temp.newFile()
        for (file in listOf(normalHdr, mp4, truncated, empty)) {
            val before = file.readBytes()
            assertFalse(WebmHdrMetadata.clampMaxLuminance(file))
            assertArrayEquals(before, file.readBytes())
            assertEquals(before.size.toLong(), file.length())
        }
    }
}
