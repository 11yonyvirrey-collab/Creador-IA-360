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
            NOTA: Esta línea no tiene formato de personaje y se ignora.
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
}
