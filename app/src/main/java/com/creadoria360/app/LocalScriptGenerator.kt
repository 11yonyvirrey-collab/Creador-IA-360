package com.creadoria360.app

import kotlin.random.Random

internal object ProductionCharacterProfiles {
    fun forProject(profiles: List<ProductionCharacterProfile>, projectName: String): List<ProductionCharacterProfile> {
        val requested = projectName.trim()
        if (requested.isBlank()) return emptyList()
        return profiles.filter {
            it.project.isNotBlank() && it.project.trim().equals(requested, ignoreCase = true) && it.name.isNotBlank()
        }.distinctBy { it.name.trim().lowercase(java.util.Locale.ROOT) }
    }
}

/** Generador local de borradores narrativos variados; no se presenta como un LLM. */
internal object LocalScriptGenerator {
    fun generate(
        title: String,
        idea: String,
        style: String,
        duration: String,
        voice: Boolean,
        productionContext: String = "",
        seed: Long = System.nanoTime(),
        characterProfiles: List<ProductionCharacterProfile> = emptyList()
    ): String {
        val random = Random(seed)
        val topic = idea.trim().ifBlank { "una aventura inesperada" }
        val normalized = topic.lowercase()
        val theme = when {
            listOf("misterio", "misteriosa", "desapare", "secreto", "pista").any(normalized::contains) -> Theme(
                "misterio", "una pista que nadie había notado", "un ruido detrás de la puerta",
                "el objeto que parecía insignificante", "la verdad estaba frente a ellos"
            )
            listOf("amor", "romance", "pareja", "cita").any(normalized::contains) -> Theme(
                "romance", "un encuentro que cambia el plan", "un malentendido inesperado",
                "una confesión pendiente", "una decisión sincera"
            )
            listOf("acción", "persecución", "peligro", "rescate", "aventura").any(normalized::contains) -> Theme(
                "aventura", "una misión contrarreloj", "un obstáculo que bloquea el camino",
                "un plan improvisado", "una salida que exige trabajar en equipo"
            )
            listOf("comedia", "risa", "humor", "broma").any(normalized::contains) -> Theme(
                "comedia", "un plan que sale al revés", "un malentendido absurdo",
                "una ocurrencia fuera de lugar", "una solución todavía más disparatada"
            )
            else -> Theme(
                "drama y aventura", "un objetivo que los une", "un desacuerdo que complica todo",
                "una revelación que cambia sus prioridades", "una decisión que pone a prueba su amistad"
            )
        }
        val savedProfiles = ProductionCharacterProfiles.forProject(characterProfiles, title)
        val names = savedProfiles.map { it.name }.ifEmpty {
            listOf("Mario La Mireya", "Mamá Luchó", "El Tijuanado")
        }
        val sceneOpeners = listOf(
            "Al comenzar, el grupo descubre que debe afrontar ${theme.setup}.",
            "La situación cambia cuando aparece ${theme.conflict}.",
            "Cuando parece que no hay salida, encuentran ${theme.turningPoint}.",
            "Después de discutir sus opciones, deciden actuar y descubren que ${theme.resolution}."
        )
        val dialoguePools = listOf(
            listOf(
                listOf("No pienso dar un paso más hasta entender qué está pasando.", "A ver, equipo: primero observamos y luego decidimos.", "Traigo una idea, pero necesito que esta vez me escuchen."),
                listOf("¿Y quién fue el genio que pensó que esto era buena idea?", "Yo dije que revisáramos antes de meternos en problemas.", "No me mires así; tú también aceptaste venir."),
                listOf("Tengo una propuesta: dejamos de discutir y usamos la cabeza.", "Si salimos de esta, yo elijo la siguiente parada.", "Bueno, al menos esta historia no será aburrida.")
            ),
            listOf(
                listOf("La señal dice una cosa, pero lo que vemos cuenta otra historia.", "Esperen. Hay un detalle aquí que no encaja.", "No quiero asustarlos, pero creo que nos siguen."),
                listOf("¡Eso no estaba en el plan! ¿Alguien tiene un plan B?", "Yo puedo explicarlo... aunque quizá no les guste la explicación.", "Por favor, díganme que alguien guardó el mapa."),
                listOf("Respiren. Todavía tenemos tiempo para resolverlo.", "Dejen que revise; esta vez sí sé lo que hago.", "Si colaboramos, podemos salir sin empeorar las cosas.")
            ),
            listOf(
                listOf("Ya entendí: estábamos mirando el problema desde el lado equivocado.", "La respuesta no es correr; es pensar juntos.", "Tengo una última oportunidad. Confíen en mí."),
                listOf("Está bien, admito que tu idea tenía sentido.", "No esperaba decir esto, pero me alegra que vinieras.", "Entonces hagámoslo a nuestra manera, sin dejar a nadie atrás."),
                listOf("¡Funcionó! Y yo que ya estaba preparando mi discurso de despedida.", "La próxima vez anotamos todo antes de improvisar.", "Esto merece celebrarse, pero primero salgamos de aquí.")
            ),
            listOf(
                listOf("Lo importante es que nadie se quedó atrás.", "Hoy aprendimos algo que no viene en ningún manual.", "¿Ven? Con paciencia hasta nosotros podemos organizarnos."),
                listOf("No te acostumbres a que te dé la razón.", "La próxima aventura la planeamos con más calma... quizá.", "Yo solo quiero llegar a casa y contar esta historia."),
                listOf("Trato hecho. La próxima decisión la tomamos entre todos.", "Y que conste: esta vez sí fue trabajo en equipo.", "Fin del problema; que empiece la siguiente aventura.")
            )
        )
        val scenes = (0..3).map { index ->
            val lines = if (savedProfiles.isEmpty()) {
                dialoguePools[index].map { pool -> pool[random.nextInt(pool.size)] }
            } else {
                names.indices.map { character ->
                    val pool = dialoguePools[index][character % 3]
                    pool[random.nextInt(pool.size)]
                }
            }
            val order = if (savedProfiles.isEmpty()) {
                when (index % 2) {
                    0 -> listOf(0, 1, 2)
                    else -> listOf(1, 2, 0)
                }
            } else {
                names.indices.map { (it + index) % names.size }
            }
            buildString {
                append("ESCENA ${index + 1} — ${listOf("EL OBJETIVO", "LA COMPLICACIÓN", "EL GIRO", "LA RESOLUCIÓN")[index]}\n")
                append("ACCIÓN: ${sceneOpeners[index]}\n")
                append("DIÁLOGO:\n")
                order.forEach { character -> append("${names[character]}: ${lines[character]}\n") }
            }.trim()
        }
        return buildString {
            append("TÍTULO: ${title.ifBlank { "Historia nueva" }}\n")
            append("IDEA: $topic\n")
            append("ENFOQUE: ${theme.label}\n")
            append("PERSONAJES: ${names.joinToString(", ")}\n")
            if (savedProfiles.isNotEmpty()) {
                append("FICHAS DE REPARTO APLICADAS (proyecto: ${title.trim()}):\n")
                savedProfiles.forEach { profile ->
                    append("- ${profile.name}")
                    profile.appearance.takeIf { it.isNotBlank() }?.let { append("; apariencia: $it") }
                    profile.voice.takeIf { it.isNotBlank() }?.let { append("; voz: $it") }
                    profile.notes.takeIf { it.isNotBlank() }?.let { append("; notas: $it") }
                    append('\n')
                }
            }
            append("ESTILO VISUAL: $style\n")
            append("DURACIÓN OBJETIVO: $duration\n")
            append("VOZ: ${if (voice) "Español mexicano" else "Sin voz"}\n\n")
            append(scenes.joinToString("\n\n"))
            if (productionContext.isNotBlank()) {
                append("\n\nREFERENCIA DE CONTINUIDAD (consulta manual):\n")
                append(productionContext.take(8_000))
                if (savedProfiles.isNotEmpty()) {
                    append("\n\nNOTA: el generador local aplicó los nombres y rasgos de las fichas de reparto de este proyecto. La Biblia narrativa y las demás notas se mantienen como referencia manual; el generador local no interpreta automáticamente todo el canon. Configura un motor IA remoto para generación contextual.")
                } else {
                    append("\n\nNOTA: el generador local no interpreta ni aplica automáticamente la Biblia; usa esta referencia para revisar y corregir el borrador. Configura un motor IA remoto para generación contextual.")
                }
            } else {
                append("\n\nNOTA: Borrador creativo local con variaciones. Para diálogos más específicos y complejos, configura un motor IA remoto.")
            }
        }
    }

    private data class Theme(
        val label: String,
        val setup: String,
        val conflict: String,
        val turningPoint: String,
        val resolution: String
    )
}
