package com.creadoria360.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Calls the user's own HTTPS proxy. No Gemini API key is stored in this Android app. */
internal object GeminiBackendClient {
    suspend fun checkHealth(backendBaseUrl: String, accessToken: String = ""): String = withContext(Dispatchers.IO) {
        val base = backendBaseUrl.trim().trimEnd('/')
        require(base.startsWith("https://")) { "Usa una dirección HTTPS segura para el servidor." }
        val connection = (URL("$base/health").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            if (accessToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $accessToken")
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (code !in 200..299) {
                val message = json?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "El servidor respondió con el código $code."
                throw IllegalStateException(message)
            }
            val validJson = json ?: throw IllegalStateException("El servidor devolvió una respuesta no válida.")
            if (!validJson.optBoolean("ok", false)) throw IllegalStateException("El servidor no confirmó disponibilidad.")
            if (!validJson.optBoolean("configured", false)) throw IllegalStateException("El servidor responde, pero faltan APP_ACCESS_TOKEN y al menos una clave de proveedor.")
            val providers = validJson.optJSONObject("providers")
            val gemini = providers?.optBoolean("gemini", false) ?: false
            val openai = providers?.optBoolean("openai", false) ?: false
            buildString {
                append("Backend disponible. ")
                append(if (gemini) "Gemini configurado." else "Gemini no configurado.")
                append(" ")
                append(if (openai) "OpenAI configurado (su uso puede generar cargos)." else "OpenAI no configurado.")
                append(" Esta comprobación no realiza una generación.")
            }
        } finally { connection.disconnect() }
    }

    suspend fun ask(backendBaseUrl: String, prompt: String, provider: String = "gemini", accessToken: String = ""): String = withContext(Dispatchers.IO) {
        require(provider == "gemini" || provider == "openai") { "Proveedor IA no compatible." }
        val base = backendBaseUrl.trim().trimEnd('/')
        require(base.startsWith("https://")) { "Usa una dirección HTTPS segura para el servidor." }
        require(prompt.isNotBlank()) { "Escribe una consulta antes de enviar." }
        val connection = (URL("$base/api/$provider").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (accessToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            val body = JSONObject().put("prompt", prompt.take(12000)).toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(responseText) }.getOrNull()
            if (code !in 200..299) {
                val message = json?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "El servidor respondió con el código $code."
                throw IllegalStateException(message)
            }
            json?.optString("text")?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("El servidor no devolvió texto. Revisa la configuración del backend.")
        } finally {
            connection.disconnect()
        }
    }
}
