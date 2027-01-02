package com.creadoria360.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Offline MP4 renderer. Produces a simple animated storyboard video from the saved script.
 * It does not claim to create AI footage, narration, or music.
 */
internal object LocalVideoRenderer {
    private const val WIDTH = 720
    private const val HEIGHT = 1280
    private const val FPS = 15
    private const val MIME = "video/avc"

    fun render(output: File, title: String, script: String, durationSeconds: Int, sceneImages: List<Bitmap?> = emptyList(), onProgress: (Int) -> Unit = {}) {
        require(durationSeconds in listOf(15, 30, 60)) { "Duración no compatible." }
        require(script.isNotBlank()) { "Primero prepara un guion." }
        val outputParent = output.absoluteFile.parentFile
            ?: error("No se pudo determinar la carpeta de salida del MP4.")
        check(outputParent.isDirectory || outputParent.mkdirs()) {
            "No se pudo crear la carpeta de salida del MP4."
        }
        check(!output.exists()) { "El archivo de salida ya existe; se canceló para no sobrescribirlo." }
        val scenes = StoryboardSceneParser.parse(script)
        check(scenes.isNotEmpty()) { "El guion no contiene escenas para renderizar." }
        val frameCount = durationSeconds * FPS
        val format = MediaFormat.createVideoFormat(MIME, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfoCompat.COLOR_FORMAT_SURFACE)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val encoder = MediaCodec.createEncoderByType(MIME)
        var muxer: MediaMuxer? = null
        var inputSurface: Surface? = null
        var trackIndex = -1
        var muxerStarted = false
        val info = MediaCodec.BufferInfo()
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = encoder.createInputSurface()
            encoder.start()
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val startNanos = System.nanoTime()
            val frameIntervalNs = TimeUnit.SECONDS.toNanos(1) / FPS

            fun drain(endOfStream: Boolean) {
                var idleLoops = 0
                while (true) {
                    val index = encoder.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) return
                            if (++idleLoops > 500) error("Tiempo agotado al finalizar la codificación MP4.")
                        }
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "El formato de video cambió inesperadamente." }
                            trackIndex = muxer!!.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        index >= 0 -> {
                            val buffer = encoder.getOutputBuffer(index)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0) {
                                check(muxerStarted) { "El codificador no preparó el contenedor MP4." }
                                buffer!!.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer!!.writeSampleData(trackIndex, buffer, info)
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            encoder.releaseOutputBuffer(index, false)
                            if (eos) return
                        }
                    }
                }
            }

            for (frame in 0 until frameCount) {
                val sceneIndex = (frame.toLong() * scenes.size / frameCount).toInt().coerceIn(scenes.indices)
                val sceneStartFrame = sceneIndex.toLong() * frameCount / scenes.size
                val sceneEndFrame = (sceneIndex + 1L) * frameCount / scenes.size
                val sceneSpan = (sceneEndFrame - sceneStartFrame).coerceAtLeast(1L)
                val sceneProgress = ((frame - sceneStartFrame).coerceAtLeast(0L).toFloat() / sceneSpan)
                    .coerceIn(0f, 1f)
                val canvas: Canvas = inputSurface.lockCanvas(null)
                try {
                    drawFrame(canvas, paint, title, scenes[sceneIndex], sceneImages.getOrNull(sceneIndex), sceneIndex + 1, scenes.size, sceneProgress)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }
                drain(false)
                if (frame % FPS == 0) onProgress(((frame + 1) * 100 / frameCount).coerceIn(1, 99))
                // Keep frame pacing stable while allowing the encoder to drain.
                val target = (frame + 1L) * frameIntervalNs
                val elapsed = System.nanoTime() - startNanos
                val waitNs = target - elapsed
                if (waitNs > 0) TimeUnit.NANOSECONDS.sleep(waitNs)
            }
            encoder.signalEndOfInputStream()
            drain(true)
            check(muxerStarted) { "No se pudo iniciar la exportación MP4." }
            // Finalize the MP4 container before reporting success or validating its bytes.
            muxer!!.stop()
            muxerStarted = false
            check(output.isFile && output.length() > 0L) {
                "El renderizador no produjo un archivo MP4 válido."
            }
            onProgress(100)
        } catch (error: Throwable) {
            // This output path is reserved for this render attempt (existing files are rejected above).
            // Never leave a truncated MP4 that could be mistaken for a completed export.
            output.delete()
            throw error
        } finally {
            runCatching { inputSurface?.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun drawFrame(canvas: Canvas, paint: Paint, title: String, scene: String, image: Bitmap?, number: Int, total: Int, progress: Float) {
        canvas.drawColor(Color.rgb(23, 21, 43))
        paint.color = Color.rgb(201, 184, 255)
        paint.textSize = 28f
        paint.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        canvas.drawText("CREADOR IA 360", 54f, 92f, paint)
        paint.color = Color.WHITE
        paint.textSize = 54f
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        drawWrapped(canvas, paint, title.ifBlank { "Mi video" }, 54f, 300f, WIDTH - 108f, 66f, 3)
        val panel = RectF(42f, 590f, WIDTH - 42f, 1010f)
        if (image != null && !image.isRecycled) {
            val baseScale = maxOf(panel.width() / image.width.toFloat(), panel.height() / image.height.toFloat())
            // Gentle Ken Burns motion: alternate zoom-in and zoom-out between scenes.
            val motion = if (number % 2 == 0) 1f - progress else progress
            val animatedScale = baseScale * (1.02f + 0.06f * motion.coerceIn(0f, 1f))
            val imageWidth = image.width * animatedScale
            val imageHeight = image.height * animatedScale
            val panX = (progress - 0.5f) * panel.width() * 0.035f
            val panY = (if (number % 2 == 0) 0.5f - progress else progress - 0.5f) * panel.height() * 0.02f
            val left = panel.centerX() - imageWidth / 2f + panX
            val top = panel.centerY() - imageHeight / 2f + panY
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(panel, 32f, 32f, Path.Direction.CW) })
            canvas.translate(left, top)
            canvas.scale(animatedScale, animatedScale)
            canvas.drawBitmap(image, 0f, 0f, paint)
            canvas.restore()
            paint.color = Color.argb(155, 20, 18, 36)
            canvas.drawRoundRect(panel, 32f, 32f, paint)
        } else {
            paint.color = Color.rgb(48, 43, 72)
            canvas.drawRoundRect(panel, 32f, 32f, paint)
        }
        paint.color = Color.rgb(201, 184, 255)
        paint.textSize = 26f
        canvas.drawText("ESCENA $number DE $total", 76f, 660f, paint)
        paint.color = Color.WHITE
        paint.textSize = 38f
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        drawWrapped(canvas, paint, scene.replace(Regex("^ESCENA\\s*\\d*\\s*[—–:-]?\\s*", RegexOption.IGNORE_CASE), "").ifBlank { scene }, 76f, 735f, WIDTH - 152f, 52f, 5)
        paint.color = Color.rgb(117, 96, 200)
        canvas.drawRoundRect(RectF(54f, 1150f, WIDTH - 54f, 1164f), 7f, 7f, paint)
        paint.color = Color.rgb(201, 184, 255)
        canvas.drawRoundRect(RectF(54f, 1150f, 54f + (WIDTH - 108f) * progress.coerceIn(0f, 1f), 1164f), 7f, 7f, paint)
        paint.color = Color.LTGRAY
        paint.textSize = 22f
        canvas.drawText("Historia visual · Borrador local", 54f, 1210f, paint)
    }

    private fun drawWrapped(canvas: Canvas, paint: Paint, text: String, x: Float, y: Float, maxWidth: Float, lineHeight: Float, maxLines: Int) {
        var line = ""
        var lineNumber = 0
        for (word in text.split(Regex("\\s+"))) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                canvas.drawText(line, x, y + lineNumber * lineHeight, paint)
                lineNumber++
                line = word
                if (lineNumber >= maxLines) return
            } else line = candidate
        }
        if (line.isNotEmpty() && lineNumber < maxLines) canvas.drawText(line, x, y + lineNumber * lineHeight, paint)
    }

    private object MediaCodecInfoCompat {
        const val COLOR_FORMAT_SURFACE = 0x7F000789
    }
}
