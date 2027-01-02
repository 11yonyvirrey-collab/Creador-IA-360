package com.creadoria360.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Creates offline Spanish narration with Supertonic when available or Android TTS as fallback, then muxes it
 * into the locally rendered MP4. No microphone or network permission is used.
 */
internal object NarrationAudio {
    private data class PcmWav(val bytes: ByteArray, val sampleRate: Int, val channels: Int)

     suspend fun createNarration(
        context: Context,
        text: String,
        wavFile: File,
        pitch: Float = 1.0f,
        voiceIndex: Int? = null,
        neuralSession: SupertonicVoiceSession? = null,
        neuralVoiceId: Int = 0
    ) {
        val cleanText = text.trim().take(12_000)
        require(cleanText.isNotBlank()) { "No hay texto para narrar." }
        if (neuralSession != null) {
            try {
                neuralSession.synthesize(cleanText, wavFile, neuralVoiceId)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep export available if the optional neural model fails at runtime.
                wavFile.delete()
            }
        }
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine<Unit> { continuation ->
                var engine: TextToSpeech? = null
                var finished = false
                fun finish(error: Throwable? = null) {
                    if (finished) return
                    finished = true
                    runCatching { engine?.shutdown() }
                    if (continuation.isActive) {
                        if (error == null) continuation.resume(Unit)
                        else continuation.resumeWithException(error)
                    }
                }
                continuation.invokeOnCancellation { runCatching { engine?.shutdown() } }
                engine = TextToSpeech(context.applicationContext) { status ->
                    val tts = engine ?: return@TextToSpeech
                    if (status != TextToSpeech.SUCCESS) {
                        finish(IllegalStateException("No se pudo iniciar el motor de voz de Android."))
                        return@TextToSpeech
                    }
                    val language = tts.setLanguage(Locale("es", "MX"))
                    if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                        finish(IllegalStateException("El dispositivo no tiene una voz española compatible."))
                        return@TextToSpeech
                    }
                    tts.setSpeechRate(1.0f)
                    // Prefer distinct, already-installed offline Spanish voices. Never
                    // select a network voice or download anything during export.
                    val localSpanishVoices = tts.voices.orEmpty()
                        .filter { it.locale.language == "es" && !it.isNetworkConnectionRequired }
                        .sortedWith(compareBy({ it.locale.country != "MX" }, { -it.quality }, { it.name }))
                    val selectedVoice = voiceIndex?.takeIf { localSpanishVoices.isNotEmpty() }
                        ?.let { localSpanishVoices[Math.floorMod(it, localSpanishVoices.size)] }
                    if (selectedVoice != null) {
                        runCatching { tts.voice = selectedVoice }
                    }
                    // If Android exposes only one local Spanish voice, keep a natural pitch; do not fake speaker identities.
                    tts.setPitch(if (localSpanishVoices.size > 1 && selectedVoice != null) 1.0f else pitch.coerceIn(0.5f, 2.0f))
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String) = Unit
                        override fun onDone(utteranceId: String) = finish()
                        override fun onError(utteranceId: String) =
                            finish(IllegalStateException("El motor de voz no pudo crear la narración."))
                    })
                    wavFile.parentFile?.mkdirs()
                    val result = tts.synthesizeToFile(cleanText, android.os.Bundle(), wavFile, "creador360-narration")
                    if (result == TextToSpeech.ERROR) {
                        finish(IllegalStateException("No se pudo sintetizar la narración en este dispositivo."))
                    }
                }
            }
        }
        check(wavFile.isFile && wavFile.length() > 44L) {
            "El motor de voz no generó un archivo de audio válido."
        }
    }

    fun muxVideoWithNarration(videoFile: File, wavFile: File, outputFile: File, durationSeconds: Int) {
        require(videoFile.isFile && videoFile.length() > 0L) {
            "No se encontró el MP4 de video que se va a combinar con el audio."
        }
        require(wavFile.isFile && wavFile.length() > 44L) {
            "No se encontró la pista WAV de narración."
        }
        check(!outputFile.exists()) {
            "El archivo de salida de audio y video ya existe; se canceló para no sobrescribirlo."
        }
        val encodedAudio = File(outputFile.parentFile, outputFile.nameWithoutExtension + "-voice.m4a")
        try {
            val decoded = readPcmWav(wavFile)
            val pcm = decoded.copy(
                bytes = PcmAudioDuration.trim(
                    decoded.bytes,
                    decoded.sampleRate,
                    decoded.channels,
                    durationSeconds
                )
            )
            encodeAac(pcm, encodedAudio)
            check(encodedAudio.isFile && encodedAudio.length() > 0L) {
                "El codificador AAC no produjo una pista de audio."
            }
            muxTracks(videoFile, encodedAudio, outputFile)
            check(outputFile.isFile && outputFile.length() > 0L) {
                "No se pudo finalizar el MP4 con audio."
            }
        } catch (error: Throwable) {
            // Never leave a partial muxed file that could be mistaken for a completed export.
            outputFile.delete()
            throw error
        } finally {
            encodedAudio.delete()
        }
    }

    private fun readPcmWav(file: File): PcmWav {
        val data = file.readBytes()
        require(data.size >= 44 && String(data, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(data, 8, 4, Charsets.US_ASCII) == "WAVE") {
            "El motor de voz devolvió un WAV no compatible."
        }
        val header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var format = -1
        var channels = 0
        var sampleRate = 0
        var bits = 0
        var pcmOffset = -1
        var pcmSize = 0
        while (offset + 8 <= data.size) {
            val chunk = String(data, offset, 4, Charsets.US_ASCII)
            val size = header.getInt(offset + 4).coerceAtLeast(0)
            val start = offset + 8
            if (start + size > data.size) break
            when (chunk) {
                "fmt " -> if (size >= 16) {
                    format = header.getShort(start).toInt() and 0xffff
                    channels = header.getShort(start + 2).toInt() and 0xffff
                    sampleRate = header.getInt(start + 4)
                    bits = header.getShort(start + 14).toInt() and 0xffff
                }
                "data" -> {
                    pcmOffset = start
                    pcmSize = size
                    break
                }
            }
            offset = start + size + (size and 1)
        }
        require(format == 1 && bits == 16 && channels in 1..2 && sampleRate >= 8_000 &&
            pcmOffset >= 0 && pcmSize > 0) {
            "El formato de audio de la voz no es PCM de 16 bits compatible."
        }
        val frameBytes = channels * 2
        val usableSize = pcmSize - (pcmSize % frameBytes)
        return PcmWav(data.copyOfRange(pcmOffset, pcmOffset + usableSize), sampleRate, channels)
    }

    private fun encodeAac(pcm: PcmWav, output: File) {
        val format = MediaFormat.createAudioFormat("audio/mp4a-latm", pcm.sampleRate, pcm.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val encoder = MediaCodec.createEncoderByType("audio/mp4a-latm")
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var track = -1
        var inputOffset = 0
        var inputEnded = false
        var outputEnded = false
        val info = MediaCodec.BufferInfo()
        val frameBytes = pcm.channels * 2
        try {
            val outputMuxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = outputMuxer
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = encoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val input = encoder.getInputBuffer(inputIndex)
                            ?: error("No se pudo acceder al búfer de audio.")
                        input.clear()
                        val remaining = pcm.bytes.size - inputOffset
                        if (remaining <= 0) {
                            val pts = pcm.bytes.size.toLong() * 1_000_000L / (pcm.sampleRate.toLong() * frameBytes)
                            encoder.queueInputBuffer(inputIndex, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            var count = minOf(input.remaining(), remaining)
                            count -= count % frameBytes
                            if (count == 0) count = minOf(remaining, frameBytes)
                            input.put(pcm.bytes, inputOffset, count)
                            val pts = inputOffset.toLong() * 1_000_000L / (pcm.sampleRate.toLong() * frameBytes)
                            encoder.queueInputBuffer(inputIndex, 0, count, pts, 0)
                            inputOffset += count
                        }
                    }
                }
                val outputIndex = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted) { "El formato AAC cambió inesperadamente." }
                        track = outputMuxer.addTrack(encoder.outputFormat)
                        outputMuxer.start()
                        muxerStarted = true
                    }
                    outputIndex >= 0 -> {
                        val buffer = encoder.getOutputBuffer(outputIndex)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(muxerStarted) { "No se pudo iniciar el contenedor de audio." }
                            buffer!!.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            outputMuxer.writeSampleData(track, buffer, info)
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }
    }

    private fun muxTracks(videoFile: File, audioFile: File, outputFile: File) {
        var video: MediaExtractor? = null
        var audio: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val videoExtractor = MediaExtractor().also { video = it }
            val audioExtractor = MediaExtractor().also { audio = it }
            val outputMuxer = MediaMuxer(
                outputFile.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            ).also { muxer = it }
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)
            val videoTrack = (0 until videoExtractor.trackCount).firstOrNull {
                videoExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("El MP4 temporal no contiene una pista de video.")
            val audioTrack = (0 until audioExtractor.trackCount).firstOrNull {
                audioExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            } ?: error("No se pudo crear la pista AAC de narración.")
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            // Encoded video formats may expose KEY_DURATION as zero or an estimate.
            // Using that value to trim audio can silently discard the entire soundtrack.
            // Both audio sources are already prepared for the selected video duration.
            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)
            val outVideoTrack = outputMuxer.addTrack(videoFormat)
            val outAudioTrack = outputMuxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
            outputMuxer.start()
            started = true
            // KEY_MAX_INPUT_SIZE is a useful baseline on API 26–27. On API 28+
            // MediaExtractor exposes the exact pending sample size, so grow buffers
            // before reading instead of silently truncating large encoded samples.
            fun initialSampleBuffer(format: MediaFormat): ByteBuffer {
                val hintedSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(0)
                } else 0
                return ByteBuffer.allocate(maxOf(1 shl 20, hintedSize))
            }
            var videoBuffer = initialSampleBuffer(videoFormat)
            var audioBuffer = initialSampleBuffer(audioExtractor.getTrackFormat(audioTrack))
            val videoInfo = MediaCodec.BufferInfo()
            val audioInfo = MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            while (!videoDone || !audioDone) {
                val videoTime = if (videoDone) Long.MAX_VALUE else videoExtractor.sampleTime
                val audioTime = if (audioDone) Long.MAX_VALUE else audioExtractor.sampleTime
                val useVideo = videoTime <= audioTime
                val extractor = if (useVideo) videoExtractor else audioExtractor
                val time = if (useVideo) videoTime else audioTime
                if (time < 0) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                var buffer = if (useVideo) videoBuffer else audioBuffer
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val sampleSize = extractor.sampleSize
                    if (sampleSize > buffer.capacity().toLong()) {
                        require(sampleSize in 1..Int.MAX_VALUE.toLong()) {
                            "La muestra de audio o video supera el tamaño compatible."
                        }
                        buffer = ByteBuffer.allocate(sampleSize.toInt())
                        if (useVideo) videoBuffer = buffer else audioBuffer = buffer
                    }
                }
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                val info = if (useVideo) videoInfo else audioInfo
                info.set(0, size, time, extractor.sampleFlags)
                outputMuxer.writeSampleData(if (useVideo) outVideoTrack else outAudioTrack, buffer, info)
                extractor.advance()
            }
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { video?.release() }
            runCatching { audio?.release() }
        }
    }
}

/** Keeps synthesized narration within the exact duration selected for the video. */
internal object PcmAudioDuration {
    fun trim(bytes: ByteArray, sampleRate: Int, channels: Int, durationSeconds: Int): ByteArray {
        require(sampleRate > 0 && channels in 1..2) { "Formato PCM no válido." }
        require(durationSeconds in 1..600) { "Duración de audio no válida." }
        val frameBytes = channels * 2
        val maxBytes = Math.multiplyExact(
            Math.multiplyExact(sampleRate.toLong(), durationSeconds.toLong()),
            frameBytes.toLong()
        )
        val usableBytes = minOf(bytes.size.toLong(), maxBytes).toInt()
        return bytes.copyOf(usableBytes - usableBytes % frameBytes)
    }
}
