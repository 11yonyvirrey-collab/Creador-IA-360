package com.creadoria360.app

import android.content.Context
import org.json.JSONArray

/** Read-only bridge from Cine IA Studio to the main script generator. */
internal data class ProductionCharacterProfile(
    val project: String,
    val name: String,
    val appearance: String = "",
    val voice: String = "",
    val notes: String = ""
)

/** Read-only bridge from Cine IA Studio to the main script generator. */
internal object CineProductionContext {
    fun readCharacterProfiles(context: Context, projectName: String): List<ProductionCharacterProfile> {
        val requestedTitle = projectName.trim()
        if (requestedTitle.isBlank()) return emptyList()
        val prefs = context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE)
        val cineTitle = prefs.getString("cine_title", "")?.trim().orEmpty()
        if (cineTitle.isNotBlank() && !cineTitle.equals(requestedTitle, ignoreCase = true)) {
            return emptyList()
        }
        return runCatching {
            val array = JSONArray(prefs.getString("production_continuity_records_v1", "[]") ?: "[]")
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val owner = item.optString("project").trim()
                    if (owner.isBlank() || !owner.equals(requestedTitle, ignoreCase = true)) continue
                    if (!item.optString("type").trim().equals("Personaje", ignoreCase = true)) continue
                    val name = item.optString("name").trim()
                    if (name.isBlank()) continue
                    add(ProductionCharacterProfile(owner, name, item.optString("appearance").trim(),
                        item.optString("voice").trim(), item.optString("notes").trim()))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun read(context: Context, projectName: String): String {
        val prefs = context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE)
        val cineTitle = prefs.getString("cine_title", "")?.trim().orEmpty()
        val requestedTitle = projectName.trim()
        if (cineTitle.isNotBlank() && requestedTitle.isNotBlank() &&
            !cineTitle.equals(requestedTitle, ignoreCase = true)) {
            return "CONTEXTO DE PRODUCCIÓN NO VINCULADO: el proyecto de Crear («$requestedTitle») no coincide con Cine IA («$cineTitle»). No mezcles biblias de producciones distintas. Usa el mismo nombre en ambas secciones para vincularlas."
        }
        val title = cineTitle.ifBlank { requestedTitle }
        val format = prefs.getString("cine_format", "")?.trim().orEmpty()
        val genre = prefs.getString("cine_genre", "")?.trim().orEmpty()
        val episodes = prefs.getString("cine_episodes", "")?.trim().orEmpty()
        val premise = prefs.getString("cine_premise", "")?.trim().orEmpty()
        val characters = prefs.getString("cine_characters", "")?.trim().orEmpty()
        val bible = prefs.getString("cine_master_bible_v1", "")?.trim().orEmpty()
        val continuity = prefs.getString("cine_continuity_notes_v1", "")?.trim().orEmpty()
        val episode = prefs.getString("cine_episode_focus_v1", "")?.trim().orEmpty()
        val shots = runCatching {
            val array = JSONArray(prefs.getString("production_storyboard_shots_v1", "[]") ?: "[]")
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val owner = item.optString("project").trim()
                    if (owner.isNotBlank() && !owner.equals(title, true) && !owner.equals(projectName.trim(), true)) continue
                    val shotTitle = item.optString("title").trim()
                    if (shotTitle.isBlank()) continue
                    add(buildString {
                        append("- Plano ${item.optString("number").ifBlank { "s/n" }}: $shotTitle")
                        item.optString("episode").trim().takeIf { it.isNotBlank() }?.let { append("; episodio: $it") }
                        item.optString("scene").trim().takeIf { it.isNotBlank() }?.let { append("; escena: $it") }
                        item.optString("framing").trim().takeIf { it.isNotBlank() }?.let { append("; encuadre: $it") }
                        item.optString("angle").trim().takeIf { it.isNotBlank() }?.let { append("; ángulo: $it") }
                        item.optString("movement").trim().takeIf { it.isNotBlank() }?.let { append("; cámara: $it") }
                        item.optString("duration").trim().takeIf { it.isNotBlank() }?.let { append("; duración: $it") }
                        item.optString("visual").trim().takeIf { it.isNotBlank() }?.let { append("; referencia visual: $it") }
                        item.optString("notes").trim().takeIf { it.isNotBlank() }?.let { append("; notas: $it") }
                    })
                }
            }
        }.getOrDefault(emptyList())
        val records = runCatching {
            val array = JSONArray(prefs.getString("production_continuity_records_v1", "[]") ?: "[]")
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val owner = item.optString("project").trim()
                    if (owner.isNotBlank() && !owner.equals(title, true) && !owner.equals(projectName.trim(), true)) continue
                    val name = item.optString("name").trim()
                    if (name.isBlank()) continue
                    add(buildString {
                        append("- ${item.optString("type", "Referencia")}: $name")
                        item.optString("episodeScene").trim().takeIf { it.isNotBlank() }?.let { append("; episodio/escena: $it") }
                        item.optString("appearance").trim().takeIf { it.isNotBlank() }?.let { append("; apariencia/vestuario: $it") }
                        item.optString("voice").trim().takeIf { it.isNotBlank() }?.let { append("; voz/sonido: $it") }
                        item.optString("notes").trim().takeIf { it.isNotBlank() }?.let { append("; continuidad: $it") }
                    })
                }
            }
        }.getOrDefault(emptyList())
        val sections = listOf(
            "PRODUCCIÓN" to title,
            "FORMATO" to format,
            "GÉNERO" to genre,
            "EXTENSIÓN" to episodes,
            "PREMISA" to premise,
            "PERSONAJES" to characters,
            "BIBLIA MAESTRA / CANON" to bible,
            "REGISTRO DE CONTINUIDAD" to continuity,
            "EPISODIO O SECUENCIA ACTUAL" to episode,
            "FICHAS DE CONTINUIDAD" to records.joinToString("\n"),
            "STORYBOARD Y PLANOS DEL PROYECTO" to shots.joinToString("\n")
        ).filter { it.second.isNotBlank() }
        if (sections.isEmpty()) return "CONTEXTO DE PRODUCCIÓN: no hay Biblia ni fichas guardadas. No inventes canon previo."
        return buildString {
            append("CONTEXTO DE PRODUCCIÓN — DATOS GUARDADOS; TRÁTALOS COMO CANON:\n")
            sections.forEach { (label, value) ->
                append("\n$label:\n")
                append(value.take(4_000))
                append('\n')
            }
            append("\nRespeta nombres, apariencia, vestuario, voz, relaciones y cronología. No cambies hechos establecidos; señala contradicciones y marca POR DEFINIR lo que no esté documentado.")
        }.take(12_000)
    }
}
