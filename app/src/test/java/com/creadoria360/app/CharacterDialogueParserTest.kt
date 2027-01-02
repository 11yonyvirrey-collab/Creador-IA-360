package com.creadoria360.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CharacterDialogueParserTest {
    @Test
    fun extractsEachSpeakerAndKeepsSceneOrder() {
        val script = """
            TÍTULO: Una aventura
            PERSONAJES: Mario, Mamá Luchó, El Tijuanado

            ESCENA 1 — INICIO
            ACCIÓN: Los tres llegan a la estación.
            DIÁLOGO:
            Mario La Mireya: ¿Listos para comenzar?
            Mamá Luchó: Sí, pero no perdamos el mapa.
            El Tijuanado: Yo lo tengo aquí.

            ESCENA 2 — GIRO
            ACCIÓN: Se apagan las luces.
            DIÁLOGOS
            Mamá Luchó: ¿Quién apagó la luz?
            Mario La Mireya: Mantengan la calma.
        """.trimIndent()

        assertEquals(
            listOf(
                CharacterDialogueParser.Line(1, "Mario La Mireya", "¿Listos para comenzar?"),
                CharacterDialogueParser.Line(1, "Mamá Luchó", "Sí, pero no perdamos el mapa."),
                CharacterDialogueParser.Line(1, "El Tijuanado", "Yo lo tengo aquí."),
                CharacterDialogueParser.Line(2, "Mamá Luchó", "¿Quién apagó la luz?"),
                CharacterDialogueParser.Line(2, "Mario La Mireya", "Mantengan la calma.")
            ),
            CharacterDialogueParser.parse(script)
        )
    }

    @Test
    fun ignoresColonsOutsideDialogueBlocks() {
        val script = """
            TÍTULO: Dos puntos no son diálogo
            IDEA: Una historia
            PERSONAJES: Ana, Luis
            ESCENA 1 — ENCUENTRO
            ACCIÓN: Ana llega.
            DIÁLOGO:
            ANA: Hola: ¿cómo estás?
            LUIS: Muy bien.
        """.trimIndent()

        assertEquals(
            listOf(
                CharacterDialogueParser.Line(1, "ANA", "Hola: ¿cómo estás?"),
                CharacterDialogueParser.Line(1, "LUIS", "Muy bien.")
            ),
            CharacterDialogueParser.parse(script)
        )
    }

    @Test
    fun returnsEmptyWhenScriptHasNoDialogueSection() {
        assertEquals(
            emptyList<CharacterDialogueParser.Line>(),
            CharacterDialogueParser.parse("ESCENA 1 — INICIO\nDos amigos se encuentran.")
        )
    }
    @Test
    fun narrationTextKeepsSceneActionsAndRemovesCharacterLines() {
        val script = """
            TÍTULO: Prueba
            ESCENA 1 — INICIO
            ACCIÓN: El grupo entra al lugar.
            DIÁLOGO:
            MARIO: ¡Vamos!
            LUCÍA: Te sigo.
            ESCENA 2 — FINAL
            ACCIÓN: Todos salen.
            DIÁLOGOS:
            MARIO: Lo logramos.
        """.trimIndent()

        val narration = CharacterDialogueAudio.narrationText(script)
        org.junit.Assert.assertTrue(narration.contains("El grupo entra al lugar."))
        org.junit.Assert.assertTrue(narration.contains("Todos salen."))
        org.junit.Assert.assertFalse(narration.contains("ACCIÓN:"))
        org.junit.Assert.assertFalse(narration.contains("MARIO:"))
        org.junit.Assert.assertFalse(narration.contains("LUCÍA:"))
    }

    @Test
    fun narrationExcludesObservationsAndMetadataAndDoesNotReadDialogueFallback() {
        val script = """
            TÍTULO: Una prueba
            PERSONAJES: Ana, Luis
            OBSERVACIONES: Leer con emoción y hacer una pausa.
            ESCENA 1 — INICIO
            ACCIÓN: Ana entra a la habitación.
            DIÁLOGO:
            ANA: Hola, Luis.
            LUIS: Buenos días.
            OBSERVACIONES: La cámara se acerca.
            ESCENA 2 — FINAL
            DESCRIPCIÓN: Ambos salen sonriendo.
            DIÁLOGOS:
            ANA: Hasta pronto.
        """.trimIndent()

        val narration = CharacterDialogueAudio.narrationText(script)
        org.junit.Assert.assertTrue(narration.contains("Ana entra a la habitación."))
        org.junit.Assert.assertTrue(narration.contains("Ambos salen sonriendo."))
        org.junit.Assert.assertFalse(narration.contains("OBSERVACIONES"))
        org.junit.Assert.assertFalse(narration.contains("TÍTULO"))
        org.junit.Assert.assertFalse(narration.contains("ANA:"))
        org.junit.Assert.assertFalse(narration.contains("Hola, Luis."))
    }

    @Test
    fun narrationIsEmptyWhenScriptContainsOnlyDialogueAndMetadata() {
        val script = """
            TÍTULO: Solo diálogo
            OBSERVACIONES: Sin narrador.
            ESCENA 1 — INICIO
            DIÁLOGOS:
            ANA: Hola.
        """.trimIndent()

        assertEquals("", CharacterDialogueAudio.narrationText(script))
    }


    @Test
    fun timelineKeepsNarrationAndCharactersInScreenplayOrder() {
        val script = """
            ESCENA 1 — INICIO
            ACCIÓN: El grupo entra a la estación.
            DIÁLOGO:
            MARIO: ¡Llegamos!
            ACCIÓN: La puerta se cierra detrás de ellos.
            DIÁLOGOS:
            MAMÁ: ¿Y ahora qué hacemos?
            ESCENA 2 — FINAL
            DESCRIPCIÓN: Se encienden las luces.
            TIJUANADO: ¡Encontré la salida!
        """.trimIndent()

        assertEquals(
            listOf(
                CharacterDialogueParser.TimelineSegment(1, null, "El grupo entra a la estación."),
                CharacterDialogueParser.TimelineSegment(1, "MARIO", "¡Llegamos!"),
                CharacterDialogueParser.TimelineSegment(1, null, "La puerta se cierra detrás de ellos."),
                CharacterDialogueParser.TimelineSegment(1, "MAMÁ", "¿Y ahora qué hacemos?"),
                CharacterDialogueParser.TimelineSegment(2, null, "Se encienden las luces."),
                CharacterDialogueParser.TimelineSegment(2, "TIJUANADO", "¡Encontré la salida!")
            ),
            CharacterDialogueParser.parseTimeline(script, includeNarration = true)
        )
    }

    @Test
    fun timelineCanExcludeNarrationButKeepCharacterDialogueOrder() {
        val script = """
            ESCENA 1 — INICIO
            ACCIÓN: El grupo entra.
            DIÁLOGO:
            MARIO: Hola.
            ACCIÓN: La puerta se cierra.
            MAMÁ: Cuidado.
        """.trimIndent()

        assertEquals(
            listOf(
                CharacterDialogueParser.TimelineSegment(1, "MARIO", "Hola.")
            ),
            CharacterDialogueParser.parseTimeline(script, includeNarration = false)
        )
    }
}
