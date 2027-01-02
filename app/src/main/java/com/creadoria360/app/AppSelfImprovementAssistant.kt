package com.creadoria360.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray

internal data class AppDiagnosticSnapshot(
    val appVersion: String,
    val androidApi: Int,
    val savedProjects: Int,
    val projectBackups: Int,
    val preferenceKeys: Int,
    val estimatedPreferenceKb: Long,
    val jsonChecks: List<Pair<String, Boolean>>,
    val backendConfigured: Boolean,
    val selectedEngine: String
) {
    fun toReport(): String = buildString {
        appendLine("INFORME TÉCNICO DE CREADOR IA 360")
        appendLine("Versión: $appVersion")
        appendLine("Android API: $androidApi")
        appendLine("Proyectos guardados (solo cantidad): $savedProjects")
        appendLine("Copias locales de proyectos (solo cantidad): $projectBackups")
        appendLine("Claves de preferencias: $preferenceKeys")
        appendLine("Tamaño estimado de preferencias: ${estimatedPreferenceKb} KB")
        appendLine("Backend HTTPS configurado: ${if (backendConfigured) "sí" else "no"}")
        appendLine("Motor IA seleccionado: $selectedEngine")
        appendLine("INTEGRIDAD DE REGISTROS:")
        jsonChecks.forEach { (label, valid) ->
            appendLine("- $label: ${if (valid) "correcto" else "requiere revisión"}")
        }
        appendLine()
        appendLine("PRIVACIDAD: contiene solo metadatos técnicos y cantidades.")
        appendLine("No incluye nombres de proyectos, guiones, diálogos, videos, imágenes, archivos, tokens, claves API ni conversaciones.")
        appendLine("LÍMITES: no inspecciona el código fuente ni ejecuta pruebas completas del dispositivo.")
    }
}

internal object AppSelfDiagnostics {
    private val jsonStores = listOf(
        "Proyectos guardados" to "saved_projects_v1",
        "Copias de proyectos" to "project_snapshots_v1",
        "Ingresos" to "publishing_income_records_v1",
        "Gastos" to "financial_expenses_v1",
        "Presupuestos" to "project_budgets_v1",
        "Oportunidades comerciales" to "commercial_opportunities_v1",
        "Acuerdos de marca" to "brand_agreements_v1",
        "Cobros" to "billing_receivables_v1"
    )

    fun collect(context: Context, prefs: SharedPreferences): AppDiagnosticSnapshot {
        val checks = jsonStores.map { (label, key) ->
            val raw = prefs.getString(key, "[]") ?: "[]"
            label to runCatching { JSONArray(raw); true }.getOrDefault(false)
        }
        val entries = prefs.all
        val estimatedBytes = entries.entries.sumOf { (key, value) ->
            key.length * 2L + when (value) {
                is String -> value.length * 2L
                is Set<*> -> value.sumOf { (it?.toString()?.length ?: 0) * 2L }
                else -> 16L
            }
        }
        val version = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "no disponible"
        }.getOrDefault("no disponible")
        val backendUrl = prefs.getString("gemini_backend_url", "").orEmpty()
        val tokenPresent = runCatching {
            BackendTokenStore.getOrMigrate(context, prefs).isNotBlank()
        }.getOrDefault(false)
        return AppDiagnosticSnapshot(
            appVersion = version,
            androidApi = Build.VERSION.SDK_INT,
            savedProjects = runCatching { JSONArray(prefs.getString("saved_projects_v1", "[]") ?: "[]").length() }.getOrDefault(0),
            projectBackups = runCatching { JSONArray(prefs.getString("project_snapshots_v1", "[]") ?: "[]").length() }.getOrDefault(0),
            preferenceKeys = entries.size,
            estimatedPreferenceKb = estimatedBytes / 1024L,
            jsonChecks = checks,
            backendConfigured = backendUrl.startsWith("https://") && tokenPresent,
            selectedEngine = prefs.getString("ai_engine", "AUTO") ?: "AUTO"
        )
    }
}

@Composable
internal fun AppSelfImprovementAssistant(context: Context, prefs: SharedPreferences) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(AppSelfDiagnostics.collect(context, prefs)) }
    var aiReview by remember { mutableStateOf(prefs.getString("app_self_diagnosis_ai_review_v1", "") ?: "") }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("El informe local está listo. La revisión remota requiere un backend IA HTTPS configurado.") }
    var autoAnalyze by remember { mutableStateOf(prefs.getBoolean("app_ai_auto_report_enabled", false)) }
    var autoAttempted by remember { mutableStateOf(false) }

    suspend fun analyzeWithAi() {
        if (loading) return
        loading = true
        status = "Preparando informe técnico y consultando el motor IA…"
        try {
            snapshot = AppSelfDiagnostics.collect(context, prefs)
            val report = snapshot.toReport()
            prefs.edit().putString("app_self_diagnosis_report_v1", report).apply()
            val backendUrl = prefs.getString("gemini_backend_url", "").orEmpty()
            val accessToken = BackendTokenStore.getOrMigrate(context, prefs)
            val engine = AiEngine.values().firstOrNull {
                it.name == (prefs.getString("ai_engine", "AUTO") ?: "AUTO")
            } ?: AiEngine.AUTO
            val prompt = "Audita el estado técnico resumido de Creador IA 360. Identifica faltantes probables, riesgos, mejoras pequeñas y pruebas necesarias. Prioriza por impacto, urgencia y esfuerzo; separa hechos del informe, hipótesis y propuestas. No afirmes que inspeccionaste el código fuente ni que ejecutaste pruebas. No recomiendes borrar datos, desinstalar la app ni cambiar llaves de firma. Propón cambios que podamos revisar antes de implementarlos."
            val result = AiOrchestrator.execute(
                selected = engine,
                backendUrl = backendUrl,
                task = AiTask.APP,
                userInput = prompt,
                conversationContext = report,
                accessToken = accessToken,
                allowOpenAiFallback = prefs.getBoolean("ai_allow_openai_fallback", false)
            )
            aiReview = result.result.text
            prefs.edit().putString("app_self_diagnosis_ai_review_v1", aiReview).apply()
            status = "Análisis recibido de ${result.result.engine.label}. Revisa las propuestas antes de cambiar el proyecto."
        } catch (error: Exception) {
            status = error.message ?: "No se pudo completar el análisis IA."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(autoAnalyze) {
        if (autoAnalyze && !autoAttempted) {
            autoAttempted = true
            analyzeWithAi()
        }
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("🤖 Asistente de mejora de la aplicación", style = MaterialTheme.typography.titleLarge)
        Text("Revisa metadatos técnicos y pide a la IA propuestas para mejorar Creador IA 360.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Informe local", fontWeight = FontWeight.Bold)
                Text("Versión ${snapshot.appVersion} · Android API ${snapshot.androidApi}")
                Text("${snapshot.savedProjects} proyectos · ${snapshot.projectBackups} copias · ${snapshot.preferenceKeys} claves locales")
                Text(
                    "${snapshot.jsonChecks.count { it.second }}/${snapshot.jsonChecks.size} registros con formato correcto",
                    color = if (snapshot.jsonChecks.all { it.second }) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                OutlinedButton(onClick = {
                    snapshot = AppSelfDiagnostics.collect(context, prefs)
                    prefs.edit().putString("app_self_diagnosis_report_v1", snapshot.toReport()).apply()
                    status = "Informe local actualizado. No se envió información."
                }, modifier = Modifier.fillMaxWidth()) { Text("Actualizar diagnóstico local") }
            }
        }
        Card {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Revisión con IA", fontWeight = FontWeight.Bold)
                Text("Solo se envía el resumen técnico. No se envían proyectos, guiones, diálogos, videos, fotos, archivos ni credenciales.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Analizar automáticamente al abrir esta sección", modifier = Modifier.weight(1f))
                    Switch(checked = autoAnalyze, onCheckedChange = {
                        autoAnalyze = it
                        prefs.edit().putBoolean("app_ai_auto_report_enabled", it).apply()
                        if (!it) status = "El análisis automático quedó desactivado."
                    })
                }
                Button(enabled = !loading, onClick = { scope.launch { analyzeWithAi() } }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (loading) "Analizando…" else "Analizar y proponer mejoras")
                }
                Text(status, fontSize = 12.sp)
            }
        }
        if (aiReview.isNotBlank()) {
            Card {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Propuestas de la IA", fontWeight = FontWeight.Bold)
                    Text(aiReview)
                }
            }
        }
        OutlinedButton(onClick = {
            val text = buildString {
                append(snapshot.toReport())
                if (aiReview.isNotBlank()) {
                    appendLine()
                    appendLine("REVISIÓN DE IA:")
                    append(aiReview)
                }
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Diagnóstico técnico de Creador IA 360")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Compartir informe con ChatGPT"))
        }, modifier = Modifier.fillMaxWidth()) { Text("Compartir informe con ChatGPT") }
        Text(
            "La IA propone; no modifica código ni publica actualizaciones. Al activar el análisis automático, se consultará el motor configurado al abrir esta sección. Las consultas remotas pueden consumir cuota o generar cargos.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
