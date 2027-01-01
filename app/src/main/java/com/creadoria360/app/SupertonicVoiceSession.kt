package com.creadoria360.app

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One reusable native TTS session for a complete video export. */
internal class SupertonicVoiceSession(modelDirectory: File) : Closeable {
    private val engine: OfflineTts

    init {
        val supertonic = OfflineTtsSupertonicModelConfig.builder()
            .setDurationPredictor(File(modelDirectory, "duration_predictor.int8.onnx").absolutePath)
            .setTextEncoder(File(modelDirectory, "text_encoder.int8.onnx").absolutePath)
            .setVectorEstimator(File(modelDirectory, "vector_estimator.int8.onnx").absolutePath)
            .setVocoder(File(modelDirectory, "vocoder.int8.onnx").absolutePath)
            .setTtsJson(File(modelDirectory, "tts.json").absolutePath)
            .setUnicodeIndexer(File(modelDirectory, "unicode_indexer.bin").absolutePath)
            .setVoiceStyle(File(modelDirectory, "voice.bin").absolutePath)
            .build()

        val model = OfflineTtsModelConfig.builder()
            .setSupertonic(supertonic)
            .setNumThreads(2)
            .setDebug(false)
            .setProvider("cpu")
            .build()
        val config = OfflineTtsConfig.builder()
            .setModel(model)
            .build()
        engine = OfflineTts(config)

        if (engine.numSpeakers < 10) {
            engine.release()
            error("El modelo no contiene las diez voces esperadas.")
        }
    }

    suspend fun synthesize(text: String, output: File, voiceId: Int) = withContext(Dispatchers.Default) {
        require(voiceId in 0 until engine.numSpeakers) { "Identificador de voz no válido." }
        val cleanText = text.trim().take(12_000)
        require(cleanText.isNotBlank()) { "No hay texto para sintetizar." }
        val generationConfig = GenerationConfig().apply {
            sid = voiceId
            numSteps = 8
            speed = 1.0f
            extra = mapOf("lang" to "es")
        }
        val audio = synchronized(engine) {
            engine.generateWithConfig(cleanText, generationConfig)
        }
        require(audio.sampleRate in 8_000..96_000 && audio.samples.isNotEmpty()) {
            "El motor neuronal no generó audio válido."
        }
        writePcmWav(output, audio.samples, audio.sampleRate)
    }

    override fun close() {
        engine.release()
    }

    private fun writePcmWav(file: File, samples: FloatArray, sampleRate: Int) {
        val dataBytesLong = samples.size.toLong() * 2L
        require(dataBytesLong in 2L..Int.MAX_VALUE.toLong() - 36L) {
            "El audio generado supera el tamaño WAV compatible."
        }
        val dataBytes = dataBytesLong.toInt()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()
        file.parentFile?.mkdirs()
        file.outputStream().buffered().use { output ->
            output.write(header)
            val chunkSamples = 8 * 1024
            val chunk = ByteBuffer.allocate(chunkSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
            var index = 0
            while (index < samples.size) {
                chunk.clear()
                val count = minOf(chunkSamples, samples.size - index)
                repeat(count) { offset ->
                    val normalized = samples[index + offset].coerceIn(-1.0f, 1.0f)
                    chunk.putShort((normalized * 32767.0f).toInt().toShort())
                }
                output.write(chunk.array(), 0, count * 2)
                index += count
            }
        }
        check(file.isFile && file.length() == 44L + dataBytes) {
            "No se pudo escribir el WAV neuronal."
        }
    }

    companion object {
        /** Stable assignment: M1, F1, M2, F2 ... */
        fun characterVoiceId(index: Int): Int {
            val slot = Math.floorMod(index, 10)
            return when (slot) {
                0 -> 5
                1 -> 0
                2 -> 6
                3 -> 1
                4 -> 7
                5 -> 2
                6 -> 8
                7 -> 3
                8 -> 9
                else -> 4
            }
        }
    }
}