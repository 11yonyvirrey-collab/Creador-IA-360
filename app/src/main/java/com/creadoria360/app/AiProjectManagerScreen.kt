package com.creadoria360.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class ManagerTask(
    val id: Long,
    val title: String,
    val done: Boolean,
    val project: String = "",
    val module: String = "General",
    val priority: String = "P1"
)

private fun managerArrayCount(prefs: android.content.SharedPreferences, key: String): Int =
    runCatching { JSONArray(prefs.getString(key, "[]") ?: "[]").length() }.getOrDefault(0)

private fun managerProjectSummary(context: Context): String {
    val prefs = context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE)
    val saved = runCatching { JSONArray(prefs.getString("saved_projects_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
    val productions = runCatching { JSONArray(prefs.getString("cine_productions_library_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
    val characterCanon = prefs.getString("cine_characters", "").orEmpty()
    val masterBible = prefs.getString("cine_master_bible_v1", "").orEmpty()
    val continuityNotes = prefs.getString("cine_continuity_notes_v1", "").orEmpty()
    val continuityRecords = runCatching { JSONArray(prefs.getString("production_continuity_records_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
    val modules = listOf(
        "Guiones y producción" to "production_scripts_v1",
        "Storyboard y planos" to "production_storyboard_shots_v1",
        "Continuidad" to "production_continuity_records_v1",
        "Tareas de publicación" to "publishing_work_tasks_v1",
        "Cola de publicación" to "publishing_queue_v1",
        "Campañas" to "publishing_campaigns_v1",
        "Experimentos de contenido" to "publishing_content_experiments_v1",
        "Métricas de campañas" to "publishing_campaign_metrics_v1",
        "Presupuestos" to "project_budgets_v1",
        "Ingresos registrados" to "publishing_income_records_v1",
        "Patrocinios" to "sponsorship_campaigns_v1",
        "Acuerdos de marca" to "brand_agreements_v1"
    )
    return buildString {
        append("PROYECTOS DE VIDEO GUARDADOS (").append(saved.length()).append("):\n")
        for (i in 0 until saved.length()) {
            val p = saved.optJSONObject(i) ?: continue
            append("- ").append(p.optString("name", "Proyecto sin nombre"))
                .append(" | duración: ").append(p.optString("duration", "POR DEFINIR"))
                .append(" | estilo: ").append(p.optString("style", "POR DEFINIR"))
                .append(" | idea: ").append(p.optString("prompt").take(250))
                .append(" | guion: ").append(if (p.optString("script").isBlank()) "pendiente" else "disponible")
                .append('\n')
        }
        append("\nPELÍCULAS Y MINISERIES (").append(productions.length()).append("):\n")
        for (i in 0 until productions.length()) {
            val p = productions.optJSONObject(i) ?: continue
            val data = p.optJSONObject("data") ?: JSONObject()
            append("- ").append(p.optString("title", data.optString("title", "Producción sin título")))
                .append(" | formato: ").append(data.optString("formatType", "POR DEFINIR"))
                .append(" | género: ").append(data.optString("genre", "POR DEFINIR"))
                .append(" | premisa: ").append(data.optString("premise").take(250))
                .append('\n')
        }
        append("\nCANON Y PERSONAJES DEL PROYECTO DE CINE ACTUAL:\n")
        append("Proyecto: ").append(prefs.getString("cine_title", "").orEmpty().ifBlank { "Sin título" }).append("\n")
        append("Personajes / descripciones:\n")
        append(if (characterCanon.isBlank()) "Sin ficha general guardada.\n" else characterCanon.take(1800) + "\n")
        append("Biblia maestra:\n")
        append(if (masterBible.isBlank()) "Sin biblia maestra guardada.\n" else masterBible.take(1800) + "\n")
        append("Notas generales de continuidad:\n")
        append(if (continuityNotes.isBlank()) "Sin notas generales guardadas.\n" else continuityNotes.take(900) + "\n")
        append("REGISTROS ESTRUCTURADOS DE CONTINUIDAD (").append(continuityRecords.length()).append("):\n")
        for (i in 0 until minOf(continuityRecords.length(), 25)) {
            val record = continuityRecords.optJSONObject(i) ?: continue
            append("- ").append(record.optString("type", "Referencia")).append(": ").append(record.optString("name", "Sin nombre"))
                .append(" | proyecto: ").append(record.optString("project", "Sin asignar"))
                .append(" | episodio/escena: ").append(record.optString("episodeScene", "POR DEFINIR"))
                .append(" | apariencia: ").append(record.optString("appearance").take(140))
                .append(" | voz: ").append(record.optString("voice").take(140))
                .append(" | continuidad: ").append(record.optString("notes").take(180)).append("\n")
        }
        if (continuityRecords.length() > 25) append("Hay ").append(continuityRecords.length() - 25).append(" registros adicionales no incluidos.\n")
        append("\nESTADO DE OTROS MÓDULOS DE LA APP (conteos locales):\n")
        modules.forEach { (label, key) ->
            append("- ").append(label).append(": ").append(managerArrayCount(prefs, key)).append('\n')
        }
        append("\nPLANES DE CINE Y PRODUCCIÓN GUARDADOS:\n")
        listOf(
            "Biblia maestra" to "cine_master_bible_v1",
            "Plan de rodaje" to "cine_shooting_plan_v1",
            "Calendario de rodaje" to "cine_shooting_calendar_v1",
            "Plan de postproducción" to "cine_postproduction_plan_v1",
            "Diseño de sonido" to "cine_sound_design_plan_v1",
            "Doblaje" to "cine_voice_dubbing_plan_v1",
            "Música" to "cine_music_score_plan_v1",
            "Promoción" to "cine_trailer_promo_plan_v1",
            "Arte y carteles" to "cine_poster_art_plan_v1",
            "Marca" to "cine_social_brand_kit_v1",
            "Recursos" to "cine_resource_plan_v1"
        ).forEach { (label, key) ->
            val savedText = prefs.getString(key, "").orEmpty()
            append("- ").append(label).append(": ").append(if (savedText.isBlank()) "sin guardar" else "guardado (${savedText.length} caracteres)").append('\n')
        }
        if (saved.length() == 0 && productions.length() == 0) append("\nAún no hay proyectos principales guardados. Los conteos anteriores indican el contenido disponible en los demás módulos.\n")
    }.take(7_000)
}
private fun readManagerTasks(context: Context): List<ManagerTask> {
    val raw = context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE)
        .getString("ai_manager_tasks_v1", "[]") ?: "[]"
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                if (title.isNotBlank()) add(ManagerTask(
                    id = item.optLong("id", i.toLong()),
                    title = title,
                    done = item.optBoolean("done", false),
                    project = item.optString("project", ""),
                    module = item.optString("module", "General"),
                    priority = item.optString("priority", "P1")
                ))
            }
        }
    }.getOrDefault(emptyList())
}

private fun writeManagerTasks(context: Context, tasks: List<ManagerTask>) {
    val array = JSONArray()
    tasks.take(100).forEach { task ->
        array.put(JSONObject().put("id", task.id).put("title", task.title).put("done", task.done)
            .put("project", task.project).put("module", task.module).put("priority", task.priority))
    }
    context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE)
        .edit().putString("ai_manager_tasks_v1", array.toString()).apply()
}

@Composable
internal fun AiProjectManagerScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var request by remember { mutableStateOf("Revisa todos mis proyectos. Ordénalos por prioridad, detecta bloqueos y dime cuál es el siguiente paso concreto para avanzar sin gastar dinero.") }
    var plan by remember { mutableStateOf(prefs.getString("ai_manager_last_plan_v1", "") ?: "") }
    var status by remember { mutableStateOf("Gerente IA lista. La información se lee del almacenamiento local de Creador IA 360.") }
    var loading by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableStateOf(0) }
    var newTask by remember { mutableStateOf("") }
    var taskProject by remember { mutableStateOf("") }
    var taskModule by remember { mutableStateOf("General") }
    var taskPriority by remember { mutableStateOf("P1") }
    val tasks = remember { mutableStateListOf<ManagerTask>().apply { addAll(readManagerTasks(context)) } }
    val projectSummary = remember(refreshKey) { managerProjectSummary(context) }
    val completed = tasks.count { it.done }
    val progress = if (tasks.isEmpty()) 0f else completed.toFloat() / tasks.size.toFloat()

    Column(
        modifier = Modifier.fillMaxWidth().padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF17152B))) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("GERENCIA CENTRAL IA", color = Color(0xFFC9B8FF), fontWeight = FontWeight.Bold)
                Text("Una sola coordinadora para tus proyectos", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Organiza videos, películas, miniseries, guiones, producción, promoción y entregas. Supervisa y propone; no borra ni modifica tus proyectos por su cuenta.", color = Color(0xFFE2DDF0))
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Panel general", fontWeight = FontWeight.Bold)
                Text("Videos guardados: " + runCatching { JSONArray(prefs.getString("saved_projects_v1", "[]") ?: "[]").length() }.getOrDefault(0))
                Text("Películas/miniseries: " + runCatching { JSONArray(prefs.getString("cine_productions_library_v1", "[]") ?: "[]").length() }.getOrDefault(0))
                Text("Guiones: " + managerArrayCount(prefs, "production_scripts_v1") + " · Storyboard: " + managerArrayCount(prefs, "production_storyboard_shots_v1"))
                Text("Continuidad: " + managerArrayCount(prefs, "production_continuity_records_v1") + " · Tareas de publicación: " + managerArrayCount(prefs, "publishing_work_tasks_v1"))
                Text("Campañas: " + managerArrayCount(prefs, "publishing_campaigns_v1") + " · Cola de publicación: " + managerArrayCount(prefs, "publishing_queue_v1"))
                Text("Presupuestos: " + managerArrayCount(prefs, "project_budgets_v1") + " · Patrocinios: " + managerArrayCount(prefs, "sponsorship_campaigns_v1"))
                Text("Tareas: $completed de ${tasks.size} completadas")
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { refreshKey++ }, modifier = Modifier.fillMaxWidth()) { Text("Actualizar proyectos") }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Reunión con la Gerente IA", fontWeight = FontWeight.Bold)
                Text("Pídele un diagnóstico, un plan semanal, priorizar proyectos, detectar riesgos o preparar el siguiente ciclo.")
                OutlinedTextField(
                    value = request, onValueChange = { request = it },
                    modifier = Modifier.fillMaxWidth(), minLines = 3,
                    label = { Text("¿Qué debe coordinar?") }
                )
                Button(
                    onClick = {
                        if (request.isBlank()) {
                            status = "Escribe qué necesitas que coordine."
                        } else if (loading) {
                            status = "La Gerente IA ya está trabajando."
                        } else {
                            loading = true
                            status = "Analizando proyectos y preparando prioridades…"
                            scope.launch {
                                val selected = AiEngine.values().firstOrNull {
                                    it.name == (prefs.getString("ai_engine", "AUTO") ?: "AUTO")
                                } ?: AiEngine.AUTO
                                val backend = prefs.getString("gemini_backend_url", "") ?: ""
                                val token = runCatching { BackendTokenStore.getOrMigrate(context, prefs) }.getOrDefault("")
                                val contextSnapshot = managerProjectSummary(context)
                                val result = runCatching {
                                    AiOrchestrator.execute(
                                        selected = selected,
                                        backendUrl = backend,
                                        task = AiTask.CONTENT_PRODUCTION_PLAN,
                                        userInput = request.trim() + "\n\nEntrega: resumen ejecutivo, prioridades P0/P1/P2, tabla de proyectos con estado comprobable, bloqueos, siguiente acción, dependencias, plan de 3 pasos y riesgos. No inventes progreso ni fechas. Respeta presupuesto inicial de 0 MXN y conserva todos los proyectos y archivos.",
                                        conversationContext = contextSnapshot,
                                        accessToken = token
                                    )
                                }
                                result.onSuccess {
                                    plan = it.result.text.take(14_000)
                                    prefs.edit().putString("ai_manager_last_plan_v1", plan).apply()
                                    status = "Plan recibido de ${it.result.engine.label}. Revisa las prioridades y conviértelas en tareas."
                                }.onFailure {
                                    status = "No se pudo consultar el motor IA: ${it.message ?: "error desconocido"}. Tus proyectos siguen intactos."
                                }
                                loading = false
                            }
                        }
                    },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (loading) "Analizando…" else "✨ Analizar y coordinar proyectos") }
                Text(status, color = Color(0xFF7560C8))
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Plan de coordinación", fontWeight = FontWeight.Bold)
                if (plan.isBlank()) {
                    Text("Todavía no hay un plan. Pulsa «Analizar y coordinar proyectos» para generar el primero.")
                } else {
                    Text(plan)
                    OutlinedButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Plan Gerente IA", plan))
                        status = "Plan copiado."
                    }, modifier = Modifier.fillMaxWidth()) { Text("Copiar plan") }
                }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tablero de tareas", fontWeight = FontWeight.Bold)
                Text("Las tareas se guardan en el teléfono y no alteran los archivos de tus proyectos.")
                OutlinedTextField(
                    value = newTask, onValueChange = { newTask = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Nueva tarea") }, singleLine = true
                )
                OutlinedTextField(
                    value = taskProject, onValueChange = { taskProject = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto relacionado (opcional)") }, singleLine = true
                )
                OutlinedTextField(
                    value = taskModule, onValueChange = { taskModule = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Módulo") }, singleLine = true
                )
                OutlinedTextField(
                    value = taskPriority, onValueChange = { taskPriority = it.uppercase().take(2) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Prioridad: P0, P1 o P2") }, singleLine = true
                )
                Button(onClick = {
                    val title = newTask.trim()
                    if (title.isNotEmpty() && tasks.size < 100) {
                        val priority = taskPriority.trim().uppercase().let { if (it in setOf("P0", "P1", "P2")) it else "P1" }
                        tasks.add(ManagerTask(System.currentTimeMillis(), title, false, taskProject.trim(), taskModule.trim().ifBlank { "General" }, priority))
                        writeManagerTasks(context, tasks)
                        newTask = ""
                        taskProject = ""
                    } else if (tasks.size >= 100) status = "Límite de 100 tareas alcanzado."
                }, modifier = Modifier.fillMaxWidth()) { Text("Agregar tarea") }
                if (tasks.isEmpty()) Text("No hay tareas todavía. Agrega una o usa el plan de la Gerente IA.")
                tasks.forEachIndexed { index, task ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(checked = task.done, onCheckedChange = { checked ->
                            tasks[index] = task.copy(done = checked)
                            writeManagerTasks(context, tasks)
                        })
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(task.title, color = if (task.done) Color.Gray else Color.Unspecified, fontWeight = FontWeight.Medium)
                            Text(
                                listOf(task.module, task.project.takeIf { it.isNotBlank() }, task.priority).filterNotNull().joinToString(" · "),
                                color = Color.Gray,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        OutlinedButton(onClick = {
                            tasks.removeAt(index)
                            writeManagerTasks(context, tasks)
                        }) { Text("Quitar") }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Modo local: coordinación básica sin costo, no equivale a un modelo generativo avanzado. Para análisis creativo con Gemini/ChatGPT API, configura el proveedor en Equipo IA; puede haber límites o costos del proveedor.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
    }
}
