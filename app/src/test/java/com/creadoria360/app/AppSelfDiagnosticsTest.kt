package com.creadoria360.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSelfDiagnosticsTest {
    @Test
    fun reportContainsTechnicalSummaryAndIntegrityResults() {
        val report = AppDiagnosticSnapshot(
            appVersion = "1.8.6",
            androidApi = 36,
            savedProjects = 3,
            projectBackups = 2,
            preferenceKeys = 24,
            estimatedPreferenceKb = 12,
            jsonChecks = listOf("Proyectos" to true, "Gastos" to false),
            backendConfigured = true,
            selectedEngine = "AUTO"
        ).toReport()

        assertTrue(report.contains("Versión: 1.8.6"))
        assertTrue(report.contains("Proyectos guardados (solo cantidad): 3"))
        assertTrue(report.contains("Proyectos: correcto"))
        assertTrue(report.contains("Gastos: requiere revisión"))
        assertTrue(report.contains("Backend HTTPS configurado: sí"))
    }

    @Test
    fun reportExplicitlyExcludesPrivateProjectContentAndCredentials() {
        val report = AppDiagnosticSnapshot(
            appVersion = "1.8.6",
            androidApi = 36,
            savedProjects = 1,
            projectBackups = 1,
            preferenceKeys = 10,
            estimatedPreferenceKb = 4,
            jsonChecks = emptyList(),
            backendConfigured = false,
            selectedEngine = "LOCAL"
        ).toReport()

        assertTrue(report.contains("No incluye nombres de proyectos"))
        assertTrue(report.contains("tokens, claves API"))
        assertFalse(report.contains("Bearer "))
        assertFalse(report.contains("GEMINI_API_KEY="))
    }
}
