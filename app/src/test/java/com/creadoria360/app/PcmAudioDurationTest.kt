package com.creadoria360.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmAudioDurationTest {
    @Test
    fun trimsLongMonoNarrationToSelectedDuration() {
        val pcm = ByteArray(8_000 * 2 * 3) { (it % 127).toByte() }

        val trimmed = PcmAudioDuration.trim(pcm, sampleRate = 8_000, channels = 1, durationSeconds = 2)

        assertArrayEquals(pcm.copyOf(8_000 * 2 * 2), trimmed)
    }

    @Test
    fun trimsStereoAudioOnlyAtCompleteSampleFrames() {
        val pcm = ByteArray(48_000 * 2 * 2 * 2 + 3) { (it % 101).toByte() }

        val trimmed = PcmAudioDuration.trim(pcm, sampleRate = 48_000, channels = 2, durationSeconds = 2)

        assertArrayEquals(pcm.copyOf(48_000 * 2 * 2 * 2), trimmed)
        assertEquals(0, trimmed.size % 4)
    }

    @Test
    fun keepsShortNarrationUnchanged() {
        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6)

        val trimmed = PcmAudioDuration.trim(pcm, sampleRate = 8_000, channels = 1, durationSeconds = 2)

        assertArrayEquals(pcm, trimmed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedDuration() {
        PcmAudioDuration.trim(byteArrayOf(1, 2), sampleRate = 8_000, channels = 1, durationSeconds = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedChannelCount() {
        PcmAudioDuration.trim(byteArrayOf(1, 2), sampleRate = 8_000, channels = 3, durationSeconds = 2)
    }
}
