package com.creadoria360.app

import org.junit.Assert.assertEquals
import org.junit.Test

class StoryboardSceneParserTest {
    @Test
    fun parsesMultipleScenesWithoutMixingTheirText() {
        assertEquals(
            listOf("ESCENA 1 — INICIO\nAmanece en la ciudad.", "ESCENA 2: VIAJE\nEl personaje sale."),
            StoryboardSceneParser.parse("ESCENA 1 — INICIO\nAmanece en la ciudad.\n\nESCENA 2: VIAJE\nEl personaje sale.")
        )
    }

    @Test
    fun excludesDialogueBlockFromVisualDescription() {
        assertEquals(
            listOf("ESCENA 1 — ENCUENTRO\nDos amigos se saludan."),
            StoryboardSceneParser.parse("ESCENA 1 — ENCUENTRO\nDos amigos se saludan.\nDIÁLOGOS\nANA: Hola.\nLUIS: ¿Qué tal?")
        )
    }

    @Test
    fun keepsHeadingWhenSceneHasNoDescription() {
        assertEquals(
            listOf("ESCENA 1"),
            StoryboardSceneParser.parse("ESCENA 1\nDIÁLOGOS\nANA: Hola.")
        )
    }

    @Test
    fun createsFallbackWhenThereAreNoSceneHeadings() {
        assertEquals(
            listOf("ESCENA 1 — HISTORIA\nUna historia sencilla."),
            StoryboardSceneParser.parse("Una historia sencilla.")
        )
    }
}
