package com.creadoria360.app

/**
 * Converts the saved screenplay into display-ready storyboard cards.
 * Dialogue sections are intentionally excluded from scene descriptions.
 */
internal object StoryboardSceneParser {
    private val sceneHeading = Regex("^ESCENA\\s*\\d*\\s*[—–:-]?.*$", RegexOption.IGNORE_CASE)
    private val dialogueHeading = Regex("^DIÁLOGOS?\\b.*$", RegexOption.IGNORE_CASE)

    fun parse(script: String): List<String> {
        val lines = script.lineSequence().map(String::trim).toList()
        val starts = lines.indices.filter { sceneHeading.matches(lines[it]) }
        if (starts.isEmpty()) {
            val fallback = script.trim().take(500)
            return listOf("ESCENA 1 — HISTORIA" + if (fallback.isBlank()) "" else "\n$fallback")
        }

        return starts.mapIndexed { index, start ->
            val end = starts.getOrNull(index + 1) ?: lines.size
            val content = mutableListOf<String>()
            var inDialogue = false
            for (line in lines.subList(start + 1, end)) {
                if (line.isBlank()) continue
                if (dialogueHeading.matches(line)) {
                    inDialogue = true
                    continue
                }
                if (!inDialogue) content += line
            }
            val heading = lines[start]
            val description = content.joinToString(" ")
            if (description.isBlank()) heading else "$heading\n$description"
        }
    }
}
