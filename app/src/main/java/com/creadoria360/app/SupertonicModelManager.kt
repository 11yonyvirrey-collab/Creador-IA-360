package com.creadoria360.app

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Downloads and safely installs the optional Supertonic 3 model outside the APK. */
internal object SupertonicModelManager {
    private const val MODEL_FOLDER = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
    private const val ARCHIVE_NAME = "$MODEL_FOLDER.tar.bz2"
    private const val ARCHIVE_SIZE = 128_774_318L
    private const val SHA256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"
    private const val DOWNLOAD_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$ARCHIVE_NAME"
    private const val MIN_FREE_BYTES = 500L * 1024L * 1024L
    private val requiredFiles = setOf(
        "duration_predictor.int8.onnx",
        "text_encoder.int8.onnx",
        "vector_estimator.int8.onnx",
        "vocoder.int8.onnx",
        "tts.json",
        "unicode_indexer.bin",
        "voice.bin"
    )

    fun modelDirectory(context: Context): File =
        File(File(context.filesDir, "tts-models"), MODEL_FOLDER)

    fun isInstalled(context: Context): Boolean {
        val directory = modelDirectory(context)
        return directory.isDirectory && requiredFiles.all { name ->
            File(directory, name).let { it.isFile && it.length() > 0L }
        }
    }

    suspend fun download(context: Context, onProgress: (Int) -> Unit = {}): File =
        withContext(Dispatchers.IO) {
            require(URL(DOWNLOAD_URL).protocol == "https") { "La descarga debe usar HTTPS." }
            var lastProgress = -1
            fun reportProgress(value: Int) {
                val bounded = value.coerceIn(0, 100)
                if (bounded != lastProgress) {
                    lastProgress = bounded
                    onProgress(bounded)
                }
            }
            if (isInstalled(context)) {
                reportProgress(100)
                return@withContext modelDirectory(context)
            }
            val available = StatFs(context.filesDir.absolutePath).availableBytes
            require(available >= MIN_FREE_BYTES) {
                "Se necesitan al menos 500 MB libres para instalar el modelo."
            }
            val jobContext = currentCoroutineContext()
            val archive = File(context.cacheDir, ARCHIVE_NAME)
            val parent = File(context.filesDir, "tts-models")
            val staging = File(parent, ".supertonic-staging")
            parent.mkdirs()
            archive.delete()
            staging.deleteRecursively()
            var connection: HttpURLConnection? = null
            try {
                connection = URL(DOWNLOAD_URL).openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                connection.requestMethod = "GET"
                connection.connect()
                require(connection.responseCode == HttpURLConnection.HTTP_OK) {
                    "El servidor no permitió descargar el modelo (HTTP ${connection.responseCode})."
                }
                require(connection.url.protocol == "https") { "El servidor redirigió a una conexión no segura." }
                val declaredSize = connection.contentLengthLong
                require(declaredSize <= 0L || declaredSize == ARCHIVE_SIZE) {
                    "El tamaño del modelo no coincide con la versión oficial."
                }
                var downloaded = 0L
                connection.inputStream.use { input ->
                    BufferedOutputStream(FileOutputStream(archive)).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            jobContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloaded += count
                            require(downloaded <= ARCHIVE_SIZE) { "La descarga supera el tamaño esperado." }
                            output.write(buffer, 0, count)
                            reportProgress((downloaded * 70L / ARCHIVE_SIZE).toInt().coerceIn(0, 70))
                        }
                    }
                }
                require(downloaded == ARCHIVE_SIZE && archive.length() == ARCHIVE_SIZE) {
                    "La descarga quedó incompleta."
                }
                val digest = MessageDigest.getInstance("SHA-256")
                FileInputStream(archive).use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        jobContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                require(actualHash.equals(SHA256, ignoreCase = true)) {
                    "La verificación SHA-256 del modelo falló."
                }
                staging.mkdirs()
                val extracted = mutableSetOf<String>()
                var extractedBytes = 0L
                TarArchiveInputStream(
                    BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive)))
                ).use { tar ->
                    while (true) {
                        jobContext.ensureActive()
                        val entry = tar.getNextTarEntry() ?: break
                        val entryName = entry.name
                        require(!entryName.startsWith("/") && !entryName.startsWith("\\") &&
                            !entryName.contains('\\') && entryName.split('/').none { it == ".." }) {
                            "El archivo del modelo contiene una ruta no segura."
                        }
                        require(!entry.isSymbolicLink && !entry.isLink) {
                            "El archivo del modelo contiene enlaces no permitidos."
                        }
                        if (!entry.isFile) continue
                        val name = entryName.substringAfterLast('/')
                        if (name !in requiredFiles) continue
                        require(extracted.add(name)) { "El archivo del modelo contiene duplicados." }
                        require(entry.size in 1L..300L * 1024L * 1024L) {
                            "Un archivo del modelo supera el tamaño permitido."
                        }
                        val destination = File(staging, name)
                        var written = 0L
                        BufferedOutputStream(FileOutputStream(destination)).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                jobContext.ensureActive()
                                val count = tar.read(buffer)
                                if (count < 0) break
                                written += count
                                extractedBytes += count
                                require(written <= entry.size && extractedBytes <= 1024L * 1024L * 1024L) {
                                    "El contenido extraído supera el tamaño permitido."
                                }
                                output.write(buffer, 0, count)
                            }
                        }
                        require(written == entry.size && destination.length() == entry.size) {
                            "Un archivo del modelo quedó incompleto."
                        }
                        reportProgress(70 + extracted.size * 4)
                    }
                }
                require(extracted == requiredFiles) {
                    "El paquete no contiene todos los archivos requeridos del modelo."
                }
                require(requiredFiles.all { File(staging, it).isFile && File(staging, it).length() > 0L }) {
                    "La validación de los archivos del modelo falló."
                }
                val destination = modelDirectory(context)
                if (destination.exists()) destination.deleteRecursively()
                check(staging.renameTo(destination)) {
                    "No se pudo colocar el modelo en el almacenamiento privado."
                }
                onProgress(100)
                destination
            } finally {
                connection?.disconnect()
                archive.delete()
                staging.deleteRecursively()
            }
        }
}
