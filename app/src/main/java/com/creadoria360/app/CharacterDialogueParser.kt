package com.creadoria360.app

/**
 * Extracts spoken character lines from screenplay dialogue blocks.
 * Only lines inside DIÁLOGO/DIÁLOGOS sections are considered, so headings
 * such as TÍTULO, IDEA and PERSONAJES can never become spoken dialogue.
 */
internal object CharacterDialogueParser {
    data class Line(
        val sceneIndex: Int,
        val speaker: String,
        val text: String
    )

    private val sceneHeading = Regex("^ESCENA\\s*\\d*\\s*[—–:-]?.*$", RegexOption.IGNORE_CASE)
    private val dialogueHeading = Regex("^DIÁLOGOS?\\s*:?\\s*$", RegexOption.IGNORE_CASE)
    private val speakerLine = Regex("^([^:\\n]{1,60}):\\s*(.+)$")

    fun parse(script: String): List<Line> {
        val result = mutableListOf<Line>()
        var sceneIndex = 0
        var inDialogue = false

        script.lineSequence().map(String::trim).forEach { line ->
            if (line.isEmpty()) return@forEach
            if (sceneHeading.matches(line)) {
                sceneIndex++
                inDialogue = false
                return@forEach
            }
            if (dialogueHeading.matches(line)) {
                if (sceneIndex == 0) sceneIndex = 1
                inDialogue = true
                return@forEach
            }
            if (!inDialogue) return@forEach

            val match = speakerLine.matchEntire(line) ?: return@forEach
            val speaker = match.groupValues[1].trim()
            val spokenText = match.groupValues[2].trim()
            if (speaker.isNotEmpty() && spokenText.isNotEmpty()) {
                result += Line(sceneIndex.coerceAtLeast(1), speaker, spokenText)
            }
        }
        return result
    }
}
