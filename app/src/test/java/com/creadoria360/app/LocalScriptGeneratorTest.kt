package com.creadoria360.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalScriptGeneratorTest {
    @Test
    fun includesSavedProductionBibleAsManualContinuityReference() {
        val context = "BIBLIA MAESTRA: Ana siempre lleva una chamarra roja."
        val script = LocalScriptGenerator.generate(
            title = "La ruta",
            idea = "Una aventura por México",
            style = "Cine realista",
            duration = "30 segundos",
            voice = true,
            productionContext = context,
            seed = 42L
        )

        assertTrue(script.contains(context))
        assertTrue(script.contains("REFERENCIA DE CONTINUIDAD (consulta manual)"))
        assertTrue(script.contains("no interpreta ni aplica automáticamente la Biblia"))
    }

    @Test
    fun keepsExistingLocalDraftNoteWhenNoProductionContextExists() {
        val script = LocalScriptGenerator.generate(
            title = "Historia",
            idea = "Una aventura",
            style = "Cine realista",
            duration = "15 segundos",
            voice = false,
            seed = 42L
        )

        assertTrue(script.contains("Borrador creativo local con variaciones"))
        assertFalse(script.contains("REFERENCIA DE CONTINUIDAD"))
    }
}
