package com.creadoria360.app

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Synthesizes each parsed character line separately, then joins the PCM clips
 * in screenplay order. Supertonic provides distinct speaker IDs when installed;
 * Android's local Spanish voices remain the offline fallback.
 */
internal object CharacterDialogueAudio {
    fun narrationText(script: String): String = buildString {
        var inDialogue = false
        var insideScene = false
        val sceneHeading = Regex("^ESCENA\\s*\\d*\\s*[—–:-]?.*$", RegexOption.IGNORE_CASE)
        val dialogueHeading = Regex("^DIÁLOGOS?\\s*:?\\s*$", RegexOption.IGNORE_CASE)
        val nonSpokenHeading = Regex("^(TÍTULO|TITULO|IDEA|PERSONAJES|OBSERVACIONES?|NOTAS?|INDICACIONES?|DURACIÓN|DURACION|FORMATO|MÚSICA|MUSICA|VOZ)\\s*:", RegexOption.IGNORE_CASE)
        val actionPrefix = Regex("^(ACCIÓN|ACCION|DESCRIPCIÓN|DESCRIPCION|NARRADOR)\\s*:\\s*", RegexOption.IGNORE_CASE)
        script.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                sceneHeading.matches(line) -> {
                    inDialogue = false
                    insideScene = true
                }
                dialogueHeading.matches(line) -> inDialogue = true
                inDialogue -> Unit
                nonSpokenHeading.containsMatchIn(line) -> Unit
                insideScene -> {
                    val spoken = line.replace(actionPrefix, "").trim()
                    if (spoken.isNotBlank()) append(spoken).append(' ')
                }
                else -> Unit
            }
        }
    }.trim()

    suspend fun createDialogueTrack(
        context: Context,
        script: String,
        output: File,
        durationSeconds: Int,
        neuralSession: SupertonicVoiceSession? = null,
        includeNarration: Boolean = false
    ) {
        require(durationSeconds in 1..600) { "La duración del video no es válida." }
        val segments = CharacterDialogueParser.parseTimeline(script, includeNarration)
        require(segments.isNotEmpty()) { "El guion no contiene intervenciones de voz reconocibles." }

        // Each segment is synthesized and appended before the next one starts.
        // Narration and character dialogue therefore share one non-overlapping timeline.
        val speakerVoiceIndices = segments.mapNotNull { it.speaker }.distinct().sorted()
            .mapIndexed { index, speaker -> speaker to (index + 1) }.toMap()
        val pcm = ByteArrayOutputStream()
        val sceneCount = StoryboardSceneParser.parse(script).size.coerceAtLeast(1)
        var sampleRate = 0
        var channels = 0
        val silenceMs = 180

        segments.forEachIndexed { index, segment ->
            val temp = File(output.parentFile, output.nameWithoutExtension + "-line-$index.wav")
            try {
                val voiceIndex = segment.speaker?.let { speakerVoiceIndices[it] } ?: 0
                NarrationAudio.createNarration(
                    context = context,
                    text = segment.text,
                    wavFile = temp,
                    pitch = 1.0f,
                    voiceIndex = voiceIndex,
                    neuralSession = neuralSession,
                    neuralVoiceId = SupertonicVoiceSession.characterVoiceId(voiceIndex)
                )
                var decoded = readWav(temp)
                if (sampleRate == 0) {
                    sampleRate = decoded.sampleRate
                    channels = decoded.channels
                } else if (sampleRate != decoded.sampleRate || channels != decoded.channels) {
                    decoded = adaptWav(decoded, sampleRate, channels)
                }

                val frameSize = channels * 2L
                val totalFrames = sampleRate.toLong() * durationSeconds
                val previousEndFrame = pcm.size().toLong() / frameSize
                val silenceFrames = sampleRate.toLong() * silenceMs / 1000L
                val scheduledStart = DialogueTimelineScheduler.nextStartFrame(
                    previousEndFrame = if (pcm.size() == 0) null else previousEndFrame,
                    sceneIndex = segment.sceneIndex.coerceIn(1, sceneCount),
                    sceneCount = sceneCount,
                    totalFrames = totalFrames,
                    silenceFrames = silenceFrames
                ).coerceAtMost(totalFrames)
                val gapFrames = (scheduledStart - previousEndFrame).coerceAtLeast(0L)
                val clipFrames = decoded.bytes.size.toLong() / frameSize
                val framesToWrite = DialogueTimelineScheduler.framesWithinDuration(
                    startFrame = scheduledStart,
                    clipFrames = clipFrames,
                    totalFrames = totalFrames
                )
                // Check the complete prospective allocation before appending silence or PCM.
                // This prevents a long silent lead-in or clip from exhausting memory before
                // the post-write guard can run.
                val resultingFrames = Math.addExact(scheduledStart, framesToWrite)
                val resultingBytes = Math.multiplyExact(resultingFrames, frameSize)
                require(resultingBytes <= 100_000_000L) {
                    "Las voces superan el límite de audio temporal."
                }

                var remainingSilenceBytes = Math.multiplyExact(gapFrames, frameSize)
                val silence = ByteArray(64 * 1024)
                while (remainingSilenceBytes > 0L) {
                    val count = minOf(remainingSilenceBytes, silence.size.toLong()).toInt()
                    pcm.write(silence, 0, count)
                    remainingSilenceBytes -= count
                }

                val bytesToWrite = Math.multiplyExact(framesToWrite, frameSize).toInt()
                if (bytesToWrite > 0) pcm.write(decoded.bytes, 0, bytesToWrite)
                require(pcm.size() <= 100_000_000) { "Las voces superan el límite de audio temporal." }
            } finally {
                temp.delete()
            }
        }
        val maxBytes = sampleRate.toLong() * durationSeconds * channels * 2L
        val completePcm = pcm.toByteArray().let { bytes ->
            val limit = minOf(bytes.size.toLong(), maxBytes).toInt()
            bytes.copyOf(limit - limit % (channels * 2))
        }
        writeWav(output, completePcm, sampleRate, channels)
    }

    fun createSilenceTrack(output: File, durationSeconds: Int, sampleRate: Int = 22_050) {
        require(durationSeconds in 1..600 && sampleRate in 8_000..96_000)
        val channels = 1
        val pcmSize = Math.multiplyExact(Math.multiplyExact(sampleRate, durationSeconds), channels * 2)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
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
        }.array()
        output.parentFile?.mkdirs()
        output.outputStream().buffered().use { stream ->
            stream.write(header)
            val silence = ByteArray(64 * 1024)
            var remaining = pcmSize
            while (remaining > 0) {
                val count = minOf(remaining, silence.size)
                stream.write(silence, 0, count)
                remaining -= count
            }
        }
    }

    private fun adaptWav(source: Wav, targetRate: Int, targetChannels: Int): Wav {
        require(targetRate >= 8_000 && targetChannels in 1..2)
        val sourceFrames = source.bytes.size / (source.channels * 2)
        require(sourceFrames > 0)
        val targetFrames = (sourceFrames.toDouble() * targetRate / source.sampleRate).toInt().coerceAtLeast(1)
        val targetBytesLong = targetFrames.toLong() * targetChannels * 2L
        require(targetBytesLong <= 100_000_000L) { "El diálogo convertido supera el límite de audio." }
        val input = ByteBuffer.wrap(source.bytes).order(ByteOrder.LITTLE_ENDIAN)
        val output = ByteBuffer.allocate(targetBytesLong.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        fun sample(frame: Int, channel: Int): Int {
            val sourceChannel = when {
                source.channels == targetChannels -> channel
                source.channels == 1 -> 0
                targetChannels == 1 -> -1
                else -> 0
            }
            val offset = frame * source.channels * 2
            return if (sourceChannel >= 0) {
                input.getShort(offset + sourceChannel * 2).toInt()
            } else {
                val left = input.getShort(offset).toInt()
                val right = input.getShort(offset + 2).toInt()
                (left + right) / 2
            }
        }
        for (frame in 0 until targetFrames) {
            val sourcePosition = frame.toDouble() * source.sampleRate / targetRate
            val first = sourcePosition.toInt().coerceIn(0, sourceFrames - 1)
            val second = (first + 1).coerceAtMost(sourceFrames - 1)
            val fraction = (sourcePosition - first).toFloat().coerceIn(0f, 1f)
            for (channel in 0 until targetChannels) {
                val a = sample(first, channel)
                val b = sample(second, channel)
                output.putShort((a + (b - a) * fraction).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        return Wav(output.array(), targetRate, targetChannels)
    }

    private data class Wav(val bytes: ByteArray, val sampleRate: Int, val channels: Int)

    private fun readWav(file: File): Wav {
        val data = file.readBytes()
        require(data.size >= 44 && String(data, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(data, 8, 4, Charsets.US_ASCII) == "WAVE") {
            "Android no generó un WAV válido para un diálogo."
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
            val size = header.getInt(offset + 4).toLong() and 0xffffffffL
            val start = offset + 8
            if (size > Int.MAX_VALUE || start.toLong() + size > data.size) break
            when (String(data, offset, 4, Charsets.US_ASCII)) {
                "fmt " -> if (size >= 16) {
                    format = header.getShort(start).toInt() and 0xffff
                    channels = header.getShort(start + 2).toInt() and 0xffff
                    sampleRate = header.getInt(start + 4)
                    bits = header.getShort(start + 14).toInt() and 0xffff
                }
                "data" -> {
                    pcmOffset = start
                    pcmSize = size.toInt()
                    break
                }
            }
            offset = start + size.toInt() + (size.toInt() and 1)
        }
        require(format == 1 && bits == 16 && channels in 1..2 && sampleRate >= 8_000 &&
            pcmOffset >= 0 && pcmSize > 0) {
            "El formato WAV de un diálogo no es compatible."
        }
        val usable = pcmSize - pcmSize % (channels * 2)
        return Wav(data.copyOfRange(pcmOffset, pcmOffset + usable), sampleRate, channels)
    }

    private fun writeWav(file: File, pcm: ByteArray, sampleRate: Int, channels: Int) {
        require(sampleRate > 0 && channels in 1..2 && pcm.isNotEmpty())
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcm.size)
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
            putInt(pcm.size)
        }.array()
        file.parentFile?.mkdirs()
        file.outputStream().buffered().use { stream ->
            stream.write(header)
            stream.write(pcm)
        }
    }
}
