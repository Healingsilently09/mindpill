package com.mindpill.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Guards the bundled nature loops: every nature sound ships a real OGG Vorbis file in res/raw
 * (stereo, 44.1 kHz, long enough not to feel repetitive) and they stay well inside the offline
 * APK budget.
 */
class NatureLoopsTest {

    private val rawDir = listOf(File("src/main/res/raw"), File("app/src/main/res/raw")).first { it.isDirectory }

    private fun loop(s: Soundscape) = File(rawDir, "${s.loopName}.ogg")

    /** Fields of the Vorbis identification header, which sits in the first Ogg page. */
    private data class VorbisInfo(val channels: Int, val sampleRate: Int)

    private fun vorbisInfo(bytes: ByteArray): VorbisInfo {
        assertEquals("OggS", String(bytes, 0, 4, Charsets.US_ASCII))
        val segments = bytes[26].toInt() and 0xFF
        val packet = 27 + segments
        assertEquals(1, bytes[packet].toInt())
        assertEquals("vorbis", String(bytes, packet + 1, 6, Charsets.US_ASCII))
        val buf = ByteBuffer.wrap(bytes, packet + 7, 9).order(ByteOrder.LITTLE_ENDIAN)
        buf.int // version
        val channels = buf.get().toInt() and 0xFF
        return VorbisInfo(channels, buf.int)
    }

    /** Duration from the last Ogg page's granule position (total samples per channel). */
    private fun seconds(bytes: ByteArray, rate: Int): Double {
        var i = bytes.size - 4
        while (i >= 0 && !(bytes[i] == 'O'.code.toByte() && bytes[i + 1] == 'g'.code.toByte() && bytes[i + 2] == 'g'.code.toByte() && bytes[i + 3] == 'S'.code.toByte())) i--
        val granule = ByteBuffer.wrap(bytes, i + 6, 8).order(ByteOrder.LITTLE_ENDIAN).long
        return granule.toDouble() / rate
    }

    @Test fun `every nature sound ships a stereo 44k OGG loop`() {
        Soundscape.nature.forEach { s ->
            val file = loop(s)
            assertTrue("${file.path} is missing", file.isFile)
            val bytes = file.readBytes()
            val info = vorbisInfo(bytes)
            assertEquals("${s.name} channels", 2, info.channels)
            assertEquals("${s.name} sample rate", 44_100, info.sampleRate)
            val secs = seconds(bytes, info.sampleRate)
            assertTrue("${s.name} is $secs s", secs in 60.0..180.0)
        }
    }

    @Test fun `nature loops stay well inside the offline size budget`() {
        val sizes = Soundscape.nature.associateWith { loop(it).length() }
        sizes.forEach { (s, size) -> assertTrue("${s.name} is $size bytes", size in 200_000L..6_000_000L) }
        assertTrue("total ${sizes.values.sum()} bytes", sizes.values.sum() < 30_000_000L)
    }
}
