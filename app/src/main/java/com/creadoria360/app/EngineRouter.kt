package com.creadoria360.app

/** Centraliza selección y alternativa de motores. El modo local usa reglas, no un LLM. */
internal enum class AiEngine(val label: String) {
    AUTO("Automático"), GEMINI("Gemini"), OPENAI("ChatGPT (API OpenAI)"), LOCAL("Local")
}

internal data class EngineResult(
    val text: String,
    val engine: AiEngine,
    val usedFallback: Boolean = false,
    val note: String = "",
    val attempts: Int = 1
)

internal object EngineRouter {
    suspend fun answer(selected: AiEngine, backendUrl: String, prompt: String, accessToken: String = ""): EngineResult {
        require(prompt.isNotBlank()) { "Escribe una consulta." }
        val cleanPrompt = prompt.trim().take(12_000)
        if (selected == AiEngine.LOCAL) return EngineResult(
            localAssist(cleanPrompt), AiEngine.LOCAL, note = "Ayuda local básica; no es una IA avanzada."
        )
        if (backendUrl.isBlank()) {
            if (selected == AiEngine.GEMINI || selected == AiEngine.OPENAI) throw IllegalStateException("Configura primero la dirección HTTPS de tu backend IA.")
            return EngineResult(localAssist(cleanPrompt), AiEngine.LOCAL, true,
                "No hay backend configurado. Se utilizó la ayuda local básica.")
        }
        var lastError: Exception? = null
        val providers = when (selected) {
            AiEngine.GEMINI -> listOf("gemini")
            AiEngine.OPENAI -> listOf("openai")
            else -> listOf("gemini", "openai")
        }
        val attempts = if (selected == AiEngine.AUTO) 2 else 1
        repeat(attempts) { index ->
            try {
                val provider = providers[index.coerceAtMost(providers.lastIndex)]
                val engine = if (provider == "openai") AiEngine.OPENAI else AiEngine.GEMINI
                return EngineResult(GeminiBackendClient.ask(backendUrl, cleanPrompt, provider, accessToken), engine, attempts = index + 1)
            } catch (error: Exception) {
                lastError = error
                if (selected != AiEngine.AUTO) throw error
                if (index + 1 < attempts) kotlinx.coroutines.delay(600L * (index + 1))
            }
        }
        return EngineResult(localAssist(cleanPrompt), AiEngine.LOCAL, true,
            "Gemini y OpenAI no respondieron después de $attempts intento(s) (${lastError?.message ?: "error de conexión"}). Se utilizó la ayuda local.", attempts = attempts)
    }

    private fun localAssist(prompt: String): String {
        val p = prompt.lowercase()
        val advice = when {
            listOf("película", "miniserie", "episodio", "personaje", "guion", "escena").any { it in p } ->
                "PRODUCCIÓN AUDIOVISUAL\n1. Define protagonista, objetivo y conflicto.\n2. Escribe una sinopsis y un arco narrativo.\n3. Divide la historia en escenas con lugar, acción y diálogo.\n4. Mantén fichas de personajes para cuidar la continuidad.\n5. Prepara storyboard y lista de recursos."
            listOf("error", "falla", "problema", "código", "compilar", "app").any { it in p } ->
                "REVISIÓN TÉCNICA\n1. Reproduce el problema y registra el mensaje exacto.\n2. Comprueba conexión, permisos y configuración.\n3. Revisa registros de Android y del servidor.\n4. Aísla el módulo que falla y respalda el proyecto.\n5. Cambia una cosa a la vez y vuelve a probar."
            listOf("redes", "publicar", "youtube", "tiktok", "instagram", "facebook").any { it in p } ->
                "CONTENIDO PARA REDES\n1. Define audiencia y objetivo.\n2. Crea una versión vertical con gancho inicial.\n3. Prepara título, descripción, subtítulos y miniatura.\n4. Adapta duración y formato a cada plataforma.\n5. Revisa y solicita aprobación antes de publicar."
            else ->
                "PLAN DE TRABAJO\n1. Convierte la idea en un objetivo concreto.\n2. Divide el trabajo en tareas pequeñas y verificables.\n3. Prioriza funciones que no requieran servicios de pago.\n4. Prueba cada módulo por separado.\n5. Documenta resultados, límites y próximos pasos."
        }
        return "AYUDA LOCAL DE CREADOR IA 360\n\n$advice\n\nTu consulta: ${prompt.take(700)}\n\nNota: este modo usa reglas y plantillas locales; no consulta ChatGPT ni Gemini."
    }
}
