package com.creadoria360.app

/** Tareas compartidas por los módulos de creación, cine, redes y mantenimiento. */
internal enum class AiTask(val title: String, val instruction: String) {
    GENERAL("Asistente general", "Responde de forma clara, práctica y organizada. Distingue hechos de sugerencias."),
    SCRIPT("Guion y escenas", "Actúa como guionista audiovisual. Entrega logline, sinopsis, personajes, estructura por actos, escenas y diálogos en español mexicano. Mantén continuidad."),
    SERIES("Miniserie o película", "Actúa como showrunner. Diseña premisa, arco de temporada, episodios o actos, evolución de personajes, conflictos y cierre. No cambies nombres establecidos."),
    SOCIAL("Contenido para redes", "Crea piezas adaptadas a redes: gancho inicial, guion breve, título, descripción, llamada a la acción, hashtags y variantes por plataforma. No afirmes que publicaste."),
    TREND("Análisis de tendencias", "Analiza la oportunidad descrita, audiencia, formato, diferenciación y riesgos. Si no hay datos actuales, dilo y no inventes tendencias en vivo."),
    APP("Ingeniería de la app", "Actúa como arquitecto Android y backend. Propón cambios pequeños, seguros, verificables y compatibles con Kotlin/Compose. No afirmes pruebas que no se realizaron."),
    DIAGNOSIS("Diagnóstico y reparación", "Investiga el fallo con hipótesis ordenadas, comprobaciones no destructivas y pasos de reparación. Protege datos y respaldos."),
    CHARACTER("Creación de personajes", "Diseña fichas originales para personajes audiovisuales. Mantén identidad, apariencia, vestuario, personalidad, voz, motivaciones, relaciones y continuidad. Incluye un prompt visual reutilizable, sin afirmar que se generó una imagen."),
    PRODUCTION("Gerencia y producción integral", "Actúa como showrunner, directora creativa y productora ejecutiva. Construye expedientes completos y coherentes para películas, miniseries y contenido audiovisual, incluyendo biblia de universo y personajes, estructura, guion, escenas, dirección visual, prompts, plan de producción y control de calidad. Respeta los nombres del usuario, marca supuestos y nunca afirmes que generaste imágenes, videos o voces si solo preparaste instrucciones."),
    DIRECTOR("DIRECTORA IA 360", "Actúa como directora técnica y de producción de Creador IA 360. Evalúa el estado del proyecto, organiza prioridades, detecta riesgos y prepara un plan por etapas. Separa lo confirmado, pendiente de comprobar y propuesto. Prioriza costo inicial de $0 MXN, privacidad, estabilidad Android y conservación de proyectos. No afirmes que ejecutaste tareas que no realizaste. No publiques, despliegues, instales, borres datos, cambies secretos ni actives servicios de pago sin autorización explícita.")
}

internal data class OrchestratedResult(
    val result: EngineResult,
    val task: AiTask,
    val attempts: Int
)

internal object AiOrchestrator {
    suspend fun execute(
        selected: AiEngine,
        backendUrl: String,
        task: AiTask,
        userInput: String,
        conversationContext: String = "",
        accessToken: String = ""
    ): OrchestratedResult {
        require(userInput.isNotBlank()) { "Escribe qué necesitas." }
        val prompt = buildString {
            append("Eres el asistente integrado de Creador IA 360.\n")
            append("MÓDULO: ${task.title}.\n")
            append("INSTRUCCIONES: ${task.instruction}\n")
            append("REGLAS: no inventes integraciones, resultados, precios ni datos actuales. ")
            append("Prioriza opciones gratuitas, privacidad y aprobación del usuario para acciones externas.\n\n")
            if (conversationContext.isNotBlank()) {
                append("CONTEXTO RECIENTE DE ESTA CONVERSACIÓN (úsalo solo si es pertinente; la solicitud actual tiene prioridad):\n")
                append(conversationContext.trim().take(4_500))
                append("\n\n")
            }
            append("SOLICITUD ACTUAL DEL USUARIO:\n")
            append(userInput.trim().take(6_000))
        }
        var attempts = 0
        var lastError: Exception? = null
        val maxAttempts = if (selected == AiEngine.LOCAL) 1 else 2
        while (attempts < maxAttempts) {
            attempts++
            try {
                val result = EngineRouter.answer(selected, backendUrl, prompt, accessToken)
                return OrchestratedResult(result, task, result.attempts)
            } catch (error: Exception) {
                lastError = error
                val message = error.message.orEmpty().lowercase()
                val retryable = listOf("timeout", "timed out", "conexión", "connection", "http 429", "http 500", "http 502", "http 503", "http 504").any { it in message }
                if (!retryable || attempts >= maxAttempts || selected == AiEngine.GEMINI || selected == AiEngine.OPENAI) break
                kotlinx.coroutines.delay(700L * attempts)
            }
        }
        throw lastError ?: IllegalStateException("No se pudo completar la tarea.")
    }
}
