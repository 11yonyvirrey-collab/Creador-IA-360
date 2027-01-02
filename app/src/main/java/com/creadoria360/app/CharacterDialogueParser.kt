package com.creadoria360.app

/**
 * Extracts spoken character lines and optional scene narration in screenplay order.
 * Only lines inside DIÁLOGO/DIÁLOGOS sections are treated as character speech.
 */
internal object CharacterDialogueParser {
    data class Line(
        val sceneIndex: Int,
        val speaker: String,
        val text: String
    )

    data class TimelineSegment(
        val sceneIndex: Int,
        val speaker: String?,
        val text: String
    )

    private val sceneHeading = Regex("^ESCENA\\s*\\d*\\s*[—–:-]?.*$", RegexOption.IGNORE_CASE)
    private val dialogueHeading = Regex("^DIÁLOGOS?\\s*:?\\s*$", RegexOption.IGNORE_CASE)
    private val speakerLine = Regex("^([^:\\n]{1,60}):\\s*(.+)$")
    private val nonSpokenHeading = Regex(
        "^(TÍTULO|TITULO|IDEA|PERSONAJES|OBSERVACIONES?|NOTAS?|INDICACIONES?|DURACIÓN|DURACION|FORMATO|MÚSICA|MUSICA|VOZ)\\s*:",
        RegexOption.IGNORE_CASE
    )
    private val actionPrefix = Regex("^(ACCIÓN|ACCION|DESCRIPCIÓN|DESCRIPCION|NARRADOR)\\s*:\\s*", RegexOption.IGNORE_CASE)

    fun parse(script: String): List<Line> =
        parseTimeline(script, includeNarration = false)
            .mapNotNull { segment ->
                segment.speaker?.let { Line(segment.sceneIndex, it, segment.text) }
            }

    /**
     * Produces one ordered voice timeline. Narration segments and character dialogue
     * are never scheduled as independent overlapping tracks.
     */
    fun parseTimeline(script: String, includeNarration: Boolean = true): List<TimelineSegment> {
        val result = mutableListOf<TimelineSegment>()
        var sceneIndex = 0
        var inDialogue = false
        var dialogueSeenInScene = false
        var insideScene = false

        script.lineSequence().map(String::trim).forEach { line ->
            if (line.isEmpty()) return@forEach
            if (sceneHeading.matches(line)) {
                sceneIndex++
                inDialogue = false
                dialogueSeenInScene = false
                insideScene = true
                return@forEach
            }
            if (dialogueHeading.matches(line)) {
                if (sceneIndex == 0) sceneIndex = 1
                inDialogue = true
                dialogueSeenInScene = true
                return@forEach
            }
            val isActionLine = actionPrefix.containsMatchIn(line)
            // Once a dialogue block has been interrupted by action/narration, require
            // another explicit DIÁLOGO heading before accepting more character lines.
            // At the start of a scene, a clearly labelled speaker may follow a
            // DESCRIPCIÓN block even when the heading was omitted by the script.
            val allowImplicitSpeaker = !dialogueSeenInScene && insideScene
            if ((inDialogue || allowImplicitSpeaker) && !isActionLine) {
                val match = speakerLine.matchEntire(line)
                if (match != null) {
                    val speaker = match.groupValues[1].trim()
                    val spokenText = match.groupValues[2].trim()
                    if (speaker.isNotEmpty() && spokenText.isNotEmpty()) {
                        result += TimelineSegment(sceneIndex.coerceAtLeast(1), speaker, spokenText)
                        if (inDialogue) return@forEach
                    }
                    if (inDialogue) return@forEach
                } else if (inDialogue) {
                    return@forEach
                }
            }
            if (inDialogue && isActionLine) inDialogue = false
            if (!includeNarration || !insideScene || nonSpokenHeading.containsMatchIn(line)) return@forEach
            val spoken = line.replace(actionPrefix, "").trim()
            if (spoken.isNotBlank()) {
                result += TimelineSegment(sceneIndex.coerceAtLeast(1), null, spoken)
            }
        }
        return result
    }
}
