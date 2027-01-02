package com.creadoria360.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Creates an original, lightweight instrumental bed locally. No network, bundled
 * copyrighted tracks, microphone, or API key is required.
 */
internal object AutomaticBackgroundMusic {
    enum class Mood { CALM, HAPPY, SUSPENSE, EPIC }

    private data class Arrangement(
        val mood: Mood,
        val tempo: Double,
        val chords: Array<DoubleArray>,
        val melody: DoubleArray
    )

    fun detectMood(description: String): Mood {
        val text = description.lowercase()
        return when {
            listOf("misterio", "miedo", "terror", "suspenso", "secreto", "peligro", "desaparece").any(text::contains) -> Mood.SUSPENSE
            listOf("acción", "accion", "batalla", "héroe", "heroe", "aventura", "épico", "epico", "victoria").any(text::contains) -> Mood.EPIC
            listOf("comedia", "divert", "fiesta", "alegr", "feliz", "humor", "baile").any(text::contains) -> Mood.HAPPY
            else -> Mood.CALM
        }
    }

    fun generate(output: File, durationSeconds: Int, description: String): Mood {
        require(durationSeconds in 1..600) { "La duración de la música no es válida." }
        val arrangement = arrangement(detectMood(description))
        val sampleRate = 22_050
        val channels = 1
        val frameCount = Math.multiplyExact(sampleRate, durationSeconds)
        val dataBytes = Math.multiplyExact(frameCount, 2)
        require(dataBytes <= Int.MAX_VALUE - 36) { "La música supera el tamaño WAV compatible." }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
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
            putInt(dataBytes)
        }.array()
        output.parentFile?.mkdirs()
        output.outputStream().buffered().use { stream ->
            stream.write(header)
            val chunkFrames = 4_096
            var start = 0
            val beatSeconds = 60.0 / arrangement.tempo
            while (start < frameCount) {
                val count = minOf(chunkFrames, frameCount - start)
                val chunk = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
                repeat(count) { offset ->
                    val frame = start + offset
                    val time = frame.toDouble() / sampleRate
                    val beat = time / beatSeconds
                    val chordIndex = (beat / 4.0).toInt() % arrangement.chords.size
                    val chord = arrangement.chords[chordIndex]
                    var pad = 0.0
                    for (note in chord) {
                        val frequency = 440.0 * Math.pow(2.0, (note - 69.0) / 12.0)
                        pad += sin(2.0 * PI * frequency * time) * 0.55
                        pad += sin(2.0 * PI * frequency * 0.5 * time) * 0.18
                    }
                    val beatPhase = beat - kotlin.math.floor(beat)
                    val melodyIndex = (beat.toInt() % arrangement.melody.size)
                    val melodyFrequency = 440.0 * Math.pow(2.0, (arrangement.melody[melodyIndex] - 69.0) / 12.0)
                    val pluckEnvelope = exp(-beatPhase * 9.0)
                    val pluck = sin(2.0 * PI * melodyFrequency * time) * pluckEnvelope * 0.16
                    val fadeIn = (time / 1.8).coerceIn(0.0, 1.0)
                    val remaining = (durationSeconds - time)
                    val fadeOut = (remaining / 2.2).coerceIn(0.0, 1.0)
                    val envelope = minOf(fadeIn, fadeOut)
                    val sample = ((pad / 2.2) * 0.20 + pluck) * envelope
                    chunk.putShort((sample.coerceIn(-0.85, 0.85) * 32767.0).toInt().toShort())
                }
                stream.write(chunk.array())
                start += count
            }
        }
        check(output.isFile && output.length() == 44L + dataBytes) {
            "No se pudo crear la música automática."
        }
        return arrangement.mood
    }

    private fun arrangement(mood: Mood): Arrangement = when (mood) {
        Mood.CALM -> Arrangement(
            mood, 78.0,
            arrayOf(doubleArrayOf(60.0, 64.0, 67.0), doubleArrayOf(57.0, 60.0, 64.0), doubleArrayOf(53.0, 57.0, 60.0), doubleArrayOf(55.0, 59.0, 62.0)),
            doubleArrayOf(72.0, 76.0, 79.0, 76.0, 74.0, 72.0, 67.0, 72.0)
        )
        Mood.HAPPY -> Arrangement(
            mood, 112.0,
            arrayOf(doubleArrayOf(60.0, 64.0, 67.0), doubleArrayOf(55.0, 59.0, 62.0), doubleArrayOf(57.0, 60.0, 64.0), doubleArrayOf(53.0, 57.0, 60.0)),
            doubleArrayOf(72.0, 76.0, 79.0, 84.0, 79.0, 76.0, 74.0, 76.0)
        )
        Mood.SUSPENSE -> Arrangement(
            mood, 68.0,
            arrayOf(doubleArrayOf(57.0, 60.0, 64.0), doubleArrayOf(58.0, 61.0, 65.0), doubleArrayOf(53.0, 57.0, 60.0), doubleArrayOf(55.0, 58.0, 62.0)),
            doubleArrayOf(69.0, 72.0, 70.0, 65.0, 69.0, 72.0, 77.0, 72.0)
        )
        Mood.EPIC -> Arrangement(
            mood, 96.0,
            arrayOf(doubleArrayOf(57.0, 60.0, 64.0), doubleArrayOf(53.0, 57.0, 60.0), doubleArrayOf(60.0, 64.0, 67.0), doubleArrayOf(55.0, 59.0, 62.0)),
            doubleArrayOf(69.0, 72.0, 76.0, 79.0, 76.0, 72.0, 74.0, 76.0)
        )
    }
}
