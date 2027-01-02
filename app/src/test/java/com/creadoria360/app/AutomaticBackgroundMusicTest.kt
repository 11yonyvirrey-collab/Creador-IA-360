package com.creadoria360.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AutomaticBackgroundMusicTest {
    @Test
    fun detectsMoodFromScriptTheme() {
        assertEquals(AutomaticBackgroundMusic.Mood.SUSPENSE, AutomaticBackgroundMusic.detectMood("Un misterio en la estación"))
        assertEquals(AutomaticBackgroundMusic.Mood.EPIC, AutomaticBackgroundMusic.detectMood("Una gran aventura de héroes"))
        assertEquals(AutomaticBackgroundMusic.Mood.HAPPY, AutomaticBackgroundMusic.detectMood("Una comedia divertida"))
        assertEquals(AutomaticBackgroundMusic.Mood.CALM, AutomaticBackgroundMusic.detectMood("Una tarde en el jardín"))
    }

    @Test
    fun generatesValidPcmWavForRequestedDuration() {
        val file = File.createTempFile("auto-music-test", ".wav")
        try {
            val mood = AutomaticBackgroundMusic.generate(file, 2, "Una aventura épica")
            assertEquals(AutomaticBackgroundMusic.Mood.EPIC, mood)
            assertEquals(44L + 22_050L * 2L * 2L, file.length())
            val header = ByteArray(44)
            file.inputStream().use { assertEquals(44, it.read(header)) }
            assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
            val format = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(22_050, format.getInt(24))
            assertTrue(file.length() > 44L)
        } finally {
            file.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidDuration() {
        AutomaticBackgroundMusic.generate(File("unused.wav"), 0, "prueba")
    }
}
