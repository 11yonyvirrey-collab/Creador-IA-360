package com.creadoria360.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * Mixes local 16-bit PCM WAV music with optional narration.
 * Music is looped to the requested video duration and attenuated independently.
 */
internal object BackgroundMusicMixer {
    private data class Pcm(val bytes: ByteArray, val sampleRate: Int, val channels: Int) {
        val frames: Int get() = bytes.size / (channels * 2)
    }

    fun mixToWav(
        narrationWav: File?,
        musicWav: File,
        outputWav: File,
        musicVolume: Float,
        durationSeconds: Int
    ): File {
        require(durationSeconds in 1..600) { "La duración del audio no es válida." }
        require(musicVolume in 0f..1f) { "El volumen de música debe estar entre 0 y 100%." }
        val music = readPcm(musicWav)
        val narration = narrationWav?.let(::readPcm)
        val sampleRate = narration?.sampleRate ?: music.sampleRate
        val channels = narration?.channels ?: music.channels
        val frameCount = Math.multiplyExact(sampleRate, durationSeconds)
        val pcmBytes = ByteArray(Math.multiplyExact(Math.multiplyExact(frameCount, channels), 2))
        val output = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until frameCount) {
            val narrationFrame = narration?.let { sampleFrame(it, frame, sampleRate, channels, false) }
            val musicFrame = sampleFrame(music, frame, sampleRate, channels, true)
            for (channel in 0 until channels) {
                val voice = narrationFrame?.get(channel) ?: 0f
                val background = musicFrame[channel] * musicVolume
                val mixed = (voice + background).coerceIn(-1f, 1f)
                output.putShort((mixed * 32767f).toInt().toShort())
            }
        }
        writeWav(outputWav, pcmBytes, sampleRate, channels)
        return outputWav
    }

    private fun sampleFrame(source: Pcm, targetFrame: Int, targetRate: Int, targetChannels: Int, loop: Boolean): FloatArray {
        val position = targetFrame.toDouble() * source.sampleRate / targetRate
        var first = floor(position).toInt()
        val fraction = (position - first).toFloat()
        if (loop) first %= source.frames
        if (first >= source.frames) return FloatArray(targetChannels)
        val second = if (loop) (first + 1) % source.frames else minOf(first + 1, source.frames - 1)
        return FloatArray(targetChannels) { targetChannel ->
            fun value(frame: Int): Float {
                val sourceChannel = if (source.channels == 1) 0 else minOf(targetChannel, source.channels - 1)
                val offset = (frame * source.channels + sourceChannel) * 2
                val low = source.bytes[offset].toInt() and 0xff
                val high = source.bytes[offset + 1].toInt()
                var sample = low or (high shl 8)
                if (sample >= 32768) sample -= 65536
                return sample / 32768f
            }
            value(first) * (1f - fraction) + value(second) * fraction
        }
    }

    private fun readPcm(file: File): Pcm {
        require(file.isFile && file.length() in 45L..150_000_000L) {
            "El archivo WAV está vacío o es demasiado grande."
        }
        val data = file.readBytes()
        require(String(data, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(data, 8, 4, Charsets.US_ASCII) == "WAVE") {
            "Formato no compatible. Selecciona un archivo WAV PCM."
        }
        val header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var encoding = -1
        var channels = 0
        var sampleRate = 0
        var bits = 0
        var pcmOffset = -1
        var pcmSize = 0
        while (offset + 8 <= data.size) {
            val chunk = String(data, offset, 4, Charsets.US_ASCII)
            val size = header.getInt(offset + 4).toLong() and 0xffffffffL
            val start = offset + 8
            if (size > Int.MAX_VALUE || start.toLong() + size > data.size) break
            when (chunk) {
                "fmt " -> if (size >= 16) {
                    encoding = header.getShort(start).toInt() and 0xffff
                    channels = header.getShort(start + 2).toInt() and 0xffff
                    sampleRate = header.getInt(start + 4)
                    bits = header.getShort(start + 14).toInt() and 0xffff
                }
                "data" -> { pcmOffset = start; pcmSize = size.toInt(); break }
            }
            offset = start + size.toInt() + (size.toInt() and 1)
        }
        require(encoding == 1 && bits == 16 && channels in 1..2 &&
            sampleRate in 8_000..96_000 && pcmOffset >= 0 && pcmSize >= channels * 2) {
            "Solo se admiten archivos WAV PCM de 16 bits, mono o estéreo."
        }
        val frameBytes = channels * 2
        val usableSize = pcmSize - pcmSize % frameBytes
        return Pcm(data.copyOfRange(pcmOffset, pcmOffset + usableSize), sampleRate, channels)
    }

    private fun writeWav(file: File, pcm: ByteArray, sampleRate: Int, channels: Int) {
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcm.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcm.size)
        }.array()
        file.parentFile?.mkdirs()
        file.outputStream().buffered().use { it.write(header); it.write(pcm) }
    }
}
