package com.creadoria360.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundMusicMixerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun writesValidPcmWavAndLoopsMusicToRequestedDuration() {
        val music = wav("music.wav", 8_000, 1, shortArrayOf(16_384, -16_384))
        val output = File(temporaryFolder.root, "mixed.wav")

        BackgroundMusicMixer.mixToWav(null, music, output, 0.5f, 1)

        val data = output.readBytes()
        assertEquals("RIFF", String(data, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(data, 8, 4, Charsets.US_ASCII))
        assertEquals(8_000, ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(24))
        assertEquals(8_000 * 2 + 44, data.size)
        val samples = ByteBuffer.wrap(data, 44, data.size - 44).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(8_191, samples.short.toInt())
        assertEquals(-8_191, samples.short.toInt())
        assertEquals(8_191, samples.short.toInt())
        assertEquals(-8_191, samples.short.toInt())
    }

    @Test
    fun readsWavWithDataBeforeFormatAndOddSizedUnknownChunk() {
        val format = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(1)
            putShort(1)
            putInt(8_000)
            putInt(16_000)
            putShort(2)
            putShort(16)
        }.array()
        val data = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(16_384).putShort(-16_384).array()
        val music = wavWithChunks(
            "unusual-layout.wav",
            listOf(
                "data" to data,
                "JUNK" to byteArrayOf(1, 2, 3),
                "fmt " to format
            )
        )
        val output = File(temporaryFolder.root, "unusual-layout-mixed.wav")

        BackgroundMusicMixer.mixToWav(null, music, output, 0.5f, 1)

        val samples = ByteBuffer.wrap(output.readBytes(), 44, output.length().toInt() - 44)
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(8_191, samples.short.toInt())
        assertEquals(-8_191, samples.short.toInt())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWavWithRiffSizeLargerThanFile() {
        val music = wav("truncated-riff.wav", 8_000, 1, shortArrayOf(1_000, -1_000))
        val bytes = music.readBytes()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(4, bytes.size + 128)
        music.writeBytes(bytes)

        BackgroundMusicMixer.mixToWav(
            null,
            music,
            File(temporaryFolder.root, "truncated-riff-output.wav"),
            0.5f,
            1
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWavWithInvalidPcmByteRate() {
        val music = wav("bad-byte-rate.wav", 8_000, 1, shortArrayOf(1_000, -1_000))
        val bytes = music.readBytes()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(28, 32_000)
        music.writeBytes(bytes)

        BackgroundMusicMixer.mixToWav(
            null,
            music,
            File(temporaryFolder.root, "invalid-byte-rate.wav"),
            0.5f,
            1
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWavWithInvalidPcmBlockAlignment() {
        val music = wav("bad-alignment.wav", 8_000, 1, shortArrayOf(1_000, -1_000))
        val bytes = music.readBytes()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putShort(32, 4)
        music.writeBytes(bytes)

        BackgroundMusicMixer.mixToWav(
            null,
            music,
            File(temporaryFolder.root, "invalid-alignment.wav"),
            0.5f,
            1
        )
    }

    @Test
    fun zeroMusicVolumeKeepsNarrationUnchanged() {
        val narration = wav("voice.wav", 8_000, 1, shortArrayOf(-12_000, 6_000))
        val music = wav("music.wav", 8_000, 1, shortArrayOf(20_000, 20_000))
        val output = File(temporaryFolder.root, "voice-only.wav")

        BackgroundMusicMixer.mixToWav(narration, music, output, 0f, 1)

        val samples = ByteBuffer.wrap(output.readBytes(), 44, output.length().toInt() - 44)
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(-11_999, samples.short.toInt())
        assertEquals(5_999, samples.short.toInt())
    }

    @Test
    fun mixesNarrationAndMusicAtIndependentVolume() {
        val narration = wav("voice.wav", 8_000, 1, shortArrayOf(-8_192, -8_192))
        val music = wav("music.wav", 8_000, 1, shortArrayOf(16_384, 16_384))
        val output = File(temporaryFolder.root, "combined.wav")

        BackgroundMusicMixer.mixToWav(narration, music, output, 0.5f, 1)

        val samples = ByteBuffer.wrap(output.readBytes(), 44, output.length().toInt() - 44)
            .order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(kotlin.math.abs(samples.short.toInt()) <= 2)
    }

    @Test
    fun clipsMixedSamplesInsteadOfOverflowing() {
        val narration = wav("voice.wav", 8_000, 1, shortArrayOf(30_000, -32_000))
        val music = wav("music.wav", 8_000, 1, shortArrayOf(30_000, -32_000))
        val output = File(temporaryFolder.root, "clipped.wav")

        BackgroundMusicMixer.mixToWav(narration, music, output, 1f, 1)

        val samples = ByteBuffer.wrap(output.readBytes(), 44, output.length().toInt() - 44)
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Short.MAX_VALUE.toInt(), samples.short.toInt())
        assertEquals(-Short.MAX_VALUE.toInt(), samples.short.toInt())
    }

    @Test
    fun streamsPcmAcrossChunkBoundariesWithoutLosingSamples() {
        val samples = ShortArray(8_195) { if (it % 2 == 0) 1_000 else -1_000 }
        val narration = wav("long-voice.wav", 8_000, 1, samples)
        val music = wav("silent-music.wav", 8_000, 1, shortArrayOf(0, 0))
        val output = File(temporaryFolder.root, "streamed.wav")

        BackgroundMusicMixer.mixToWav(narration, music, output, 0f, 2)

        assertEquals(8_000 * 2 * 2 + 44L, output.length())
        val samplesOut = ByteBuffer.wrap(output.readBytes(), 44, output.length().toInt() - 44)
            .order(ByteOrder.LITTLE_ENDIAN)
        repeat(8_195) { index ->
            val expected = if (index % 2 == 0) 999 else -999
            assertEquals("sample $index", expected, samplesOut.short.toInt())
        }
        assertEquals(0, samplesOut.short.toInt())
    }

    @Test
    fun padsShortNarrationWithSilenceToMatchVideoDuration() {
        val narration = wav("voice.wav", 8_000, 1, shortArrayOf(10_000, -10_000))
        val music = wav("music.wav", 16_000, 1, shortArrayOf(0, 0))
        val output = File(temporaryFolder.root, "padded.wav")

        BackgroundMusicMixer.mixToWav(narration, music, output, 0f, 1)

        val data = output.readBytes()
        assertEquals(8_000 * 2 + 44, data.size)
        val samples = ByteBuffer.wrap(data, 44, data.size - 44).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(9_999, samples.short.toInt())
        assertEquals(-9_999, samples.short.toInt())
        repeat(8_000 - 2) { assertEquals(0, samples.short.toInt()) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMusicVolumeOutsideSupportedRange() {
        val music = wav("music.wav", 8_000, 1, shortArrayOf(1, 2))
        BackgroundMusicMixer.mixToWav(null, music, File(temporaryFolder.root, "out.wav"), 1.1f, 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonWavInput() {
        val invalid = File(temporaryFolder.root, "invalid.wav").apply { writeText("not audio") }
        BackgroundMusicMixer.mixToWav(null, invalid, File(temporaryFolder.root, "out.wav"), 0.2f, 1)
    }

    private fun wavWithChunks(name: String, chunks: List<Pair<String, ByteArray>>): File {
        val body = java.io.ByteArrayOutputStream().apply {
            write("WAVE".toByteArray(Charsets.US_ASCII))
            chunks.forEach { (id, payload) ->
                write(id.toByteArray(Charsets.US_ASCII))
                write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(payload.size).array())
                write(payload)
                if (payload.size % 2 != 0) write(0)
            }
        }.toByteArray()
        val bytes = ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(body.size)
            put(body)
        }.array()
        return File(temporaryFolder.root, name).apply { writeBytes(bytes) }
    }

    private fun wav(name: String, sampleRate: Int, channels: Int, samples: ShortArray): File {
        val pcmSize = samples.size * 2
        val bytes = ByteBuffer.allocate(44 + pcmSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(sampleRate * channels * 2)
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmSize)
            samples.forEach { putShort(it) }
        }.array()
        return File(temporaryFolder.root, name).apply { writeBytes(bytes) }
    }
}
