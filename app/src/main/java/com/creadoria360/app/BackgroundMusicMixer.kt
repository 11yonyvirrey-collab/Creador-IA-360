package com.creadoria360.app

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * Mixes local 16-bit PCM WAV music with optional narration.
 * Music is looped to the requested video duration and attenuated independently.
 */
internal object BackgroundMusicMixer {
    /**
     * Owns the decoder's final PCM buffer and exposes only its populated region.
     * ByteArrayOutputStream.toByteArray() would allocate and copy the entire track.
     */
    private class PcmAccumulator : ByteArrayOutputStream() {
        fun asPcm(sampleRate: Int, channels: Int): Pcm {
            val frameBytes = channels * 2
            val usableSize = count - count % frameBytes
            return Pcm(buf, sampleRate, channels, 0, usableSize)
        }
    }

    private data class Pcm(
        val bytes: ByteArray,
        val sampleRate: Int,
        val channels: Int,
        val offset: Int = 0,
        val byteCount: Int = bytes.size
    ) {
        val frames: Int get() = byteCount / (channels * 2)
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
        require(music.frames > 0) { "La pista de música no contiene audio." }
        val narration = narrationWav?.let(::readPcm)
        val sampleRate = narration?.sampleRate ?: music.sampleRate
        val channels = narration?.channels ?: music.channels
        val frameCount = Math.multiplyExact(sampleRate, durationSeconds)
        val dataSize = Math.multiplyExact(Math.multiplyExact(frameCount, channels), 2)
        writeWavStreaming(outputWav, sampleRate, channels, dataSize) { stream ->
            // Keep only a small PCM window in memory instead of allocating the full
            // soundtrack (which can exceed 200 MB for long, high-rate stereo audio).
            val chunkFrames = 8_192
            var frame = 0
            while (frame < frameCount) {
                val framesInChunk = minOf(chunkFrames, frameCount - frame)
                val chunk = ByteBuffer.allocate(framesInChunk * channels * 2)
                    .order(ByteOrder.LITTLE_ENDIAN)
                repeat(framesInChunk) {
                    for (channel in 0 until channels) {
                        val voice = narration?.let { sampleAt(it, frame, sampleRate, channel, false) } ?: 0f
                        val background = sampleAt(music, frame, sampleRate, channel, true) * musicVolume
                        val mixed = (voice + background).coerceIn(-1f, 1f)
                        chunk.putShort((mixed * 32767f).toInt().toShort())
                    }
                    frame++
                }
                stream.write(chunk.array())
            }
        }
        return outputWav
    }

    private fun sampleAt(
        source: Pcm,
        targetFrame: Int,
        targetRate: Int,
        targetChannel: Int,
        loop: Boolean
    ): Float {
        val position = targetFrame.toDouble() * source.sampleRate / targetRate
        var first = floor(position).toInt()
        val fraction = (position - first).toFloat()
        if (loop) first %= source.frames
        if (first >= source.frames) return 0f
        val second = if (loop) (first + 1) % source.frames else minOf(first + 1, source.frames - 1)
        val sourceChannel = if (source.channels == 1) 0 else minOf(targetChannel, source.channels - 1)
        fun value(frame: Int): Float {
            val byteOffset = source.offset + (frame * source.channels + sourceChannel) * 2
            val low = source.bytes[byteOffset].toInt() and 0xff
            val high = source.bytes[byteOffset + 1].toInt()
            var sample = low or (high shl 8)
            if (sample >= 32768) sample -= 65536
            return sample / 32768f
        }
        return value(first) * (1f - fraction) + value(second) * fraction
    }

    private fun readPcm(file: File): Pcm {
        require(file.isFile && file.length() in 1L..150_000_000L) {
            "El archivo de audio está vacío o supera 150 MB."
        }
        val wav = runCatching { readPcmWav(file) }.getOrNull()
        if (wav != null) return wav
        require(isRecognizedCompressedAudio(file)) {
            "Formato no reconocido. Selecciona WAV PCM, MP3, M4A o AAC."
        }
        return decodeWithAndroid(file)
    }

    /** Reject arbitrary files before invoking Android native media APIs (also keeps JVM tests deterministic). */
    private fun isRecognizedCompressedAudio(file: File): Boolean {
        val header = ByteArray(12)
        val count = file.inputStream().use { it.read(header) }
        if (count < 4) return false
        fun ascii(offset: Int, value: String): Boolean =
            count >= offset + value.length &&
                String(header, offset, value.length, Charsets.US_ASCII) == value
        if (ascii(0, "ID3")) return true // MP3 with ID3 metadata
        if (ascii(4, "ftyp")) return true // M4A/MP4 audio container
        val first = header[0].toInt() and 0xff
        val second = header[1].toInt() and 0xff
        if (first == 0xff && (second and 0xf6) == 0xf0) return true // ADTS AAC
        if (first == 0xff && (second and 0xe0) == 0xe0) return true // MPEG audio frame
        return false
    }

    private fun readPcmWav(file: File): Pcm? {
        // Compressed inputs are decoded by MediaExtractor below. Check the container
        // signature before reading a WAV payload, otherwise an MP3/M4A could be
        // needlessly loaded in full into RAM just to be rejected here.
        val isWave = file.inputStream().use { input ->
            val signature = ByteArray(12)
            var read = 0
            while (read < signature.size) {
                val count = input.read(signature, read, signature.size - read)
                if (count < 0) break
                read += count
            }
            read == signature.size &&
                String(signature, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(signature, 8, 4, Charsets.US_ASCII) == "WAVE"
        }
        if (!isWave || file.length() < 45L) return null
        val data = file.readBytes()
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
        if (encoding != 1 || bits != 16 || channels !in 1..2 ||
            sampleRate !in 8_000..96_000 || pcmOffset < 0 || pcmSize < channels * 2) return null
        val frameBytes = channels * 2
        val usableSize = pcmSize - pcmSize % frameBytes
        // Keep the parsed WAV buffer and address its PCM region directly. Copying the
        // data chunk here would temporarily duplicate up to 150 MB per input track.
        return Pcm(data, sampleRate, channels, pcmOffset, usableSize)
    }

    /** Decode common device-supported formats (MP3, AAC/M4A and compressed WAV) to PCM. */
    private fun decodeWithAndroid(file: File): Pcm {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No se encontró una pista de audio. Usa WAV, MP3, M4A o AAC.")
            val inputFormat = extractor.getTrackFormat(track)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("El formato de audio no es compatible.")
            extractor.selectTrack(track)
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            val decoded = PcmAccumulator()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val input = decoder.getInputBuffer(inputIndex)
                            ?: error("No se pudo leer el búfer de audio.")
                        input.clear()
                        val size = extractor.readSampleData(input, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                            extractor.advance()
                        }
                    }
                }

                val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = decoder.outputFormat
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
                            format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    }
                    outputIndex >= 0 -> {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val buffer = decoder.getOutputBuffer(outputIndex)
                                ?: error("No se pudo obtener el audio decodificado.")
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            when (pcmEncoding) {
                                AudioFormat.ENCODING_PCM_16BIT -> {
                                    val chunk = ByteArray(buffer.remaining())
                                    buffer.get(chunk)
                                    decoded.write(chunk)
                                }
                                AudioFormat.ENCODING_PCM_FLOAT -> {
                                    buffer.order(ByteOrder.LITTLE_ENDIAN)
                                    while (buffer.remaining() >= 4) {
                                        val value = buffer.float.coerceIn(-1f, 1f)
                                        val sample = (value * 32767f).toInt().toShort()
                                        decoded.write(sample.toInt() and 0xff)
                                        decoded.write((sample.toInt() shr 8) and 0xff)
                                    }
                                }
                                else -> error("Android devolvió un formato PCM no compatible.")
                            }
                            require(decoded.size() <= 150_000_000) {
                                "El audio decodificado supera el límite de memoria de 150 MB."
                            }
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
            require(sampleRate in 8_000..96_000 && channels in 1..2 && decoded.size() >= channels * 2) {
                "No se pudo decodificar una pista de audio mono o estéreo compatible."
            }
            // Reuse the accumulator's owned buffer; do not duplicate up to 150 MB
            // with ByteArrayOutputStream.toByteArray() after decoding has completed.
            return decoded.asPcm(sampleRate, channels)
        } catch (error: Exception) {
            throw IllegalArgumentException(
                error.message?.takeIf { it.isNotBlank() }
                    ?: "Formato no compatible. Prueba WAV PCM, MP3, M4A o AAC.", error
            )
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            extractor.release()
        }
    }

    private fun writeWavStreaming(
        file: File,
        sampleRate: Int,
        channels: Int,
        pcmSize: Int,
        writePcm: (java.io.OutputStream) -> Unit
    ) {
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmSize)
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
            putInt(pcmSize)
        }.array()
        file.parentFile?.mkdirs()
        try {
            file.outputStream().buffered().use { stream ->
                stream.write(header)
                writePcm(stream)
            }
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }
}
