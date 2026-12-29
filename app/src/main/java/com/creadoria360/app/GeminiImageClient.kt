package com.creadoria360.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object GeminiImageClient {
    suspend fun generate(context: Context, backendUrl: String, accessToken: String, prompt: String, aspectRatio: String): File =
        withContext(Dispatchers.IO) {
            require(backendUrl.startsWith("https://")) { "Configura una URL HTTPS válida en Equipo IA." }
            require(prompt.isNotBlank()) { "Escribe una descripción para la imagen." }
            val connection = (URL(backendUrl.trimEnd('/') + "/api/image").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 180000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            try {
                val body = JSONObject().put("prompt", prompt.trim()).put("aspectRatio", aspectRatio).toString()
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = runCatching { JSONObject(response) }.getOrElse {
                    throw IllegalStateException("Respuesta no válida del servidor (HTTP $status).")
                }
                if (status !in 200..299) {
                    throw IllegalStateException(json.optString("error").ifBlank { "Error del generador (HTTP $status)." })
                }
                val encoded = json.optString("imageBase64")
                if (encoded.isBlank()) throw IllegalStateException("El generador no devolvió una imagen.")
                val bytes = Base64.getDecoder().decode(encoded)
                val folder = File(context.filesDir, "generated_images").apply { mkdirs() }
                File(folder, "imagen_${System.currentTimeMillis()}.png").apply { writeBytes(bytes) }
            } finally {
                connection.disconnect()
            }
        }
}
