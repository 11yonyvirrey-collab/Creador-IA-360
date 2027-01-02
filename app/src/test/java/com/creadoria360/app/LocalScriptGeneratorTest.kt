package com.creadoria360.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalScriptGeneratorTest {
    @Test
    fun includesSavedProductionBibleAsManualContinuityReference() {
        val context = "BIBLIA MAESTRA: Ana siempre lleva una chamarra roja."
        val script = LocalScriptGenerator.generate(
            title = "La ruta", idea = "Una aventura por México", style = "Cine realista",
            duration = "30 segundos", voice = true, productionContext = context, seed = 42L
        )
        assertTrue(script.contains(context))
        assertTrue(script.contains("REFERENCIA DE CONTINUIDAD (consulta manual)"))
        assertTrue(script.contains("no interpreta ni aplica automáticamente la Biblia"))
    }

    @Test
    fun keepsExistingLocalDraftNoteWhenNoProductionContextExists() {
        val script = LocalScriptGenerator.generate(
            title = "Historia", idea = "Una aventura", style = "Cine realista",
            duration = "15 segundos", voice = false, seed = 42L
        )
        assertTrue(script.contains("Borrador creativo local con variaciones"))
        assertFalse(script.contains("REFERENCIA DE CONTINUIDAD"))
        assertTrue(script.contains("Mario La Mireya"))
    }

    @Test
    fun appliesSavedProfilesOnlyFromTheRequestedProject() {
        val profiles = listOf(
            ProductionCharacterProfile("La ruta", "Ana", "Chamarra roja", "Voz tranquila", "Protagonista"),
            ProductionCharacterProfile("La ruta", "Bruno", "Sombrero negro", "Voz grave"),
            ProductionCharacterProfile("Otra película", "Celia", "Vestido azul"),
            ProductionCharacterProfile("", "Sin proyecto"),
            ProductionCharacterProfile("La ruta", "   ")
        )
        val selected = ProductionCharacterProfiles.forProject(profiles, "la ruta")
        val script = LocalScriptGenerator.generate(
            title = "La ruta", idea = "Una aventura por México", style = "Cine realista",
            duration = "30 segundos", voice = true, productionContext = "BIBLIA MAESTRA: canon narrativo.",
            seed = 42L, characterProfiles = selected
        )
        assertEquals(listOf("Ana", "Bruno"), selected.map { it.name })
        assertTrue(script.contains("PERSONAJES: Ana, Bruno"))
        assertTrue(script.contains("FICHAS DE REPARTO APLICADAS"))
        assertTrue(script.contains("Chamarra roja"))
        assertTrue(script.contains("Voz tranquila"))
        assertFalse(script.contains("Celia"))
        assertFalse(script.contains("Mario La Mireya"))
        assertTrue(script.contains("La Biblia narrativa y las demás notas se mantienen como referencia manual"))
    }

    @Test
    fun profilesForAnotherProjectNeverEnterTheRequestedCast() {
        val profiles = listOf(ProductionCharacterProfile("Proyecto A", "Alma"), ProductionCharacterProfile("Proyecto B", "Beto"))
        val selected = ProductionCharacterProfiles.forProject(profiles, "Proyecto A")
        assertEquals(listOf("Alma"), selected.map { it.name })
    }
}
