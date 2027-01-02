package com.creadoria360.app

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch

private val Ink = Color(0xFF17152B)
private val Purple = Color(0xFF7560C8)
private val SurfaceBg = Color(0xFFF4F1FA)
private const val PREFS_NAME = "creador_ia_360_project"
private const val PROJECTS_KEY = "saved_projects_v1"
private const val PROJECT_SNAPSHOTS_KEY = "project_snapshots_v1"
private const val PROJECT_SNAPSHOT_LIMIT = 10
private const val AI_HISTORY_KEY = "ai_conversation_history_v1"
private const val AI_HISTORY_LIMIT = 8

private data class AiConversationTurn(val question: String, val answer: String, val engine: String, val task: String)

private fun readAiHistory(context: Context): List<AiConversationTurn> {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(AI_HISTORY_KEY, "[]") ?: "[]"
    return runCatching {
        val array = JSONArray(raw)
        buildList { for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            add(AiConversationTurn(item.optString("question"), item.optString("answer"), item.optString("engine"), item.optString("task")))
        } }.takeLast(AI_HISTORY_LIMIT)
    }.getOrDefault(emptyList())
}

private fun writeAiHistory(context: Context, turns: List<AiConversationTurn>) {
    val array = JSONArray()
    turns.takeLast(AI_HISTORY_LIMIT).forEach { turn -> array.put(JSONObject().apply {
        put("question", turn.question); put("answer", turn.answer); put("engine", turn.engine); put("task", turn.task)
    }) }
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(AI_HISTORY_KEY, array.toString()).apply()
}

private data class CreatorProject(
    val name: String,
    val prompt: String,
    val style: String,
    val duration: String,
    val voice: Boolean,
    val script: String
)

private fun readBoundedUtf8(input: java.io.InputStream, maxBytes: Int): String {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var totalBytes = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        totalBytes += count
        require(totalBytes <= maxBytes) { "El archivo supera el límite permitido de 2 MB." }
        output.write(buffer, 0, count)
    }
    return output.toString(Charsets.UTF_8.name())
}

private fun readProjects(context: Context): List<CreatorProject> {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(PROJECTS_KEY, "[]") ?: "[]"
    return try {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(CreatorProject(
                    name = item.optString("name", "Mi proyecto"),
                    prompt = item.optString("prompt"),
                    style = item.optString("style", "Cine realista"),
                    duration = item.optString("duration", "30 segundos"),
                    voice = item.optBoolean("voice", true),
                    script = item.optString("script")
                ))
            }
        }
    } catch (_: Exception) { emptyList() }
}

private fun readProjectSnapshotCount(context: Context): Int {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(PROJECT_SNAPSHOTS_KEY, "[]") ?: "[]"
    return runCatching { JSONArray(raw).length() }.getOrDefault(0)
}

private fun readLatestProjectSnapshot(context: Context): List<CreatorProject>? {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return runCatching {
        val history = JSONArray(prefs.getString(PROJECT_SNAPSHOTS_KEY, "[]") ?: "[]")
        if (history.length() == 0) return null
        val raw = history.getJSONObject(history.length() - 1).optString("projects", "[]")
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val name = item.optString("name").trim()
                if (name.isNotBlank()) add(CreatorProject(
                    name, item.optString("prompt"), item.optString("style", "Cine realista"),
                    item.optString("duration", "30 segundos"), item.optBoolean("voice", true),
                    item.optString("script")
                ))
            }
        }
    }.getOrNull()
}
private fun writeProjects(context: Context, projects: List<CreatorProject>) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val previous = prefs.getString(PROJECTS_KEY, "[]") ?: "[]"
    val backupsEnabled = prefs.getBoolean("local_backups", true)
    if (backupsEnabled && runCatching { JSONArray(previous).length() > 0 }.getOrDefault(false)) {
        runCatching {
            val history = JSONArray(prefs.getString(PROJECT_SNAPSHOTS_KEY, "[]") ?: "[]")
            history.put(JSONObject().apply {
                put("createdAt", System.currentTimeMillis())
                put("projects", previous)
            })
            val trimmed = JSONArray()
            val first = (history.length() - PROJECT_SNAPSHOT_LIMIT).coerceAtLeast(0)
            for (i in first until history.length()) trimmed.put(history.getJSONObject(i))
            prefs.edit().putString(PROJECT_SNAPSHOTS_KEY, trimmed.toString()).apply()
        }
    }
    val array = JSONArray()
    projects.forEach { project ->
        array.put(JSONObject().apply {
            put("name", project.name)
            put("prompt", project.prompt)
            put("style", project.style)
            put("duration", project.duration)
            put("voice", project.voice)
            put("script", project.script)
        })
    }
    prefs.edit().putString(PROJECTS_KEY, array.toString()).apply()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val legacyPrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        runCatching { BackendTokenStore.getOrMigrate(this, legacyPrefs) }
        setContent { VideoCreatorApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoCreatorApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var projectName by remember { mutableStateOf(prefs.getString("draft_name", "Mi aventura") ?: "Mi aventura") }
    var prompt by remember { mutableStateOf(prefs.getString("prompt", "Tres traileros recorriendo las carreteras de México, con comedia, acción y aventuras.") ?: "") }
    var style by remember { mutableStateOf(prefs.getString("style", "Cine realista") ?: "Cine realista") }
    var duration by remember { mutableStateOf(prefs.getString("duration", "30 segundos") ?: "30 segundos") }
    var voice by remember { mutableStateOf(prefs.getBoolean("voice", true)) }
    var script by remember { mutableStateOf(prefs.getString("script", "") ?: "") }
    var status by remember { mutableStateOf(if (script.isBlank()) "Describe tu idea y prepara tu proyecto." else "Borrador anterior recuperado de este dispositivo.") }
    val savedProjects = remember { mutableStateListOf<CreatorProject>().apply { addAll(readProjects(context)) } }
    var projectsMenuExpanded by remember { mutableStateOf(false) }
    var selectedSection by remember { mutableStateOf("Crear") }
    var styleMenuExpanded by remember { mutableStateOf(false) }
    val scriptScope = rememberCoroutineScope()
    var generatingScript by remember { mutableStateOf(false) }

    // Respalda automáticamente el borrador actual en el dispositivo.
    LaunchedEffect(projectName, prompt, style, duration, voice, script) {
        prefs.edit()
            .putString("draft_name", projectName)
            .putString("prompt", prompt)
            .putString("style", style)
            .putString("duration", duration)
            .putBoolean("voice", voice)
            .putString("script", script)
            .apply()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(script.toByteArray(Charsets.UTF_8))
                }
                status = "Guion exportado como archivo de texto."
                Toast.makeText(context, "Guion exportado", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                status = "No se pudo guardar el archivo. Inténtalo otra vez."
            }
        }
    }

    fun saveNamedProject() {
        val cleanName = projectName.trim().ifBlank { "Mi proyecto" }
        val project = CreatorProject(cleanName, prompt, style, duration, voice, script)
        val existingIndex = savedProjects.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
        if (existingIndex >= 0) savedProjects[existingIndex] = project else savedProjects.add(project)
        writeProjects(context, savedProjects)
        status = "Proyecto '$cleanName' guardado. Hay ${savedProjects.size} proyecto(s) guardado(s)."
        Toast.makeText(context, "Proyecto guardado", Toast.LENGTH_SHORT).show()
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Purple, background = SurfaceBg)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("🚀 Creador IA 360", color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Tu centro inteligente de contenido", color = Color(0xFFD8D2F0), fontSize = 12.sp)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink)
                )
            },
            containerColor = SurfaceBg
        ) { padding ->
            Column(
                modifier = Modifier.padding(padding).fillMaxSize()
                    .verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Crear", "Gerente IA", "Video", "Cine IA", "Continuidad", "Guiones", "Storyboard", "Fichas", "Dirección", "Rodaje", "Llamados", "Equipo", "Logística", "Control", "Calidad", "Entregas", "Biblioteca", "Doblaje", "Subtítulos", "Promoción", "Estrenos", "Distribución", "Propiedad intelectual", "Marcas y personajes", "Radar", "Publicar", "Equipo IA", "Kit de medios", "Patrocinios", "Negociación", "Contratos", "Cobros", "Finanzas", "Rentabilidad", "Presupuestos", "Reportes", "Respaldos", "Diagnóstico", "Tareas", "Ajustes").forEach { item ->
                        FilterChip(selected = selectedSection == item, onClick = { selectedSection = item }, label = { Text(item) })
                    }
                }
                if (selectedSection == "Crear") {
                Card(colors = CardDefaults.cardColors(containerColor = Ink), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("CREA CON INTELIGENCIA ARTIFICIAL", color = Color(0xFFC9B8FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("Convierte una idea en una historia", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Text("Prepara guion, escenas y diálogos para producir tu video.", color = Color(0xFFE2DDF0))
                    }
                }

                Text("Mis proyectos", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                ExposedDropdownMenuBox(expanded = projectsMenuExpanded, onExpandedChange = { projectsMenuExpanded = !projectsMenuExpanded }) {
                    OutlinedTextField(
                        value = if (savedProjects.isEmpty()) "No hay proyectos guardados" else "Abrir un proyecto guardado (${savedProjects.size})",
                        onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(),
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(projectsMenuExpanded) },
                        shape = RoundedCornerShape(14.dp)
                    )
                    ExposedDropdownMenu(expanded = projectsMenuExpanded, onDismissRequest = { projectsMenuExpanded = false }) {
                        savedProjects.forEach { project ->
                            DropdownMenuItem(
                                text = { Column { Text(project.name, fontWeight = FontWeight.SemiBold); Text("${project.duration} · ${project.style}", fontSize = 11.sp, color = Color.Gray) } },
                                onClick = {
                                    projectName = project.name
                                    prompt = project.prompt
                                    style = project.style
                                    duration = project.duration
                                    voice = project.voice
                                    script = project.script
                                    status = "Proyecto '${project.name}' abierto."
                                    projectsMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = projectName, onValueChange = { projectName = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Nombre del proyecto") }, shape = RoundedCornerShape(14.dp)
                )

                Text("¿Qué video quieres crear?", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                OutlinedTextField(
                    value = prompt, onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(), minLines = 4,
                    label = { Text("Describe tu historia") },
                    placeholder = { Text("Ej. Tres amigos viven una aventura...") },
                    shape = RoundedCornerShape(16.dp)
                )
                Text("Estilo visual", fontWeight = FontWeight.Bold, color = Ink)
                ExposedDropdownMenuBox(expanded = styleMenuExpanded, onExpandedChange = { styleMenuExpanded = !styleMenuExpanded }) {
                    OutlinedTextField(
                        value = style, onValueChange = {}, readOnly = true,
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(styleMenuExpanded) },
                        shape = RoundedCornerShape(14.dp)
                    )
                    ExposedDropdownMenu(expanded = styleMenuExpanded, onDismissRequest = { styleMenuExpanded = false }) {
                        listOf("Cine realista", "Animación 3D", "Dibujos animados", "Telenovela", "Acción cinematográfica").forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { style = it; styleMenuExpanded = false })
                        }
                    }
                }
                Text("Duración objetivo", fontWeight = FontWeight.Bold, color = Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("15 segundos", "30 segundos", "60 segundos").forEach { item ->
                        FilterChip(selected = duration == item, onClick = { duration = item }, label = { Text(item.replace(" segundos", " s")) })
                    }
                }
                Card(shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("Diálogos y voces automáticas", fontWeight = FontWeight.SemiBold)
                            Text("Español mexicano (la síntesis de voz aún requiere un proveedor)", fontSize = 12.sp, color = Color.Gray)
                        }
                        Switch(checked = voice, onCheckedChange = { voice = it })
                    }
                }
                Button(
                    onClick = {
                        if (prompt.isBlank()) {
                            status = "Describe primero la historia que quieres crear."
                        } else {
                            generatingScript = true
                            status = "Creando escenas y diálogos diferentes…"
                            scriptScope.launch {
                                val selectedEngine = AiEngine.values().firstOrNull {
                                    it.name == (prefs.getString("ai_engine", "AUTO") ?: "AUTO")
                                } ?: AiEngine.AUTO
                                val backendUrl = prefs.getString("gemini_backend_url", "") ?: ""
                                val token = runCatching {
                                    BackendTokenStore.getOrMigrate(context, prefs)
                                }.getOrDefault("")
                                val productionContext = CineProductionContext.read(context, projectName)
                                val characterProfiles = CineProductionContext.readCharacterProfiles(context, projectName)
                                val remote = if (backendUrl.isNotBlank() && selectedEngine != AiEngine.LOCAL) {
                                    runCatching {
                                        AiOrchestrator.execute(
                                            selected = selectedEngine,
                                            backendUrl = backendUrl,
                                            task = AiTask.SCRIPT,
                                            userInput = "Escribe un guion original para el proyecto '$projectName'. Idea: $prompt. Estilo: $style. Duración: $duration. Crea cuatro escenas con acciones y diálogos completos, distintos entre sí y específicos de la situación. Cada personaje debe tener voz propia. Evita repetir frases o usar diálogos genéricos. Español mexicano.\n\n$productionContext\n\nREGLA OBLIGATORIA: respeta nombres, rasgos, relaciones, reglas del universo y hechos de continuidad. Si falta información, marca POR DEFINIR; no contradigas el canon.",
                                            accessToken = token
                                        )
                                    }.getOrNull()?.takeIf {
                                        it.result.engine != AiEngine.LOCAL && !it.result.usedFallback
                                    }
                                } else null
                                script = remote?.result?.text?.take(12_000) ?: LocalScriptGenerator.generate(
                                    title = projectName,
                                    idea = prompt,
                                    style = style,
                                    duration = duration,
                                    voice = voice,
                                    productionContext = productionContext,
                                    characterProfiles = characterProfiles
                                )
                                status = if (remote != null) {
                                    "Guion generado con ${remote.result.engine.label}. Revisa y guarda tu proyecto."
                                } else if (characterProfiles.isNotEmpty()) {
                                    "Borrador local creado con el reparto y los rasgos guardados de este proyecto. Revisa manualmente la Biblia narrativa y guarda tu proyecto."
                                } else {
                                    "Borrador local creado. Revisa manualmente la referencia de continuidad; para aplicarla automáticamente, configura un motor IA remoto en Equipo IA. Guarda tu proyecto."
                                }
                                generatingScript = false
                            }
                        }
                    },
                    enabled = !generatingScript,
                    modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)
                ) { Text(if (generatingScript) "Creando guion…" else "✨ Preparar guion y escenas", fontSize = 16.sp) }

                OutlinedButton(onClick = { saveNamedProject() }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) {
                    Text("💾 Guardar proyecto")
                }

                Text(status, color = Purple, fontWeight = FontWeight.SemiBold)
                if (script.isNotBlank()) {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Tu guion", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(script, fontSize = 13.sp, lineHeight = 19.sp)
                            OutlinedButton(onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "Guion - $projectName")
                                    putExtra(Intent.EXTRA_TEXT, script)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Compartir guion"))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Compartir guion") }
                            OutlinedButton(
                                onClick = { exportLauncher.launch("${projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")}.txt") },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Exportar guion como .txt") }
                            Text("Los proyectos se guardan localmente. El módulo Video permite exportar un primer borrador MP4; los clips IA y las voces reales siguen en desarrollo.", color = Color(0xFF8A4B00), fontSize = 12.sp)
                        }
                    }
                }
                Text("Creador IA 360 · Exportación MP4 inicial en desarrollo", color = Color.Gray, fontSize = 11.sp)
                } else {
                    when (selectedSection) {
                        "Video" -> VideoExportScreen(context)
                        "Cine IA" -> CineStudioScreen()
                        "Continuidad" -> ProductionContinuityCenterScreen(context)
                    "Guiones" -> ScriptSceneCenterScreen(context)
                        "Storyboard" -> StoryboardPlanningScreen(context)
                        "Fichas" -> ProductionSceneDossierScreen(context)
                        "Dirección" -> ProductionDirectionScreen(context)
                        "Rodaje" -> ProductionShootingPlannerScreen(context)
                        "Llamados" -> ProductionCallSheetScreen(context)
                        "Equipo" -> ProductionTeamCoordinationScreen(context)
                        "Logística" -> ProductionLogisticsScreen(context)
                        "Control" -> ProductionControlDashboardScreen(context) { selectedSection = it }
                        "Calidad" -> ProductionQualityReviewScreen(context)
                        "Entregas" -> ProductionDeliveryCenterScreen(context)
                        "Biblioteca" -> ProductionAssetLibraryScreen(context)
                        "Doblaje" -> ProductionDubbingStudioScreen(context)
                        "Subtítulos" -> ProductionSubtitleLocalizationScreen(context)
                        "Promoción" -> ProductionPromoCampaignScreen(context)
                        "Estrenos" -> ProductionReleaseLaunchScreen(context)
                        "Distribución" -> ProductionDistributionRightsScreen(context)
                        "Propiedad intelectual" -> ProductionIntellectualPropertyScreen(context)
                        "Marcas y personajes" -> ProductionBrandCharacterProtectionScreen(context)
                        "Radar" -> RadarScreen()
                        "Publicar" -> PublishScreen(context)
                        "Gerente IA" -> AiProjectManagerScreen(context)
                        "Equipo IA" -> AiTeamScreen(context)
                        "Kit de medios" -> CreatorMediaKitScreen(context)
                        "Patrocinios" -> SponsorshipCampaignsScreen(context)
                        "Negociación" -> BrandNegotiationAssistantScreen(context)
                        "Contratos" -> BrandAgreementsScreen(context)
                        "Cobros" -> BrandBillingScreen(context)
                        "Finanzas" -> FinancialAnalysisScreen(context)
                        "Rentabilidad" -> ProjectProfitabilityScreen(context)
                        "Presupuestos" -> ProjectBudgetPlanningScreen(context)
                        "Reportes" -> ReportCenterScreen(context)
                        "Respaldos" -> BackupCenterScreen(context)
                        "Diagnóstico" -> DiagnosticsCenterScreen(context)
                        "Tareas" -> ProductionTaskCenterScreen(context)
                        "Ajustes" -> SettingsScreen(context, savedProjects)
                    }
                }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CineStudioScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var title by remember { mutableStateOf(prefs.getString("cine_title", "Mi nueva producción") ?: "Mi nueva producción") }
    var format by remember { mutableStateOf(prefs.getString("cine_format", "Miniserie") ?: "Miniserie") }
    var genre by remember { mutableStateOf(prefs.getString("cine_genre", "Comedia y aventura") ?: "Comedia y aventura") }
    var episodes by remember { mutableStateOf(prefs.getString("cine_episodes", "6 episodios") ?: "6 episodios") }
    var premise by remember { mutableStateOf(prefs.getString("cine_premise", "Tres amigos se embarcan en una aventura inesperada por México.") ?: "") }
    var characters by remember { mutableStateOf(prefs.getString("cine_characters", "Personajes originales con apariencia, voz y personalidad constantes.") ?: "") }
    var masterBible by remember { mutableStateOf(prefs.getString("cine_master_bible_v1", "") ?: "") }
    var continuityNotes by remember { mutableStateOf(prefs.getString("cine_continuity_notes_v1", "") ?: "") }
    var episodeFocus by remember { mutableStateOf(prefs.getString("cine_episode_focus_v1", "") ?: "") }
    var productionPlan by remember { mutableStateOf(prefs.getString("cine_shooting_plan_v1", "") ?: "") }
    var shootingCalendar by remember { mutableStateOf(prefs.getString("cine_shooting_calendar_v1", "") ?: "") }
    var budgetLimit by remember { mutableStateOf(prefs.getString("cine_budget_limit_v1", "0") ?: "0") }
    var expenseLog by remember { mutableStateOf(prefs.getString("cine_expense_log_v1", "") ?: "") }
    var sceneBudgetEstimate by remember { mutableStateOf(prefs.getString("cine_scene_budget_estimate_v1", "") ?: "") }
    var castingPlan by remember { mutableStateOf(prefs.getString("cine_casting_plan_v1", "") ?: "") }
    var directorLog by remember { mutableStateOf(prefs.getString("cine_director_log_v1", "") ?: "") }
    var postProductionPlan by remember { mutableStateOf(prefs.getString("cine_postproduction_plan_v1", "") ?: "") }
    var soundDesignPlan by remember { mutableStateOf(prefs.getString("cine_sound_design_plan_v1", "") ?: "") }
    var voiceDubbingPlan by remember { mutableStateOf(prefs.getString("cine_voice_dubbing_plan_v1", "") ?: "") }
    var musicScorePlan by remember { mutableStateOf(prefs.getString("cine_music_score_plan_v1", "") ?: "") }
    var trailerPromoPlan by remember { mutableStateOf(prefs.getString("cine_trailer_promo_plan_v1", "") ?: "") }
    var posterArtPlan by remember { mutableStateOf(prefs.getString("cine_poster_art_plan_v1", "") ?: "") }
    var socialBrandKit by remember { mutableStateOf(prefs.getString("cine_social_brand_kit_v1", "") ?: "") }
    var resourcePlan by remember { mutableStateOf(prefs.getString("cine_resource_plan_v1", "") ?: "") }
    var freeAlternatives by remember { mutableStateOf(prefs.getString("cine_free_alternatives_v1", "Priorizar locaciones públicas permitidas, luz natural, equipo prestado, herramientas gratuitas y talento voluntario con acuerdos claros.") ?: "") }
    var result by remember { mutableStateOf(prefs.getString("cine_outline", "") ?: "") }
    val artifacts = remember {
        mutableStateMapOf<String, String>().apply {
            runCatching {
                val stored = JSONObject(prefs.getString("cine_artifacts_v1", "{}") ?: "{}")
                val keys = stored.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, stored.optString(key))
                }
            }
            if (isEmpty() && result.isNotBlank()) put("SERIES", result)
        }
    }
    var ideas by remember { mutableStateOf(prefs.getString("cine_ideas", "") ?: "") }
    val productionStages = listOf(
        "Desarrollo de la idea y sinopsis",
        "Biblia maestra y reglas del universo",
        "Diseño de personajes",
        "Escaleta de episodios o estructura por actos",
        "Guion y diálogos",
        "Desglose técnico de escenas",
        "Storyboard y referencias visuales",
        "Prompts de imagen y video",
        "Plan de producción y rodaje",
        "Revisión de continuidad y versión final"
    )
    val completedStages = remember {
        mutableStateMapOf<String, Boolean>().apply {
            runCatching {
                val saved = JSONObject(prefs.getString("cine_stage_progress_v1", "{}") ?: "{}")
                productionStages.forEach { stage -> put(stage, saved.optBoolean(stage, false)) }
            }.onFailure { productionStages.forEach { stage -> put(stage, false) } }
        }
    }
    val completedStageCount = completedStages.values.count { it }
    val stageProgress = completedStageCount.toFloat() / productionStages.size.toFloat()
    var aiTask by remember { mutableStateOf(AiTask.SERIES) }
    var aiTaskMenu by remember { mutableStateOf(false) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiStatus by remember { mutableStateOf("La IA remota requiere configurar el backend en Equipo IA. El modo local ofrece una guía básica.") }
    val aiScope = rememberCoroutineScope()
    val aiEngine = AiEngine.values().firstOrNull { it.name == (prefs.getString("ai_engine", "AUTO") ?: "AUTO") } ?: AiEngine.AUTO
    val aiBackendUrl = prefs.getString("gemini_backend_url", "") ?: ""
    val aiBackendToken = remember { runCatching { BackendTokenStore.getOrMigrate(context, prefs) }.getOrDefault(prefs.getString("gemini_backend_token", "") ?: "") }
    var productionBackupStatus by remember { mutableStateOf("Exporta una copia JSON para conservar la producción completa fuera del teléfono.") }
    fun persist() {
        prefs.edit().putString("cine_title", title).putString("cine_format", format)
            .putString("cine_genre", genre).putString("cine_episodes", episodes)
            .putString("cine_premise", premise).putString("cine_characters", characters)
            .putString("cine_master_bible_v1", masterBible)
            .putString("cine_continuity_notes_v1", continuityNotes)
            .putString("cine_episode_focus_v1", episodeFocus)
            .putString("cine_shooting_plan_v1", productionPlan).putString("cine_shooting_calendar_v1", shootingCalendar)
            .putString("cine_budget_limit_v1", budgetLimit).putString("cine_expense_log_v1", expenseLog)
            .putString("cine_scene_budget_estimate_v1", sceneBudgetEstimate)
            .putString("cine_casting_plan_v1", castingPlan)
            .putString("cine_director_log_v1", directorLog)
            .putString("cine_postproduction_plan_v1", postProductionPlan)
            .putString("cine_sound_design_plan_v1", soundDesignPlan)
            .putString("cine_voice_dubbing_plan_v1", voiceDubbingPlan)
            .putString("cine_music_score_plan_v1", musicScorePlan)
            .putString("cine_trailer_promo_plan_v1", trailerPromoPlan)
            .putString("cine_poster_art_plan_v1", posterArtPlan)
            .putString("cine_social_brand_kit_v1", socialBrandKit)
            .putString("cine_resource_plan_v1", resourcePlan).putString("cine_free_alternatives_v1", freeAlternatives)
            .putString("cine_outline", result)
            .putString("cine_artifacts_v1", JSONObject().apply {
                artifacts.forEach { (key, value) -> put(key, value) }
            }.toString())
            .putString("cine_ideas", ideas).apply()
    }
    val exportProductionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val backup = JSONObject().apply {
                    put("format", "creador-ia-360-cine-production")
                    put("schemaVersion", 1)
                    put("title", title); put("formatType", format); put("genre", genre)
                    put("episodes", episodes); put("premise", premise); put("characters", characters)
                    put("masterBible", masterBible); put("continuityNotes", continuityNotes)
                    put("episodeFocus", episodeFocus); put("productionPlan", productionPlan); put("shootingCalendar", shootingCalendar)
                    put("budgetLimit", budgetLimit); put("expenseLog", expenseLog); put("sceneBudgetEstimate", sceneBudgetEstimate)
                    put("resourcePlan", resourcePlan); put("freeAlternatives", freeAlternatives); put("castingPlan", castingPlan); put("directorLog", directorLog); put("postProductionPlan", postProductionPlan); put("soundDesignPlan", soundDesignPlan); put("voiceDubbingPlan", voiceDubbingPlan); put("musicScorePlan", musicScorePlan); put("trailerPromoPlan", trailerPromoPlan); put("posterArtPlan", posterArtPlan); put("socialBrandKit", socialBrandKit)
                    put("outline", result); put("ideas", ideas)
                    put("artifacts", JSONObject().apply { artifacts.forEach { (key, value) -> put(key, value) } })
                    put("stageProgress", JSONObject().apply { productionStages.forEach { put(it, completedStages[it] == true) } })
                }
                context.contentResolver.openOutputStream(uri)?.use { it.write(backup.toString(2).toByteArray(Charsets.UTF_8)) }
                    ?: error("No se pudo abrir el archivo de destino.")
                productionBackupStatus = "Copia de la producción exportada correctamente."
            }.onFailure { productionBackupStatus = "No se pudo exportar: ${it.message ?: "error de archivo"}" }
        }
    }
    val importProductionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 2 * 1024 * 1024) { "La copia supera el límite de 2 MB." }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray().toString(Charsets.UTF_8)
                } ?: error("No se pudo leer el archivo.")
                val backup = JSONObject(raw)
                require(backup.optString("format") == "creador-ia-360-cine-production") { "El archivo no es una copia de Cine IA Studio." }
                require(backup.optInt("schemaVersion") == 1) { "Versión de copia no compatible." }

                // Validate the complete document before changing any visible or persisted project data.
                val stringKeys = listOf(
                    "title", "formatType", "genre", "episodes", "premise", "characters",
                    "masterBible", "continuityNotes", "episodeFocus", "productionPlan",
                    "shootingCalendar", "budgetLimit", "expenseLog", "sceneBudgetEstimate",
                    "resourcePlan", "freeAlternatives", "castingPlan", "directorLog",
                    "postProductionPlan", "soundDesignPlan", "voiceDubbingPlan", "musicScorePlan",
                    "trailerPromoPlan", "posterArtPlan", "socialBrandKit", "outline", "ideas"
                )
                stringKeys.forEach { key ->
                    if (backup.has(key)) require(backup.isNull(key) || backup.opt(key) is String) {
                        "El campo '$key' tiene un formato inválido."
                    }
                }
                val restoredStrings = stringKeys.associateWith { key ->
                    if (backup.has(key) && !backup.isNull(key)) backup.getString(key) else ""
                }
                val savedArtifacts = backup.optJSONObject("artifacts")
                    ?: error("La copia no contiene una biblioteca de materiales válida.")
                require(savedArtifacts.length() <= 500) { "La copia contiene demasiados materiales." }
                val restoredArtifacts = linkedMapOf<String, String>()
                val artifactKeys = savedArtifacts.keys()
                while (artifactKeys.hasNext()) {
                    val key = artifactKeys.next()
                    require(key.isNotBlank() && key.length <= 120) { "Hay un nombre de material inválido." }
                    val value = savedArtifacts.opt(key)
                    require(value is String) { "El material '$key' no contiene texto válido." }
                    restoredArtifacts[key] = value
                }
                val savedStages = backup.optJSONObject("stageProgress")
                    ?: error("La copia no contiene el progreso de producción.")
                val restoredStages = productionStages.associateWith { stage ->
                    if (!savedStages.has(stage)) false
                    else {
                        val value = savedStages.opt(stage)
                        require(value is Boolean) { "El progreso de '$stage' tiene un formato inválido." }
                        value
                    }
                }

                title = restoredStrings.getValue("title").ifBlank { "Mi producción" }
                format = restoredStrings.getValue("formatType").ifBlank { "Miniserie" }
                genre = restoredStrings.getValue("genre")
                episodes = restoredStrings.getValue("episodes")
                premise = restoredStrings.getValue("premise")
                characters = restoredStrings.getValue("characters")
                masterBible = restoredStrings.getValue("masterBible")
                continuityNotes = restoredStrings.getValue("continuityNotes")
                episodeFocus = restoredStrings.getValue("episodeFocus")
                productionPlan = restoredStrings.getValue("productionPlan")
                shootingCalendar = restoredStrings.getValue("shootingCalendar")
                budgetLimit = restoredStrings.getValue("budgetLimit").ifBlank { "0" }
                expenseLog = restoredStrings.getValue("expenseLog")
                sceneBudgetEstimate = restoredStrings.getValue("sceneBudgetEstimate")
                castingPlan = restoredStrings.getValue("castingPlan")
                directorLog = restoredStrings.getValue("directorLog")
                postProductionPlan = restoredStrings.getValue("postProductionPlan")
                soundDesignPlan = restoredStrings.getValue("soundDesignPlan")
                voiceDubbingPlan = restoredStrings.getValue("voiceDubbingPlan")
                musicScorePlan = restoredStrings.getValue("musicScorePlan")
                trailerPromoPlan = restoredStrings.getValue("trailerPromoPlan")
                posterArtPlan = restoredStrings.getValue("posterArtPlan")
                socialBrandKit = restoredStrings.getValue("socialBrandKit")
                resourcePlan = restoredStrings.getValue("resourcePlan")
                freeAlternatives = restoredStrings.getValue("freeAlternatives")
                result = restoredStrings.getValue("outline")
                ideas = restoredStrings.getValue("ideas")
                artifacts.clear()
                artifacts.putAll(restoredArtifacts)
                productionStages.forEach { completedStages[it] = restoredStages[it] == true }
                persist()
                prefs.edit().putString("cine_stage_progress_v1", JSONObject().apply {
                    productionStages.forEach { put(it, completedStages[it] == true) }
                }.toString()).apply()
                productionBackupStatus = "Producción restaurada. Revisa el contenido y continúa trabajando."
            }.onFailure { productionBackupStatus = "No se pudo restaurar: ${it.message ?: "archivo no válido"}" }
        }
    }
    var productionLibraryRaw by remember { mutableStateOf(prefs.getString("cine_productions_library_v1", "[]") ?: "[]") }
    var productionLibraryExpanded by remember { mutableStateOf(false) }
    var libraryStatus by remember { mutableStateOf("Guarda cada película o miniserie por separado en la biblioteca local.") }
    fun currentProductionSnapshot(): JSONObject = JSONObject().apply {
        put("title", title); put("formatType", format); put("genre", genre); put("episodes", episodes)
        put("premise", premise); put("characters", characters); put("masterBible", masterBible)
        put("continuityNotes", continuityNotes); put("episodeFocus", episodeFocus)
        put("productionPlan", productionPlan); put("shootingCalendar", shootingCalendar); put("budgetLimit", budgetLimit); put("expenseLog", expenseLog); put("sceneBudgetEstimate", sceneBudgetEstimate)
        put("resourcePlan", resourcePlan); put("freeAlternatives", freeAlternatives); put("castingPlan", castingPlan); put("directorLog", directorLog); put("postProductionPlan", postProductionPlan); put("soundDesignPlan", soundDesignPlan)
        put("voiceDubbingPlan", voiceDubbingPlan); put("musicScorePlan", musicScorePlan); put("trailerPromoPlan", trailerPromoPlan); put("posterArtPlan", posterArtPlan); put("socialBrandKit", socialBrandKit)
        put("outline", result); put("ideas", ideas)
        put("artifacts", JSONObject().apply { artifacts.forEach { (key, value) -> put(key, value) } })
        put("stageProgress", JSONObject().apply { productionStages.forEach { put(it, completedStages[it] == true) } })
    }
    fun saveProductionToLibrary() {
        val cleanTitle = title.trim().ifBlank { "Producción sin título" }
        val entries = runCatching { JSONArray(productionLibraryRaw) }.getOrElse {
            libraryStatus = "La biblioteca no se pudo validar. No se guardó nada para proteger tus producciones; exporta o recupera un respaldo JSON antes de continuar."
            return
        }
        for (index in 0 until entries.length()) {
            val item = entries.optJSONObject(index)
            if (item == null || item.optString("title").isBlank() || item.optJSONObject("data") == null) {
                libraryStatus = "La biblioteca contiene una entrada incompleta. No se modificó ningún dato; revisa o recupera un respaldo JSON."
                return
            }
        }
        val snapshot = currentProductionSnapshot().put("title", cleanTitle)
        val updated = JSONArray()
        var replaced = false
        for (index in 0 until entries.length()) {
            val item = entries.getJSONObject(index)
            if (!replaced && item.optString("title").equals(cleanTitle, ignoreCase = true)) {
                updated.put(JSONObject().put("title", cleanTitle).put("savedAt", System.currentTimeMillis()).put("data", snapshot))
                replaced = true
            } else {
                // Keep every other entry, including same-title duplicates, intact.
                updated.put(item)
            }
        }
        if (!replaced) updated.put(JSONObject().put("title", cleanTitle).put("savedAt", System.currentTimeMillis()).put("data", snapshot))
        val serialized = updated.toString()
        if (!prefs.edit().putString("cine_productions_library_v1", serialized).commit()) {
            libraryStatus = "No se pudo guardar la biblioteca en el dispositivo. El contenido anterior se conserva."
            return
        }
        productionLibraryRaw = serialized
        libraryStatus = "«$cleanTitle» guardada en la biblioteca. ${updated.length()} producción(es) independientes."
    }
    fun openProductionFromLibrary(entry: JSONObject) {
        val data = entry.optJSONObject("data") ?: return
        title = data.optString("title", entry.optString("title", "Mi producción"))
        format = data.optString("formatType", "Miniserie"); genre = data.optString("genre", "Comedia y aventura")
        episodes = data.optString("episodes", "6 episodios"); premise = data.optString("premise", "")
        characters = data.optString("characters", ""); masterBible = data.optString("masterBible", "")
        continuityNotes = data.optString("continuityNotes", ""); episodeFocus = data.optString("episodeFocus", "")
        productionPlan = data.optString("productionPlan", ""); shootingCalendar = data.optString("shootingCalendar", "")
        budgetLimit = data.optString("budgetLimit", "0"); expenseLog = data.optString("expenseLog", "")
        sceneBudgetEstimate = data.optString("sceneBudgetEstimate", "")
        castingPlan = data.optString("castingPlan", "")
        directorLog = data.optString("directorLog", "")
        postProductionPlan = data.optString("postProductionPlan", "")
        soundDesignPlan = data.optString("soundDesignPlan", "")
        voiceDubbingPlan = data.optString("voiceDubbingPlan", "")
        musicScorePlan = data.optString("musicScorePlan", "")
        trailerPromoPlan = data.optString("trailerPromoPlan", "")
        posterArtPlan = data.optString("posterArtPlan", "")
        socialBrandKit = data.optString("socialBrandKit", "")
        resourcePlan = data.optString("resourcePlan", ""); freeAlternatives = data.optString("freeAlternatives", "")
        result = data.optString("outline", "")
        ideas = data.optString("ideas", "")
        artifacts.clear()
        val savedArtifacts = data.optJSONObject("artifacts") ?: JSONObject()
        val artifactKeys = savedArtifacts.keys()
        while (artifactKeys.hasNext()) { val key = artifactKeys.next(); artifacts[key] = savedArtifacts.optString(key) }
        val savedStages = data.optJSONObject("stageProgress") ?: JSONObject()
        productionStages.forEach { completedStages[it] = savedStages.optBoolean(it, false) }
        persist()
        prefs.edit().putString("cine_stage_progress_v1", JSONObject().apply {
            productionStages.forEach { put(it, completedStages[it] == true) }
        }.toString()).apply()
        libraryStatus = "Producción «$title» abierta. Los cambios no alteran las demás copias guardadas hasta que pulses Guardar."
    }
    fun buildProductionDossier(): String {
        val materials = artifacts.entries.toList().sortedBy { it.key }.joinToString("\n\n") { (key, value) ->
            "===== ${key.replace("_", " ")} =====\n$value"
        }.ifBlank { "Todavía no hay materiales generados en la biblioteca." }
        return listOf(
            "DOSSIER DE PRODUCCIÓN — CREADOR IA 360",
            "TÍTULO: $title",
            "FORMATO: $format",
            "GÉNERO: $genre",
            "EXTENSIÓN: $episodes",
            "",
            "SINOPSIS / IDEA",
            premise,
            "",
            "PERSONAJES Y CONTINUIDAD",
            characters,
            "",
            "BIBLIA MAESTRA / CANON",
            masterBible,
            "",
            "REGISTRO DE CONTINUIDAD",
            continuityNotes,
            "",
            "EPISODIO O SECUENCIA ACTUAL",
            episodeFocus,
            "",
            "PLAN DE RODAJE",
            productionPlan,
            "",
            "CALENDARIO DE RODAJE POR JORNADAS",
            shootingCalendar,
            "",
            "PRESUPUESTO MÁXIMO (MXN)", budgetLimit,
            "REGISTRO DE GASTOS (MXN)", expenseLog,
            "ESTIMACIÓN DE COSTOS POR ESCENA", sceneBudgetEstimate,
            "PLAN DE CASTING Y PERSONAJES", castingPlan,
            "REGISTRO DE DIRECCIÓN, TOMAS E INCIDENCIAS", directorLog,
            "PLAN DE POSTPRODUCCIÓN Y MONTAJE", postProductionPlan,
            "DISEÑO DE SONIDO Y EFECTOS VISUALES", soundDesignPlan,
            "ESTUDIO DE VOCES Y DOBLAJE IA", voiceDubbingPlan,
            "ESTUDIO DE MÚSICA CINEMATOGRÁFICA", musicScorePlan,
            "ESTUDIO DE TRÁILERES Y PROMOCIÓN", trailerPromoPlan,
            "ESTUDIO DE CARTELES, PORTADAS Y ARTE PROMOCIONAL", posterArtPlan,
            "IDENTIDAD VISUAL, MARCA Y MINIATURAS PARA REDES", socialBrandKit,
            "RECURSOS Y MATERIALES", resourcePlan,
            "ALTERNATIVAS GRATUITAS", freeAlternatives,
            "",
            "ESQUEMA PRINCIPAL",
            result,
            "",
            "BIBLIOTECA DE MATERIALES",
            materials,
            "",
            "LABORATORIO DE IDEAS",
            ideas
        ).joinToString("\n")
    }
    ModuleHeader("🎬 Cine IA Studio", "Crea películas, miniseries y universos de historias. Conserva personajes y continuidad entre episodios.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Biblioteca de producciones independientes", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Guarda varias películas y miniseries sin mezclar sus personajes, biblias, materiales ni planes de rodaje. Guardar actualiza la copia con el mismo título; los demás títulos se conservan.", fontSize = 12.sp, color = Color.Gray)
            val parsedLibrary = remember(productionLibraryRaw) {
                runCatching {
                    val array = JSONArray(productionLibraryRaw)
                    buildList {
                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index) ?: error("Entrada de biblioteca inválida")
                            require(item.optString("title").isNotBlank() && item.optJSONObject("data") != null) {
                                "La entrada no contiene título y datos de producción válidos"
                            }
                            add(JSONObject(item.toString()))
                        }
                    }
                }
            }
            val libraryReadError = parsedLibrary.isFailure
            val libraryEntries = parsedLibrary.getOrDefault(emptyList())
            Button(onClick = { saveProductionToLibrary() }, modifier = Modifier.fillMaxWidth()) {
                Text("💾 Guardar esta producción en la biblioteca")
            }
            ExposedDropdownMenuBox(
                expanded = productionLibraryExpanded && !libraryReadError,
                onExpandedChange = { if (!libraryReadError) productionLibraryExpanded = !productionLibraryExpanded }
            ) {
                OutlinedTextField(
                    value = when {
                        libraryReadError -> "Biblioteca no legible: recupera un respaldo JSON"
                        libraryEntries.isEmpty() -> "Todavía no hay producciones guardadas"
                        else -> "Abrir producción guardada (${libraryEntries.size})"
                    },
                    onValueChange = {}, readOnly = true, enabled = !libraryReadError,
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(productionLibraryExpanded && !libraryReadError) }
                )
                ExposedDropdownMenu(expanded = productionLibraryExpanded && !libraryReadError, onDismissRequest = { productionLibraryExpanded = false }) {
                    libraryEntries.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(entry.optString("title", "Producción sin título")) },
                            onClick = { openProductionFromLibrary(entry); productionLibraryExpanded = false }
                        )
                    }
                }
            }
            if (libraryReadError) {
                Text(
                    "La biblioteca contiene datos dañados o incompletos. No se abrirá ni se sobrescribirá automáticamente; recupera un respaldo JSON válido.",
                    fontSize = 12.sp, color = Color(0xFFB45309)
                )
            }
            Text(libraryStatus, fontSize = 12.sp, color = Purple)
            Text("La biblioteca se guarda en este dispositivo. Usa también el respaldo JSON para copiarla fuera del teléfono.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ruta de producción", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Marca cada etapa cuando esté terminada. El avance se guarda en este dispositivo.", fontSize = 12.sp, color = Color.Gray)
            Text("$completedStageCount de ${productionStages.size} etapas completadas", fontWeight = FontWeight.SemiBold, color = Purple)
            LinearProgressIndicator(progress = stageProgress, modifier = Modifier.fillMaxWidth())
            productionStages.forEach { stage ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                    Checkbox(
                        checked = completedStages[stage] == true,
                        onCheckedChange = { checked ->
                            completedStages[stage] = checked
                            prefs.edit().putString("cine_stage_progress_v1", JSONObject().apply {
                                productionStages.forEach { item -> put(item, completedStages[item] == true) }
                            }.toString()).apply()
                        }
                    )
                    Text(stage, modifier = Modifier.padding(top = 12.dp), fontSize = 13.sp)
                }
            }
            OutlinedButton(onClick = {
                productionStages.forEach { completedStages[it] = false }
                prefs.edit().putString("cine_stage_progress_v1", JSONObject().apply {
                    productionStages.forEach { put(it, false) }
                }.toString()).apply()
            }, modifier = Modifier.fillMaxWidth()) { Text("Reiniciar seguimiento de etapas") }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Nueva producción", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(title, { title = it; persist() }, modifier = Modifier.fillMaxWidth(), label = { Text("Título de la producción") }, singleLine = true)
            Text("Formato", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Miniserie", "Película").forEach { option ->
                    FilterChip(selected = format == option, onClick = { format = option; persist() }, label = { Text(option) })
                }
            }
            Text("Género", fontWeight = FontWeight.SemiBold)
            var genreExpanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = genreExpanded, onExpandedChange = { genreExpanded = !genreExpanded }) {
                OutlinedTextField(genre, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Estilo de historia") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(genreExpanded) })
                ExposedDropdownMenu(expanded = genreExpanded, onDismissRequest = { genreExpanded = false }) {
                    listOf("Comedia y aventura", "Acción y drama", "Suspenso y misterio", "Romance", "Ciencia ficción", "Familiar", "Documental").forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = { genre = option; genreExpanded = false; persist() })
                    }
                }
            }
            if (format == "Miniserie") {
                Text("Extensión", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("3 episodios", "6 episodios", "8 episodios", "10 episodios").forEach { option ->
                        FilterChip(selected = episodes == option, onClick = { episodes = option; persist() }, label = { Text(option) })
                    }
                }
            }
            OutlinedTextField(premise, { premise = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Idea o sinopsis") }, placeholder = { Text("Describe la historia que quieres contar") })
            OutlinedTextField(characters, { characters = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Personajes y continuidad") }, placeholder = { Text("Nombres, aspecto, voces, relaciones y rasgos") })
            Text("Biblia maestra de la producción", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            OutlinedTextField(masterBible, { masterBible = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Canon: mundo, reglas y decisiones inamovibles") }, placeholder = { Text("Época, lugares, reglas del universo, tono, historia previa y hechos que no deben cambiar") })
            OutlinedTextField(continuityNotes, { continuityNotes = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Registro de continuidad") }, placeholder = { Text("Qué ocurrió, estado de cada personaje, objetos, heridas, relaciones y cabos pendientes") })
            OutlinedTextField(episodeFocus, { episodeFocus = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Episodio o secuencia que desarrollaremos") }, placeholder = { Text("Ej. Episodio 2: el grupo llega a Guadalajara y descubre una pista") })
            Text("Plan de rodaje editable", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            OutlinedTextField(productionPlan, { productionPlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 4, label = { Text("Calendario, escenas y necesidades de producción") }, placeholder = { Text("Orden de rodaje, localización, INT/EXT, día/noche, elenco, utilería, vestuario, equipo, duración estimada y pendientes…") })
            Text("Casting y asignación de personajes", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            OutlinedTextField(castingPlan, { castingPlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 5, label = { Text("Actores, personajes y disponibilidad") }, placeholder = { Text("Personaje / rango de edad interpretada / actor o candidato / escenas / disponibilidad / audición / vestuario / estado de autorización…") })
            Text("Registro de dirección y control de tomas", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            OutlinedTextField(directorLog, { directorLog = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Claqueta, tomas, continuidad e incidencias") }, placeholder = { Text("Escena / plano / toma / fecha y jornada / cámara y encuadre / acción y diálogo / toma buena / fallos / continuidad de vestuario, utilería y posición / sonido / notas de dirección / pendiente…") })
            Text("Editor de escenas y montaje inteligente", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Prepara una lista de edición no destructiva. Este módulo organiza el montaje; no importa, corta ni renderiza archivos de video todavía.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(postProductionPlan, { postProductionPlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Secuencias, clips, cortes, audio y subtítulos") }, placeholder = { Text("Secuencia / escena / plano / toma / archivo fuente (si existe) / entrada y salida / duración / orden / transición / diálogo y subtítulos / música y efectos con licencia / color y sonido / estado y notas…") })
            Text("Laboratorio de sonido y efectos visuales", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Diseña capas de audio y efectos por escena. Esta herramienta prepara instrucciones; todavía no graba, sintetiza, mezcla ni aplica efectos a archivos.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(soundDesignPlan, { soundDesignPlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Ambientes, foley, voces, música y efectos") }, placeholder = { Text("Escena / momento / ambiente / foley / diálogo o voz / música / efecto visual / duración y sincronía si se conocen / fuente y licencia / prioridad / estado…") })
            Text("Estudio de voces y doblaje IA", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Prepara biblia vocal, diálogos, dirección y hojas de doblaje. No sintetiza ni clona voces, no graba ni sincroniza audio o video.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(voiceDubbingPlan, { voiceDubbingPlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Personajes, voces, diálogos y doblaje") }, placeholder = { Text("Personaje ficticio / intérprete si está confirmado / español mexicano o variante / tono y timbre / intención y ritmo / diálogo exacto / escena / timecode si existe / pausas y sincronía / tomas / micrófono y sala / consentimiento y licencia / estado y pendientes…") })
            Text("Estudio de música cinematográfica IA", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Diseña bandas sonoras, temas y cues musicales. Prepara partituras e indicaciones; todavía no compone, interpreta, genera ni mezcla archivos de audio.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(musicScorePlan, { musicScorePlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Banda sonora, temas y cues por escena") }, placeholder = { Text("Escena / personaje o motivo / emoción / tempo aproximado / instrumentos / estilo original / entrada y salida si se conocen / silencio o transición / fuente y licencia / estado y pendientes…") })
            Text("Estudio de tráileres y promoción IA", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Prepara guiones, estructuras y planes promocionales para avances, teasers e intros. No edita ni renderiza video, ni genera audio o imágenes automáticamente.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(trailerPromoPlan, { trailerPromoPlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Tráileres, teasers e intros") }, placeholder = { Text("Producción / público / plataforma / duración objetivo / gancho inicial / escenas fuente confirmadas / orden / narración / textos en pantalla / música con licencia / CTA / formatos / estado y pendientes…") })
            Text("Estudio de carteles, portadas y arte promocional IA", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Desarrolla identidad visual y briefs listos para diseño o generación: carteles, portadas, arte de temporada, personajes y miniaturas. Este módulo prepara conceptos y prompts; no renderiza imágenes por sí solo.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(posterArtPlan, { posterArtPlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Carteles, portadas y key art") }, placeholder = { Text("Producción / película, temporada o episodio / público / formato y dimensiones / título y tagline confirmados / personajes y apariencia canónica / composición / paleta / iluminación / tipografía / referencias autorizadas / logos y derechos / variantes / estado y pendientes…") })
            Text("Estudio de identidad visual, marca y miniaturas para redes", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Organiza una identidad coherente para canales y campañas: logotipo conceptual, colores, tipografías, plantillas, miniaturas y reglas de publicación. Conserva la misma marca entre plataformas sin afirmar que se han creado archivos gráficos.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(socialBrandKit, { socialBrandKit = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 6, label = { Text("Manual de marca y sistema visual para redes") }, placeholder = { Text("Nombre de marca / propósito / público / personalidad / promesa / colores / tipografías / uso del logo / estilo de miniaturas / composición / plantillas / formatos por plataforma / accesibilidad / derechos / estado y pendientes…") })
            Text("Calendario de rodaje por jornadas", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            OutlinedTextField(shootingCalendar, { shootingCalendar = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 5, label = { Text("Plan diario y horarios") }, placeholder = { Text("Día 1: escenas, locación, llamado, elenco, pausas, traslados y cierre…") })
            Text("Presupuesto y control de recursos", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Controla los costos en pesos mexicanos. Escribe cada gasto en una línea con este formato: concepto | cantidad. Ejemplo: transporte | 150", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(budgetLimit, { budgetLimit = it; persist() }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Presupuesto máximo (MXN)") })
            OutlinedTextField(expenseLog, { expenseLog = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Registro de gastos: concepto | MXN") }, placeholder = { Text("Transporte | 150\nUtilería | 80\nAlimentos | 0") })
            Text("Estimación de costos por escena", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            OutlinedTextField(sceneBudgetEstimate, { sceneBudgetEstimate = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 5, label = { Text("Desglose estimado por escena y jornada") }, placeholder = { Text("Escena 1: transporte, alimentación, locación, utilería, equipo…\nAnota también cotizaciones confirmadas y pendientes.") })
            val spentTotal = expenseLog.lines().sumOf { line ->
                line.substringAfterLast("|", "").trim().replace(",", ".").toDoubleOrNull()?.takeIf { it >= 0 } ?: 0.0
            }
            val budgetTotal = budgetLimit.trim().replace(",", ".").toDoubleOrNull()?.takeIf { it >= 0 } ?: 0.0
            val remaining = budgetTotal - spentTotal
            Text("Gastado registrado: $%.2f MXN".format(java.util.Locale("es", "MX"), spentTotal), fontWeight = FontWeight.SemiBold)
            Text("Disponible estimado: $%.2f MXN".format(java.util.Locale("es", "MX"), remaining), color = if (remaining < 0) Color(0xFFB3261E) else Purple, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(resourcePlan, { resourcePlan = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Recursos, equipo y materiales") }, placeholder = { Text("Cámara, micrófonos, transporte, locaciones, vestuario, utilería, personal…") })
            OutlinedTextField(freeAlternatives, { freeAlternatives = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Alternativas gratuitas o de bajo costo") })
            Text("Producción asistida por IA", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            ExposedDropdownMenuBox(expanded = aiTaskMenu, onExpandedChange = { aiTaskMenu = !aiTaskMenu }) {
                OutlinedTextField(aiTask.title, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(),
                    label = { Text("Qué quieres desarrollar") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(aiTaskMenu) })
                ExposedDropdownMenu(expanded = aiTaskMenu, onDismissRequest = { aiTaskMenu = false }) {
                    listOf(AiTask.SERIES, AiTask.EPISODE_OUTLINE, AiTask.SCENE_BREAKDOWN, AiTask.PROJECT_BIBLE, AiTask.CHARACTERS, AiTask.CHARACTER_SHEETS, AiTask.STORYBOARD, AiTask.IMAGE_PROMPTS, AiTask.VIDEO_PROMPTS, AiTask.PRODUCTION_PLAN, AiTask.SHOOTING_CALENDAR, AiTask.SCENE_BUDGET, AiTask.CASTING_PLAN, AiTask.DIRECTOR_LOG, AiTask.POST_PRODUCTION, AiTask.SOUND_VFX, AiTask.VOICE_DUBBING, AiTask.MUSIC_SCORE, AiTask.TRAILER_PROMO, AiTask.POSTER_ART, AiTask.SOCIAL_BRAND, AiTask.DIRECTOR_REVIEW).forEach { option ->
                        DropdownMenuItem(text = { Text(option.title) }, onClick = { aiTask = option; aiTaskMenu = false })
                    }
                }
            }
            Button(enabled = !aiLoading && premise.isNotBlank(), onClick = {
                aiLoading = true
                aiStatus = "Preparando solicitud para el motor seleccionado…"
                aiScope.launch {
                    try {
                        val materialContext = if (aiTask == AiTask.DIRECTOR_REVIEW) {
                            artifacts.entries.joinToString("\n\n") { (key, value) ->
                                "MATERIAL $key:\n" + value.take(5_000)
                            }.take(18_000).ifBlank { "Todavía no hay materiales guardados en la biblioteca." }
                        } else ""
                        val directorContext = if (aiTask == AiTask.DIRECTOR_REVIEW) "MATERIALES EXISTENTES PARA AUDITAR:\n$materialContext" else ""
                        val visualProductionContext = if (aiTask == AiTask.IMAGE_PROMPTS || aiTask == AiTask.VIDEO_PROMPTS || aiTask == AiTask.STORYBOARD) {
                            "REFERENCIAS VISUALES GUARDADAS (solo del proyecto vinculado):\n" + CineProductionContext.read(context, title)
                        } else ""
                        val requestText = """
                            PRODUCCIÓN: $title
                            FORMATO: $format
                            GÉNERO: $genre
                            EXTENSIÓN: $episodes
                            SINOPSIS / IDEA: $premise
                            PERSONAJES Y CONTINUIDAD: $characters
                            BIBLIA MAESTRA / CANON: $masterBible
                            REGISTRO DE CONTINUIDAD: $continuityNotes
                            EPISODIO O SECUENCIA ACTUAL: $episodeFocus
                            PLAN DE RODAJE EXISTENTE: $productionPlan
                            CALENDARIO DE RODAJE EXISTENTE: $shootingCalendar
                            CASTING Y ASIGNACIÓN DE PERSONAJES EXISTENTE: $castingPlan
                            REGISTRO DE DIRECCIÓN Y TOMAS EXISTENTE: $directorLog
                            PLAN DE POSTPRODUCCIÓN EXISTENTE: $postProductionPlan
                            DISEÑO DE SONIDO Y EFECTOS VISUALES EXISTENTE: $soundDesignPlan
                            ESTUDIO DE VOCES Y DOBLAJE IA EXISTENTE: $voiceDubbingPlan
                            ESTUDIO DE MÚSICA CINEMATOGRÁFICA EXISTENTE: $musicScorePlan
                            ESTUDIO DE TRÁILERES Y PROMOCIÓN EXISTENTE: $trailerPromoPlan
                            ESTUDIO DE CARTELES Y ARTE PROMOCIONAL EXISTENTE: $posterArtPlan
                            IDENTIDAD VISUAL Y MARCA PARA REDES EXISTENTE: $socialBrandKit
                            PRESUPUESTO Y GASTOS REGISTRADOS: límite $budgetLimit MXN; gastos $expenseLog
                            ESTIMACIÓN DE COSTOS POR ESCENA EXISTENTE: $sceneBudgetEstimate
                            INSTRUCCIÓN: respeta el canon y el registro; si detectas contradicciones, enuméralas y propone cómo resolverlas sin modificar datos silenciosamente.
                            $directorContext
                            $visualProductionContext
                            Desarrolla esta solicitud como parte de una producción audiovisual coherente. No sobrescribas ni contradigas decisiones previas sin señalarlo.
                        """.trimIndent()
                        val output = AiOrchestrator.execute(
                            aiEngine, aiBackendUrl, aiTask, requestText,
                            accessToken = aiBackendToken,
                            allowOpenAiFallback = prefs.getBoolean("ai_allow_openai_fallback", false)
                        )
                        result = output.result.text
                        when (aiTask) {
                            AiTask.PROJECT_BIBLE -> masterBible = result
                            AiTask.CHARACTERS, AiTask.CHARACTER_SHEETS -> characters = result
                            AiTask.SCENE_BREAKDOWN -> continuityNotes = (continuityNotes + "\n\n" + "DESGLOSE DE ESCENAS:\n" + result).trim()
                            AiTask.PRODUCTION_PLAN -> productionPlan = result
                            AiTask.SHOOTING_CALENDAR -> shootingCalendar = result
                            AiTask.SCENE_BUDGET -> sceneBudgetEstimate = result
                            AiTask.CASTING_PLAN -> castingPlan = result
                            AiTask.DIRECTOR_LOG -> directorLog = result
                            AiTask.POST_PRODUCTION -> postProductionPlan = result
                            AiTask.SOUND_VFX -> soundDesignPlan = result
                            AiTask.VOICE_DUBBING -> voiceDubbingPlan = result
                            AiTask.MUSIC_SCORE -> musicScorePlan = result
                            AiTask.TRAILER_PROMO -> trailerPromoPlan = result
                            AiTask.POSTER_ART -> posterArtPlan = result
                            AiTask.SOCIAL_BRAND -> socialBrandKit = result
                            else -> Unit
                        }
                        artifacts[aiTask.name] = result
                        persist()
                        aiStatus = "Resultado preparado por ${output.result.engine.label}. ${output.result.note}"
                    } catch (error: Exception) {
                        aiStatus = error.message ?: "No se pudo completar la tarea de IA."
                    } finally { aiLoading = false }
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (aiLoading) "La IA está trabajando…" else "🤖 Desarrollar con IA")
            }
            Text(aiStatus, fontSize = 12.sp, color = if (aiStatus.startsWith("Resultado")) Purple else Color(0xFF8A4B00))
            Text("El botón usa el motor configurado en Equipo IA. Sin backend remoto, Automático puede recurrir a plantillas locales; no equivale a generación avanzada.", fontSize = 12.sp, color = Color.Gray)
            Button(onClick = {
                val structure = if (format == "Miniserie") {
                    val count = episodes.substringBefore(' ').toIntOrNull() ?: 6
                    (1..count).joinToString("\n\n") { n -> "EPISODIO $n — [Título del episodio $n]\nObjetivo: desarrollar un paso de la historia y mantener la continuidad.\nConflicto: un problema nuevo pone a prueba a los personajes.\nCierre: una resolución o gancho conecta con el siguiente episodio." }
                } else {
                    "ACTO I — PRESENTACIÓN\nPresenta protagonistas, mundo, objetivo y detonante.\n\nACTO II — CONFLICTO\nEscala los obstáculos, revela información y lleva a los personajes a una decisión difícil.\n\nACTO III — RESOLUCIÓN\nClímax, consecuencias y cierre emocional."
                }
                result = "TÍTULO: $title\nFORMATO: $format\nGÉNERO: $genre\nSINOPSIS: $premise\nPERSONAJES: $characters\nBIBLIA MAESTRA: $masterBible\nCONTINUIDAD: $continuityNotes\nSECUENCIA ACTUAL: $episodeFocus\n\nESTRUCTURA DE PRODUCCIÓN\n$structure\n\nNOTA: Este es un esquema inicial editable; la generación audiovisual con IA requiere conectar proveedores de video, imagen y voz."
                artifacts["LOCAL_OUTLINE"] = result
                persist()
            }, modifier = Modifier.fillMaxWidth()) { Text("Crear esquema local básico") }
            OutlinedButton(onClick = {
                ideas = "IDEAS ADICIONALES PARA DESARROLLAR\n• Crear una biblia de personajes con rasgos y continuidad.\n• Diseñar un arco de temporada y evolución emocional.\n• Preparar storyboard y lista de escenas.\n• Crear póster, tráiler y materiales promocionales.\n• Adaptar avances y clips verticales para redes sociales.\n• Preparar subtítulos y versiones en otros idiomas.\n\nLas ideas quedan como propuestas; no se publicará ni se contratará ningún servicio sin autorización."
                persist()
            }, modifier = Modifier.fillMaxWidth()) { Text("💡 Proponer nuevas ideas") }
        }
    }
    if (result.isNotBlank()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Guion y estructura", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(result, fontSize = 13.sp, lineHeight = 19.sp)
                OutlinedButton(onClick = {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "Producción - $title"); putExtra(Intent.EXTRA_TEXT, result) }
                    context.startActivity(Intent.createChooser(sendIntent, "Compartir producción"))
                }, modifier = Modifier.fillMaxWidth()) { Text("Compartir estructura") }
            }
        }
    }
    if (artifacts.isNotEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Biblioteca de materiales de esta producción", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Cada tipo de material se conserva por separado. Al volver a generar el mismo tipo, se actualiza esa ficha sin borrar las demás.", fontSize = 12.sp, color = Color.Gray)
                artifacts.entries.toList().asReversed().forEach { entry ->
                    Divider(color = Color(0xFFE7E2F0))
                    Text(entry.key.replace("_", " "), fontWeight = FontWeight.SemiBold, color = Purple)
                    Text(entry.value, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 8)
                    OutlinedButton(onClick = {
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "$title - ${entry.key}")
                            putExtra(Intent.EXTRA_TEXT, entry.value)
                        }
                        context.startActivity(Intent.createChooser(sendIntent, "Compartir material"))
                    }, modifier = Modifier.fillMaxWidth()) { Text("Compartir este material") }
                }
            }
        }
    }
    if (ideas.isNotBlank()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("Laboratorio de ideas", fontWeight = FontWeight.Bold)
                Text(ideas, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Respaldo completo de Cine IA Studio", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("La copia incluye biblia, personajes, continuidad, plan de rodaje, materiales de IA, ideas y avance de etapas. Guardarla fuera del teléfono ayuda a recuperar la producción.", fontSize = 12.sp, color = Color.Gray)
            Button(onClick = { persist(); exportProductionLauncher.launch("Cine-IA-360-${title.replace(Regex("[^A-Za-z0-9_-]"), "_")}.json") }, modifier = Modifier.fillMaxWidth()) {
                Text("Exportar respaldo completo (JSON)")
            }
            OutlinedButton(onClick = { importProductionLauncher.launch(arrayOf("application/json", "text/json", "text/plain")) }, modifier = Modifier.fillMaxWidth()) {
                Text("Restaurar producción desde JSON")
            }
            Text(productionBackupStatus, fontSize = 12.sp, color = Purple)
        }
    }
    OutlinedButton(onClick = {
        val dossier = buildProductionDossier()
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Dossier de producción — $title")
            putExtra(Intent.EXTRA_TEXT, dossier)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Compartir dossier completo"))
    }, modifier = Modifier.fillMaxWidth()) {
        Text("📚 Compartir dossier completo de producción")
    }
    Text("Las herramientas de generación de películas y episodios completos se habilitarán al conectar servicios compatibles. Los proyectos y borradores de este módulo se guardan localmente.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}

@Composable
private fun ModuleHeader(title: String, description: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Ink), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text(description, color = Color(0xFFE2DDF0), fontSize = 13.sp)
        }
    }
}

private fun openRadarSource(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
        Toast.makeText(context, "No se pudo abrir el navegador.", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun RadarScreen() {
    val context = LocalContext.current
    var alerts by remember { mutableStateOf(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("radar_alerts", true)) }
    var frequency by remember { mutableStateOf(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("radar_frequency", "Cada 6 horas") ?: "Cada 6 horas") }
    ModuleHeader("📡 Radar de tendencias", "Prepara oportunidades para tus redes. La consulta en vivo requiere conectar fuentes de tendencias y un servicio programado.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Vigilancia de tendencias", fontWeight = FontWeight.Bold)
            Text("Redes objetivo: YouTube · TikTok · Facebook · Instagram · X", fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Alertas de oportunidades", fontWeight = FontWeight.SemiBold)
                    Text("Avisar cuando el radar detecte una tendencia", fontSize = 12.sp, color = Color.Gray)
                }
                Switch(checked = alerts, onCheckedChange = {
                    alerts = it
                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("radar_alerts", it).apply()
                })
            }
            Text("Frecuencia deseada", fontWeight = FontWeight.SemiBold)
            listOf("Cada hora", "Cada 6 horas", "Una vez al día").forEach { option ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(option)
                    RadioButton(selected = frequency == option, onClick = {
                        frequency = option
                        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString("radar_frequency", option).apply()
                    })
                }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Fuentes por conectar", fontWeight = FontWeight.Bold)
            Text("• Tendencias y búsquedas de YouTube", fontSize = 13.sp)
            Text("• Tendencias y Creative Center de TikTok", fontSize = 13.sp)
            Text("• Fuentes públicas y métricas autorizadas de Meta", fontSize = 13.sp)
            Text("• Temas y publicaciones públicas de X", fontSize = 13.sp)
            Text("Consulta manualmente fuentes públicas. Estos accesos abren sus sitios oficiales; todavía no descargan ni analizan tendencias dentro de la app.", fontSize = 12.sp, color = Color.Gray)
            OutlinedButton(onClick = { openRadarSource(context, "https://trends.google.com/trends/trendingsearches/daily?geo=MX") }, modifier = Modifier.fillMaxWidth()) {
                Text("Abrir tendencias de Google · México")
            }
            OutlinedButton(onClick = { openRadarSource(context, "https://www.youtube.com/feed/trending") }, modifier = Modifier.fillMaxWidth()) {
                Text("Explorar tendencias de YouTube")
            }
            OutlinedButton(onClick = { openRadarSource(context, "https://ads.tiktok.com/business/creativecenter/inspiration/popular/hashtag/pc/en") }, modifier = Modifier.fillMaxWidth()) {
                Text("Abrir TikTok Creative Center")
            }
            Text("El radar no inventará tendencias ni mostrará datos en vivo hasta completar esas conexiones.", color = Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
}

private fun buildPlatformPostText(post: JSONObject, platform: String): String {
    val title = post.optString("title").trim()
    val caption = post.optString("caption").trim()
    val hashtags = post.optString("hashtags").trim()
    val cta = post.optString("cta").trim()
    val assets = post.optString("assetNotes").trim()
    return when (platform) {
        "YouTube" -> listOf(title.takeIf { it.isNotBlank() }?.let { "TÍTULO\n$it" }, caption.takeIf { it.isNotBlank() }?.let { "DESCRIPCIÓN\n$it" }, hashtags.takeIf { it.isNotBlank() }?.let { "HASHTAGS\n$it" }, cta.takeIf { it.isNotBlank() }?.let { "LLAMADA A LA ACCIÓN\n$it" }, assets.takeIf { it.isNotBlank() }?.let { "MATERIAL DE REFERENCIA\n$it" }).filterNotNull().joinToString("\n\n")
        "TikTok" -> listOf(caption.takeIf { it.isNotBlank() }?.let { "GANCHO / TEXTO\n$it" }, cta.takeIf { it.isNotBlank() }?.let { "CTA: $it" }, hashtags.takeIf { it.isNotBlank() }, title.takeIf { it.isNotBlank() }?.let { "PIEZA: $it" }).filterNotNull().joinToString("\n\n")
        "Instagram" -> listOf(caption.takeIf { it.isNotBlank() }, cta.takeIf { it.isNotBlank() }?.let { "\n$it" }, hashtags.takeIf { it.isNotBlank() }?.let { "\n\n$it" }).filterNotNull().joinToString("")
        "Facebook" -> listOf(title.takeIf { it.isNotBlank() }, caption.takeIf { it.isNotBlank() }, cta.takeIf { it.isNotBlank() }, hashtags.takeIf { it.isNotBlank() }).filterNotNull().joinToString("\n\n")
        else -> listOf(title.takeIf { it.isNotBlank() }, caption.takeIf { it.isNotBlank() }, cta.takeIf { it.isNotBlank() }, hashtags.takeIf { it.isNotBlank() }).filterNotNull().joinToString("\n\n")
    }.ifBlank { "Completa el texto de esta publicación antes de copiarla." }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PublishScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var autoPublish by remember { mutableStateOf(prefs.getBoolean("auto_publish", false)) }
    var requireApproval by remember { mutableStateOf(prefs.getBoolean("require_approval", true)) }
    val networks = listOf("YouTube", "Facebook", "Instagram", "TikTok", "X")
    val enabled = remember { mutableStateMapOf<String, Boolean>().apply { networks.forEach { put(it, prefs.getBoolean("network_$it", false)) } } }
    val queue = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("publishing_queue_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var postTitle by remember { mutableStateOf("") }
    var scheduledAt by remember { mutableStateOf("") }
    var caption by remember { mutableStateOf("") }
    var hashtags by remember { mutableStateOf("") }
    var cta by remember { mutableStateOf("") }
    var assetNotes by remember { mutableStateOf("") }
    var publishedUrl by remember { mutableStateOf("") }
    var views by remember { mutableStateOf("") }
    var interactions by remember { mutableStateOf("") }
    val targets = remember { mutableStateMapOf<String, Boolean>().apply { networks.forEach { put(it, false) } } }
    var status by remember { mutableStateOf("La cola se guarda localmente. La fecha y hora son una agenda editorial; no activan publicaciones automáticas.") }
    var queueFilter by remember { mutableStateOf("Todas") }
    var metricCampaignId by remember { mutableStateOf("") }
    var metricPlatform by remember { mutableStateOf("YouTube") }
    var metricFormat by remember { mutableStateOf("") }
    var experimentIdea by remember { mutableStateOf("") }
    var experimentHypothesis by remember { mutableStateOf("") }
    var experimentVariable by remember { mutableStateOf("") }
    var experimentResult by remember { mutableStateOf("") }
    val contentExperiments = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("publishing_content_experiments_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistContentExperiments() {
        val saved = JSONArray()
        contentExperiments.forEach { saved.put(it) }
        prefs.edit().putString("publishing_content_experiments_v1", saved.toString()).apply()
    }
    var metricDate by remember { mutableStateOf("") }
    var metricViews by remember { mutableStateOf("") }
    var metricInteractions by remember { mutableStateOf("") }
    var metricClicks by remember { mutableStateOf("") }
    var metricNotes by remember { mutableStateOf("") }
    val campaignMetrics = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("publishing_campaign_metrics_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistCampaignMetrics() {
        val saved = JSONArray()
        campaignMetrics.forEach { saved.put(it) }
        prefs.edit().putString("publishing_campaign_metrics_v1", saved.toString()).apply()
    }
    var campaignName by remember { mutableStateOf("") }
    var campaignProject by remember { mutableStateOf("") }
    var campaignGoal by remember { mutableStateOf("") }
    var campaignAudience by remember { mutableStateOf("") }
    var campaignLaunchDate by remember { mutableStateOf("") }
    var campaignNotes by remember { mutableStateOf("") }
    val campaigns = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("publishing_campaigns_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistCampaigns() {
        val saved = JSONArray()
        campaigns.forEach { saved.put(it) }
        prefs.edit().putString("publishing_campaigns_v1", saved.toString()).apply()
    }
    var opportunityBrand by remember { mutableStateOf("") }
    var opportunityContact by remember { mutableStateOf("") }
    var opportunityEmail by remember { mutableStateOf("") }
    var opportunityProject by remember { mutableStateOf("") }
    var opportunityAmount by remember { mutableStateOf("") }
    var opportunityDate by remember { mutableStateOf("") }
    var opportunityNotes by remember { mutableStateOf("") }
    var opportunityStage by remember { mutableStateOf("Prospecto") }
    var opportunityStageMenu by remember { mutableStateOf(false) }
    val commercialOpportunities = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("commercial_opportunities_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistCommercialOpportunities() {
        val saved = JSONArray()
        commercialOpportunities.forEach { saved.put(it) }
        prefs.edit().putString("commercial_opportunities_v1", saved.toString()).apply()
    }
    var quoteViews by remember { mutableStateOf("10000") }
    var quoteCpm by remember { mutableStateOf("50") }
    var quoteProduction by remember { mutableStateOf("0") }
    var quoteLicense by remember { mutableStateOf("0") }
    var proposalBrand by remember { mutableStateOf("") }
    var proposalProject by remember { mutableStateOf("") }
    var proposalDeliverables by remember { mutableStateOf("1 video corto + 2 historias") }
    var proposalAudience by remember { mutableStateOf("") }
    var proposalAmount by remember { mutableStateOf("") }
    var proposalValidity by remember { mutableStateOf("15 días") }
    var proposalText by remember { mutableStateOf("") }
    var proposalOpportunityMenu by remember { mutableStateOf(false) }
    var incomeSource by remember { mutableStateOf("") }
    var incomeProject by remember { mutableStateOf("") }
    var incomeAmount by remember { mutableStateOf("") }
    var incomeDate by remember { mutableStateOf("") }
    var incomeStatus by remember { mutableStateOf("Estimado") }
    var incomeNotes by remember { mutableStateOf("") }
    var incomeStatusMenu by remember { mutableStateOf(false) }
    val incomeRecords = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("publishing_income_records_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistIncomeRecords() {
        val saved = JSONArray()
        incomeRecords.forEach { saved.put(it) }
        prefs.edit().putString("publishing_income_records_v1", saved.toString()).apply()
    }
    fun persistQueue() {
        val saved = JSONArray()
        queue.forEach { saved.put(it) }
        prefs.edit().putString("publishing_queue_v1", saved.toString()).apply()
    }
    ModuleHeader("🚀 Centro de publicaciones", "Organiza contenido para YouTube, Facebook, Instagram, TikTok y X; conserva borradores, calendario y resultados.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Preferencias de distribución", fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Publicación automática", fontWeight = FontWeight.SemiBold)
                    Text("Preferencia guardada; no publica sin integración oficial autorizada.", fontSize = 12.sp, color = Color.Gray)
                }
                Switch(checked = autoPublish, onCheckedChange = { autoPublish = it; prefs.edit().putBoolean("auto_publish", it).apply() })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Solicitar autorización", fontWeight = FontWeight.SemiBold)
                    Text("Recomendado antes de cualquier acción externa.", fontSize = 12.sp, color = Color.Gray)
                }
                Switch(checked = requireApproval, onCheckedChange = { requireApproval = it; prefs.edit().putBoolean("require_approval", it).apply() })
            }
            Divider()
            Text("Redes objetivo", fontWeight = FontWeight.SemiBold)
            networks.forEach { network ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(network)
                    Switch(checked = enabled[network] == true, onCheckedChange = { value ->
                        enabled[network] = value
                        prefs.edit().putBoolean("network_$network", value).apply()
                    })
                }
            }
            Text("Estas opciones guardan preferencias; no conectan cuentas ni conceden permisos.", color = Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Preparar publicación", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(postTitle, { postTitle = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Título o nombre de la pieza") }, singleLine = true)
            Text("Plataformas de destino", fontWeight = FontWeight.SemiBold)
            networks.forEach { network ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(network)
                    Checkbox(checked = targets[network] == true, onCheckedChange = { targets[network] = it })
                }
            }
            OutlinedTextField(scheduledAt, { scheduledAt = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha y hora previstas") }, placeholder = { Text("AAAA-MM-DD HH:MM · hora local") }, singleLine = true)
            OutlinedTextField(caption, { caption = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Texto / descripción") })
            OutlinedTextField(hashtags, { hashtags = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Hashtags") })
            OutlinedTextField(cta, { cta = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Llamada a la acción") })
            OutlinedTextField(assetNotes, { assetNotes = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Material, archivo o enlace de referencia") })
            Text("Seguimiento manual (solo después de publicar)", fontWeight = FontWeight.SemiBold)
            OutlinedTextField(publishedUrl, { publishedUrl = it }, modifier = Modifier.fillMaxWidth(), label = { Text("URL real de la publicación") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(views, { views = it }, modifier = Modifier.weight(1f), label = { Text("Vistas") }, singleLine = true)
                OutlinedTextField(interactions, { interactions = it }, modifier = Modifier.weight(1f), label = { Text("Interacciones") }, singleLine = true)
            }
            Button(onClick = {
                val selected = networks.filter { targets[it] == true }
                val cleanSchedule = scheduledAt.trim()
                val validSchedule = cleanSchedule.isBlank() || runCatching {
                    val formatter = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).apply { isLenient = false }
                    formatter.parse(cleanSchedule) != null && formatter.format(formatter.parse(cleanSchedule)!!) == cleanSchedule
                }.getOrDefault(false)
                if (postTitle.isBlank() || selected.isEmpty()) {
                    status = "Escribe un título y selecciona al menos una plataforma."
                } else if (!validSchedule) {
                    status = "La fecha debe usar AAAA-MM-DD HH:MM y ser válida."
                } else {
                    queue.add(JSONObject().apply {
                        put("id", System.currentTimeMillis().toString())
                        put("title", postTitle.trim())
                        put("platforms", JSONArray(selected))
                        put("scheduledAt", scheduledAt.trim())
                        put("caption", caption)
                        put("hashtags", hashtags)
                        put("cta", cta)
                        put("assetNotes", assetNotes)
                        put("publishedUrl", publishedUrl.trim())
                        put("views", views.trim())
                        put("interactions", interactions.trim())
                        put("status", if (publishedUrl.isBlank()) "En preparación" else "Publicada (registrada manualmente)")
                    })
                    persistQueue()
                    postTitle = ""; scheduledAt = ""; caption = ""; hashtags = ""; cta = ""; assetNotes = ""
                    publishedUrl = ""; views = ""; interactions = ""
                    networks.forEach { targets[it] = false }
                    status = "Pieza guardada en la cola. La publicación externa sigue siendo manual."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("＋ Guardar en la cola") }
            Text(status, color = Purple, fontSize = 12.sp)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Calendario y cola editorial (" + queue.size + ")", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            val preparedCount = queue.count { it.optString("status", "En preparación") != "Publicada (registrada manualmente)" }
            val publishedCount = queue.size - preparedCount
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Por publicar: $preparedCount", fontSize = 12.sp, color = Purple, fontWeight = FontWeight.SemiBold)
                Text("Registradas: $publishedCount", fontSize = 12.sp, color = Color(0xFF237547), fontWeight = FontWeight.SemiBold)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("Todas", "Por publicar", "Publicadas").forEach { item ->
                    FilterChip(selected = queueFilter == item, onClick = { queueFilter = item }, label = { Text(item) })
                }
            }
            val visibleQueue = queue.toList()
                .filter { queueFilter == "Todas" || (queueFilter == "Publicadas") == (it.optString("status") == "Publicada (registrada manualmente)") }
                .sortedWith(compareBy<JSONObject> { it.optString("scheduledAt").ifBlank { "9999-99-99 99:99" } }.thenBy { it.optString("title") })
            if (queue.isEmpty()) {
                Text("Todavía no hay piezas programadas. Prepara una publicación para comenzar.", color = Color.Gray, fontSize = 13.sp)
            } else if (visibleQueue.isEmpty()) {
                Text("No hay piezas en este filtro.", color = Color.Gray, fontSize = 13.sp)
            } else {
                visibleQueue.forEach { post ->
                    Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(post.optString("title", "Publicación"), fontWeight = FontWeight.Bold)
                            Text(post.optJSONArray("platforms")?.let { arr -> (0 until arr.length()).joinToString(" · ") { arr.optString(it) } } ?: "Sin plataforma", fontSize = 12.sp, color = Purple)
                            Text("Fecha prevista: " + post.optString("scheduledAt").ifBlank { "Por definir" }, fontSize = 12.sp)
                            Text("Estado: " + post.optString("status", "En preparación"), fontSize = 12.sp)
                            if (post.optString("publishedUrl").isNotBlank()) Text("Enlace: " + post.optString("publishedUrl"), fontSize = 12.sp)
                            if (post.optString("views").isNotBlank() || post.optString("interactions").isNotBlank()) {
                                Text("Resultados registrados: " + post.optString("views", "—") + " vistas · " + post.optString("interactions", "—") + " interacciones", fontSize = 12.sp)
                            }
                            Text("Copiar texto adaptado", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            val postNetworks = post.optJSONArray("platforms")
                            val postPlatformNames = postNetworks?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                            postPlatformNames.forEach { platform ->
                                OutlinedButton(onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Publicación para $platform", buildPlatformPostText(post, platform)))
                                    status = "Texto preparado para $platform copiado. Revisa el formato final en la plataforma."
                                }, modifier = Modifier.fillMaxWidth()) { Text("Copiar paquete para $platform") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    post.put("status", "Publicada (registrada manualmente)")
                                    val index = queue.indexOfFirst { it.optString("id") == post.optString("id") }
                                    if (index >= 0) queue[index] = JSONObject(post.toString())
                                    persistQueue()
                                    status = "Estado actualizado manualmente. No se realizó ninguna publicación."
                                }) { Text("Registrar como publicada") }
                                TextButton(onClick = {
                                    queue.removeAll { it.optString("id") == post.optString("id") }
                                    persistQueue()
                                    status = "Pieza retirada de la cola local."
                                }) { Text("Eliminar") }
                            }
                        }
                    }
                }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("🎬 Asistente de campañas y lanzamientos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Organiza la promoción de una película, miniserie, episodio o video en etapas claras.")
            OutlinedTextField(campaignName, { campaignName = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre de la campaña") }, singleLine = true)
            OutlinedTextField(campaignProject, { campaignProject = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Producción o contenido") }, singleLine = true)
            OutlinedTextField(campaignGoal, { campaignGoal = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Objetivo (estreno, audiencia, tráiler, comunidad...)") })
            OutlinedTextField(campaignAudience, { campaignAudience = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Audiencia objetivo") })
            OutlinedTextField(campaignLaunchDate, { campaignLaunchDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha de lanzamiento (si está confirmada)") }, placeholder = { Text("AAAA-MM-DD o POR DEFINIR") }, singleLine = true)
            OutlinedTextField(campaignNotes, { campaignNotes = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Notas, plataformas y recursos disponibles") })
            Button(onClick = {
                if (campaignName.isBlank() || campaignProject.isBlank()) {
                    status = "Escribe el nombre de la campaña y la producción."
                } else {
                    val steps = JSONArray()
                    listOf("Definir mensaje, audiencia y fecha", "Preparar identidad visual, cartel y miniaturas", "Crear teaser, tráiler y clips promocionales", "Adaptar textos, subtítulos y materiales por plataforma", "Revisar derechos, enlaces, créditos y aprobación", "Publicar manualmente y registrar enlaces/resultados").forEachIndexed { index, label ->
                        steps.put(JSONObject().put("id", index + 1).put("label", label).put("done", false))
                    }
                    campaigns.add(JSONObject().apply {
                        put("id", System.currentTimeMillis().toString())
                        put("name", campaignName.trim())
                        put("project", campaignProject.trim())
                        put("goal", campaignGoal.trim())
                        put("audience", campaignAudience.trim())
                        put("launchDate", campaignLaunchDate.trim())
                        put("notes", campaignNotes.trim())
                        put("steps", steps)
                    })
                    persistCampaigns()
                    campaignName = ""; campaignProject = ""; campaignGoal = ""; campaignAudience = ""; campaignLaunchDate = ""; campaignNotes = ""
                    status = "Campaña creada y guardada en el dispositivo."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("＋ Crear campaña") }
            Text("Las etapas son una guía editable. No publican contenido ni crean recordatorios externos.", fontSize = 12.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Campañas guardadas (" + campaigns.size + ")", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (campaigns.isEmpty()) Text("Todavía no hay campañas. Crea la primera arriba.", color = Color.Gray)
            campaigns.toList().forEach { campaign ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(campaign.optString("name"), fontWeight = FontWeight.Bold)
                        Text("Producción: " + campaign.optString("project"), fontSize = 12.sp)
                        if (campaign.optString("goal").isNotBlank()) Text("Objetivo: " + campaign.optString("goal"), fontSize = 12.sp)
                        if (campaign.optString("audience").isNotBlank()) Text("Audiencia: " + campaign.optString("audience"), fontSize = 12.sp)
                        Text("Lanzamiento: " + campaign.optString("launchDate").ifBlank { "Por definir" }, fontSize = 12.sp)
                        val steps = campaign.optJSONArray("steps") ?: JSONArray()
                        val doneCount = (0 until steps.length()).count { steps.optJSONObject(it)?.optBoolean("done", false) == true }
                        Text("Progreso: " + doneCount + " de " + steps.length() + " etapas", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        for (index in 0 until steps.length()) {
                            val step = steps.optJSONObject(index) ?: continue
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = step.optBoolean("done", false), onCheckedChange = { checked ->
                                    step.put("done", checked)
                                    val campaignIndex = campaigns.indexOfFirst { it.optString("id") == campaign.optString("id") }
                                    if (campaignIndex >= 0) campaigns[campaignIndex] = JSONObject(campaign.toString())
                                    persistCampaigns()
                                })
                                Text(step.optString("label"), modifier = Modifier.weight(1f), fontSize = 13.sp)
                            }
                        }
                        TextButton(onClick = {
                            campaigns.removeAll { it.optString("id") == campaign.optString("id") }
                            persistCampaigns()
                            status = "Campaña eliminada del registro local."
                        }) { Text("Eliminar campaña") }
                    }
                }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("🤝 CRM de oportunidades comerciales", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Organiza marcas, contactos, propuestas y negociaciones. Los datos se guardan localmente.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(opportunityBrand, { opportunityBrand = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Marca o patrocinador") }, singleLine = true)
            OutlinedTextField(opportunityContact, { opportunityContact = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Persona de contacto (opcional)") }, singleLine = true)
            OutlinedTextField(opportunityEmail, { opportunityEmail = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Correo o teléfono (opcional)") }, singleLine = true)
            OutlinedTextField(opportunityProject, { opportunityProject = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto / campaña") }, singleLine = true)
            OutlinedTextField(opportunityAmount, { opportunityAmount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Valor estimado en MXN") }, singleLine = true)
            OutlinedTextField(opportunityDate, { opportunityDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Próximo seguimiento (AAAA-MM-DD)") }, singleLine = true)
            Box {
                OutlinedButton(onClick = { opportunityStageMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Etapa: $opportunityStage") }
                DropdownMenu(expanded = opportunityStageMenu, onDismissRequest = { opportunityStageMenu = false }) {
                    listOf("Prospecto", "Contactado", "Negociación", "Aprobado", "Rechazado").forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = { opportunityStage = option; opportunityStageMenu = false })
                    }
                }
            }
            OutlinedTextField(opportunityNotes, { opportunityNotes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas / propuesta / próximos pasos") }, minLines = 2)
            Button(onClick = {
                val amount = opportunityAmount.trim().replace(",", ".").toDoubleOrNull() ?: 0.0
                val validDate = opportunityDate.isBlank() || opportunityDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
                if (opportunityBrand.isBlank()) status = "Escribe el nombre de la marca o patrocinador."
                else if (!amount.isFinite() || amount < 0.0) status = "El valor estimado debe ser un número igual o mayor que cero."
                else if (!validDate) status = "La fecha de seguimiento debe usar AAAA-MM-DD."
                else {
                    commercialOpportunities.add(JSONObject().put("id", System.currentTimeMillis().toString()).put("brand", opportunityBrand.trim()).put("contact", opportunityContact.trim()).put("email", opportunityEmail.trim()).put("project", opportunityProject.trim()).put("amount", amount).put("followUp", opportunityDate.trim()).put("stage", opportunityStage).put("notes", opportunityNotes.trim()))
                    persistCommercialOpportunities()
                    opportunityBrand = ""; opportunityContact = ""; opportunityEmail = ""; opportunityProject = ""; opportunityAmount = ""; opportunityDate = ""; opportunityNotes = ""; opportunityStage = "Prospecto"
                    status = "Oportunidad comercial guardada."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("＋ Guardar oportunidad") }
            Text("Embudo comercial · " + commercialOpportunities.size + " registros", fontWeight = FontWeight.SemiBold)
            commercialOpportunities.toList().asReversed().forEach { item ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(item.optString("brand"), fontWeight = FontWeight.Bold)
                        Text("Etapa: " + item.optString("stage") + " · " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", item.optDouble("amount", 0.0)), fontSize = 12.sp)
                        if (item.optString("project").isNotBlank()) Text("Proyecto: " + item.optString("project"), fontSize = 12.sp)
                        if (item.optString("contact").isNotBlank()) Text("Contacto: " + item.optString("contact"), fontSize = 12.sp)
                        if (item.optString("email").isNotBlank()) Text(item.optString("email"), fontSize = 12.sp)
                        if (item.optString("followUp").isNotBlank()) Text("Seguimiento: " + item.optString("followUp"), fontSize = 12.sp)
                        if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp)
                        TextButton(onClick = { commercialOpportunities.removeAll { it.optString("id") == item.optString("id") }; persistCommercialOpportunities() }) { Text("Eliminar oportunidad") }
                    }
                }
            }
            Divider()
            Text("Calculadora orientativa de tarifas", fontWeight = FontWeight.Bold)
            Text("Introduce tus propias tarifas. No usa promedios de mercado ni garantiza que una marca acepte el precio.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(quoteViews, { quoteViews = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Vistas estimadas") }, singleLine = true)
            OutlinedTextField(quoteCpm, { quoteCpm = it }, modifier = Modifier.fillMaxWidth(), label = { Text("CPM que tú defines (MXN)") }, singleLine = true)
            OutlinedTextField(quoteProduction, { quoteProduction = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Costo de producción (MXN)") }, singleLine = true)
            OutlinedTextField(quoteLicense, { quoteLicense = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Licencia / uso de contenido (MXN)") }, singleLine = true)
            val viewsValue = quoteViews.toLongOrNull()
            val cpmValue = quoteCpm.replace(",", ".").toDoubleOrNull()
            val productionValue = quoteProduction.replace(",", ".").toDoubleOrNull()
            val licenseValue = quoteLicense.replace(",", ".").toDoubleOrNull()
            if (viewsValue != null && viewsValue >= 0 && cpmValue != null && cpmValue.isFinite() && cpmValue >= 0 && productionValue != null && productionValue.isFinite() && productionValue >= 0 && licenseValue != null && licenseValue.isFinite() && licenseValue >= 0) {
                val suggestedQuote = viewsValue.toDouble() / 1000.0 * cpmValue + productionValue + licenseValue
                Text("Tarifa calculada: " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", suggestedQuote), fontWeight = FontWeight.Bold)
            } else {
                Text("Completa los cuatro campos con valores válidos para calcular.", fontSize = 12.sp, color = Color.Gray)
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("✉️ Generador de propuestas para marcas", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Prepara un borrador editable para presentar una colaboración. Revísalo y adapta las condiciones antes de enviarlo.", fontSize = 12.sp, color = Color.Gray)
            if (commercialOpportunities.isNotEmpty()) {
                Box {
                    OutlinedButton(onClick = { proposalOpportunityMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Cargar datos de una oportunidad") }
                    DropdownMenu(expanded = proposalOpportunityMenu, onDismissRequest = { proposalOpportunityMenu = false }) {
                        commercialOpportunities.forEach { item ->
                            DropdownMenuItem(text = { Text(item.optString("brand") + " · " + item.optString("project")) }, onClick = {
                                proposalBrand = item.optString("brand")
                                proposalProject = item.optString("project")
                                proposalAmount = if (item.optDouble("amount", 0.0) > 0.0) String.format(java.util.Locale.US, "%.2f", item.optDouble("amount")) else ""
                                proposalOpportunityMenu = false
                            })
                        }
                    }
                }
            }
            OutlinedTextField(proposalBrand, { proposalBrand = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Marca destinataria") }, singleLine = true)
            OutlinedTextField(proposalProject, { proposalProject = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto o campaña") }, singleLine = true)
            OutlinedTextField(proposalAudience, { proposalAudience = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Audiencia objetivo / perfil") }, singleLine = true)
            OutlinedTextField(proposalDeliverables, { proposalDeliverables = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Entregables propuestos") }, minLines = 2)
            OutlinedTextField(proposalAmount, { proposalAmount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Inversión propuesta (MXN)") }, singleLine = true)
            OutlinedTextField(proposalValidity, { proposalValidity = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Vigencia de la propuesta") }, singleLine = true)
            Button(onClick = {
                val amount = proposalAmount.trim().replace(",", ".").toDoubleOrNull()
                if (proposalBrand.isBlank() || proposalProject.isBlank() || proposalDeliverables.isBlank()) {
                    status = "Completa marca, proyecto y entregables para generar la propuesta."
                } else if (proposalAmount.isNotBlank() && (amount == null || !amount.isFinite() || amount < 0.0)) {
                    status = "Escribe una inversión válida en MXN."
                } else {
                    val priceLine = if (amount != null) "Inversión propuesta: " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", amount) else "Inversión: por definir de común acuerdo."
                    proposalText = "PROPUESTA DE COLABORACIÓN\n\nPara: ${proposalBrand.trim()}\nProyecto: ${proposalProject.trim()}\n\nHola, equipo de ${proposalBrand.trim()}:\n\nMe gustaría presentarles una colaboración para ${proposalProject.trim()}. La propuesta busca conectar su marca con una audiencia interesada en el contenido y ofrecer una integración clara, creativa y alineada con los objetivos de ambas partes.\n\nAudiencia objetivo: ${proposalAudience.trim().ifBlank { "Por definir conjuntamente" }}\nEntregables: ${proposalDeliverables.trim()}\n$priceLine\nVigencia de esta propuesta: ${proposalValidity.trim().ifBlank { "Por acordar" }}\n\nPodemos ajustar calendario, formato, revisiones, derechos de uso y métricas de entrega antes de confirmar. Cualquier publicación patrocinada se identificará conforme a las normas aplicables y las políticas de cada plataforma.\n\nQuedo atento/a para conversar y adaptar la propuesta a sus necesidades.\n\nSaludos,\n[Tu nombre / nombre del proyecto]\n[Tu correo o contacto]"
                    status = "Borrador de propuesta generado. Revísalo antes de enviarlo."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("✦ Generar propuesta") }
            if (proposalText.isNotBlank()) {
                OutlinedTextField(proposalText, { proposalText = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Propuesta editable") }, minLines = 10)
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Propuesta comercial", proposalText))
                    status = "Propuesta copiada. Puedes pegarla en tu correo o mensaje."
                }, modifier = Modifier.fillMaxWidth()) { Text("Copiar propuesta") }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("💰 Control de monetización e ingresos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Registra oportunidades, patrocinios y pagos. Las estimaciones, los pendientes y el dinero cobrado se mantienen separados.", fontSize = 12.sp, color = Color.Gray)
            val confirmedIncome = incomeRecords.filter { it.optString("status") == "Cobrado" }.sumOf { it.optDouble("amount", 0.0) }
            val estimatedIncome = incomeRecords.filter { it.optString("status") == "Estimado" }.sumOf { it.optDouble("amount", 0.0) }
            val pendingIncome = incomeRecords.filter { it.optString("status") == "Pendiente" }.sumOf { it.optDouble("amount", 0.0) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(String.format(java.util.Locale("es", "MX"), "$%,.2f", confirmedIncome), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Cobrado (MXN)", fontSize = 10.sp, color = Color.Gray)
                }
                Column(Modifier.weight(1f)) {
                    Text(String.format(java.util.Locale("es", "MX"), "$%,.2f", estimatedIncome), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Estimado (MXN)", fontSize = 10.sp, color = Color.Gray)
                }
                Column(Modifier.weight(1f)) {
                    Text(String.format(java.util.Locale("es", "MX"), "$%,.2f", pendingIncome), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Pendiente (MXN)", fontSize = 10.sp, color = Color.Gray)
                }
            }
            OutlinedTextField(incomeSource, { incomeSource = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fuente / oportunidad") }, placeholder = { Text("Patrocinio, anuncios, afiliación, licencia...") }, singleLine = true)
            OutlinedTextField(incomeProject, { incomeProject = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto o campaña (opcional)") }, singleLine = true)
            OutlinedTextField(incomeAmount, { incomeAmount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Importe en MXN") }, placeholder = { Text("Ej. 1500.00") }, singleLine = true)
            OutlinedTextField(incomeDate, { incomeDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha (opcional)") }, placeholder = { Text("AAAA-MM-DD") }, singleLine = true)
            Box {
                OutlinedButton(onClick = { incomeStatusMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $incomeStatus") }
                DropdownMenu(expanded = incomeStatusMenu, onDismissRequest = { incomeStatusMenu = false }) {
                    listOf("Estimado", "Pendiente", "Cobrado").forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = { incomeStatus = option; incomeStatusMenu = false })
                    }
                }
            }
            OutlinedTextField(incomeNotes, { incomeNotes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas / referencia (opcional)") }, minLines = 2)
            Button(onClick = {
                val amount = incomeAmount.trim().replace(",", ".").toDoubleOrNull()
                val validDate = incomeDate.isBlank() || incomeDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
                if (incomeSource.isBlank()) status = "Escribe la fuente u oportunidad de ingreso."
                else if (amount == null || !amount.isFinite() || amount < 0.0) status = "Escribe un importe válido igual o mayor que cero."
                else if (!validDate) status = "La fecha debe usar el formato AAAA-MM-DD."
                else {
                    incomeRecords.add(JSONObject().put("id", System.currentTimeMillis().toString()).put("source", incomeSource.trim()).put("project", incomeProject.trim()).put("amount", amount).put("date", incomeDate.trim()).put("status", incomeStatus).put("notes", incomeNotes.trim()))
                    persistIncomeRecords()
                    incomeSource = ""; incomeProject = ""; incomeAmount = ""; incomeDate = ""; incomeNotes = ""; incomeStatus = "Estimado"
                    status = "Registro de monetización guardado."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("＋ Registrar ingreso u oportunidad") }
            Text("Registros guardados (${incomeRecords.size})", fontWeight = FontWeight.SemiBold)
            if (incomeRecords.isEmpty()) Text("Todavía no hay registros. Añade una oportunidad o un pago real.", fontSize = 12.sp, color = Color.Gray)
            incomeRecords.toList().asReversed().forEach { record ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(record.optString("source"), fontWeight = FontWeight.SemiBold)
                        Text(String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", record.optDouble("amount", 0.0)) + " · " + record.optString("status"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        if (record.optString("project").isNotBlank()) Text("Proyecto: " + record.optString("project"), fontSize = 11.sp)
                        if (record.optString("date").isNotBlank()) Text("Fecha: " + record.optString("date"), fontSize = 11.sp)
                        if (record.optString("notes").isNotBlank()) Text(record.optString("notes"), fontSize = 11.sp)
                        TextButton(onClick = { incomeRecords.removeAll { it.optString("id") == record.optString("id") }; persistIncomeRecords() }) { Text("Eliminar registro") }
                    }
                }
            }
            Text("Los importes son manuales. Solo el estado «Cobrado» se suma como ingreso recibido; no hay conexión bancaria ni verificación automática de pagos.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("📊 Panel de análisis de rendimiento", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Registra cifras reales de cada publicación. Los indicadores se calculan solo con los datos que ingreses.")
            if (campaigns.isNotEmpty()) {
                var campaignMenu by remember { mutableStateOf(false) }
                val selectedCampaign = campaigns.firstOrNull { it.optString("id") == metricCampaignId } ?: campaigns.first()
                ExposedDropdownMenuBox(expanded = campaignMenu, onExpandedChange = { campaignMenu = !campaignMenu }) {
                    OutlinedTextField(selectedCampaign.optString("name"), {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Campaña") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = campaignMenu) })
                    ExposedDropdownMenu(expanded = campaignMenu, onDismissRequest = { campaignMenu = false }) {
                        campaigns.forEach { c -> DropdownMenuItem(text = { Text(c.optString("name")) }, onClick = { metricCampaignId = c.optString("id"); campaignMenu = false }) }
                    }
                }
            } else { Text("Crea una campaña para asociar registros de rendimiento.", color = Color.Gray) }
            var platformMenu by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = platformMenu, onExpandedChange = { platformMenu = !platformMenu }) {
                OutlinedTextField(metricPlatform, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Plataforma") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = platformMenu) })
                ExposedDropdownMenu(expanded = platformMenu, onDismissRequest = { platformMenu = false }) {
                    networks.forEach { name -> DropdownMenuItem(text = { Text(name) }, onClick = { metricPlatform = name; platformMenu = false }) }
                }
            }
            OutlinedTextField(metricDate, { metricDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha de medición") }, placeholder = { Text("AAAA-MM-DD") }, singleLine = true)
            OutlinedTextField(metricFormat, { metricFormat = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Formato / tipo de pieza (opcional)") }, placeholder = { Text("Reel, Short, tráiler, imagen, carrusel...") }, singleLine = true)
            OutlinedTextField(metricViews, { metricViews = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Reproducciones / vistas (número)") }, singleLine = true)
            OutlinedTextField(metricInteractions, { metricInteractions = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Interacciones (número)") }, singleLine = true)
            OutlinedTextField(metricClicks, { metricClicks = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Clics (número)") }, singleLine = true)
            OutlinedTextField(metricNotes, { metricNotes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas / origen de los datos") }, minLines = 2)
            Button(onClick = {
                val views = metricViews.toLongOrNull()
                val interactions = metricInteractions.toLongOrNull()
                val clicks = metricClicks.toLongOrNull()
                if (campaigns.isEmpty()) status = "Primero crea una campaña."
                else if (metricDate.isBlank() || views == null || interactions == null || clicks == null || views < 0 || interactions < 0 || clicks < 0) status = "Completa la fecha y usa números enteros iguales o mayores que cero."
                else {
                    val campaign = campaigns.firstOrNull { it.optString("id") == metricCampaignId } ?: campaigns.first()
                    campaignMetrics.add(JSONObject().put("id", System.currentTimeMillis().toString()).put("campaignId", campaign.optString("id")).put("campaignName", campaign.optString("name")).put("platform", metricPlatform).put("date", metricDate.trim()).put("views", views).put("interactions", interactions).put("clicks", clicks).put("format", metricFormat.trim()).put("notes", metricNotes.trim()))
                    persistCampaignMetrics()
                    metricDate = ""; metricViews = ""; metricInteractions = ""; metricClicks = ""; metricFormat = ""; metricNotes = ""
                    status = "Medición guardada. Los totales se actualizaron."
                }
            }, modifier = Modifier.fillMaxWidth(), enabled = campaigns.isNotEmpty()) { Text("Guardar medición") }
            val totalViews = campaignMetrics.sumOf { it.optLong("views", 0L) }
            val totalInteractions = campaignMetrics.sumOf { it.optLong("interactions", 0L) }
            val totalClicks = campaignMetrics.sumOf { it.optLong("clicks", 0L) }
            Text("Resumen de registros guardados", fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Vistas"); Text(totalViews.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Interacciones"); Text(totalInteractions.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Clics"); Text(totalClicks.toString(), fontWeight = FontWeight.Bold) }
            if (totalViews > 0L) Text("Tasa de interacción global: " + String.format(java.util.Locale.US, "%.2f%%", totalInteractions.toDouble() * 100.0 / totalViews.toDouble()), fontWeight = FontWeight.SemiBold)
            else Text("La tasa de interacción aparecerá cuando existan vistas registradas.", color = Color.Gray, fontSize = 12.sp)
            Text("Registros (" + campaignMetrics.size + ")", fontWeight = FontWeight.SemiBold)
            if (campaignMetrics.isEmpty()) Text("Aún no hay mediciones guardadas.", color = Color.Gray)
            campaignMetrics.toList().asReversed().forEach { metric ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(metric.optString("campaignName") + " · " + metric.optString("platform"), fontWeight = FontWeight.Bold)
                        Text("Fecha: " + metric.optString("date") + " · Formato: " + metric.optString("format").ifBlank { "Sin especificar" }, fontSize = 12.sp)
                        Text("Vistas: " + metric.optLong("views") + " · Interacciones: " + metric.optLong("interactions") + " · Clics: " + metric.optLong("clicks"), fontSize = 12.sp)
                        if (metric.optString("notes").isNotBlank()) Text(metric.optString("notes"), fontSize = 12.sp)
                        TextButton(onClick = { campaignMetrics.removeAll { it.optString("id") == metric.optString("id") }; persistCampaignMetrics() }) { Text("Eliminar medición") }
                    }
                }
            }
            Text("Las cifras son registros manuales; no se consultan estadísticas externas ni se atribuyen resultados automáticamente.", fontSize = 12.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("💡 Laboratorio de ideas y experimentos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Convierte una hipótesis en una prueba concreta. Registra qué cambiaste y qué ocurrió antes de decidir si repetirla.")
            OutlinedTextField(experimentIdea, { experimentIdea = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Idea de contenido") }, minLines = 2)
            OutlinedTextField(experimentHypothesis, { experimentHypothesis = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Hipótesis: qué esperas mejorar") }, minLines = 2)
            OutlinedTextField(experimentVariable, { experimentVariable = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Variable que probarás (gancho, portada, CTA...)") })
            OutlinedTextField(experimentResult, { experimentResult = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Resultado observado / notas") }, minLines = 2)
            Button(onClick = {
                if (experimentIdea.isBlank() || experimentHypothesis.isBlank()) status = "Completa la idea y la hipótesis para guardar el experimento."
                else {
                    contentExperiments.add(JSONObject().put("id", System.currentTimeMillis().toString()).put("idea", experimentIdea.trim()).put("hypothesis", experimentHypothesis.trim()).put("variable", experimentVariable.trim()).put("result", experimentResult.trim()).put("done", false))
                    persistContentExperiments()
                    experimentIdea = ""; experimentHypothesis = ""; experimentVariable = ""; experimentResult = ""
                    status = "Experimento guardado."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Guardar experimento") }
            Text("Experimentos guardados (" + contentExperiments.size + ")", fontWeight = FontWeight.SemiBold)
            if (contentExperiments.isEmpty()) Text("Aún no hay experimentos. Registra una primera idea.", color = Color.Gray)
            contentExperiments.toList().asReversed().forEach { experiment ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(experiment.optString("idea"), fontWeight = FontWeight.Bold)
                        Text("Hipótesis: " + experiment.optString("hypothesis"), fontSize = 12.sp)
                        if (experiment.optString("variable").isNotBlank()) Text("Variable: " + experiment.optString("variable"), fontSize = 12.sp)
                        if (experiment.optString("result").isNotBlank()) Text("Resultado: " + experiment.optString("result"), fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = experiment.optBoolean("done", false), onCheckedChange = { checked ->
                                experiment.put("done", checked)
                                val idx = contentExperiments.indexOfFirst { it.optString("id") == experiment.optString("id") }
                                if (idx >= 0) contentExperiments[idx] = JSONObject(experiment.toString())
                                persistContentExperiments()
                            })
                            Text("Prueba revisada", fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { contentExperiments.removeAll { it.optString("id") == experiment.optString("id") }; persistContentExperiments() }) { Text("Eliminar") }
                        }
                    }
                }
            }
            Text("El laboratorio no declara ganadores automáticamente: compara resultados reales y condiciones equivalentes.", fontSize = 12.sp, color = Color.Gray)
        }
    }
    var pipelineTitle by remember { mutableStateOf("") }
    var pipelineProject by remember { mutableStateOf("") }
    var pipelineType by remember { mutableStateOf("Video corto") }
    var pipelinePlatform by remember { mutableStateOf("YouTube") }
    var pipelinePriority by remember { mutableStateOf("Normal") }
    var pipelineDueDate by remember { mutableStateOf("") }
    var pipelineNotes by remember { mutableStateOf("") }
    val pipelineStages = listOf("Idea", "Guion", "Producción", "Edición", "Revisión", "Listo", "En cola", "Publicado")
    val contentPipeline = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("publishing_content_pipeline_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistContentPipeline() {
        val saved = JSONArray()
        contentPipeline.forEach { saved.put(it) }
        prefs.edit().putString("publishing_content_pipeline_v1", saved.toString()).apply()
    }
    var workTaskTitle by remember { mutableStateOf("") }
    var workTaskDeliverable by remember { mutableStateOf("") }
    var workTaskBlocker by remember { mutableStateOf("") }
    var workTaskPriority by remember { mutableStateOf("Normal") }
    val workTaskStatuses = listOf("Pendiente", "En curso", "Bloqueada", "Terminada")
    val workTasks = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("publishing_work_tasks_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistWorkTasks() {
        val saved = JSONArray()
        workTasks.forEach { saved.put(it) }
        prefs.edit().putString("publishing_work_tasks_v1", saved.toString()).apply()
    }

    val independentProductions = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("cine_productions_library_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var workTaskProject by remember { mutableStateOf("General / sin asignar") }
    var workTaskAssignee by remember { mutableStateOf("") }
    var workTaskDueDate by remember { mutableStateOf("") }
    val todayForTasks = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    val workTaskProjectOptions = remember(independentProductions.size) {
        (listOf("General / sin asignar") + independentProductions.map { it.optString("title").trim() }.filter { it.isNotBlank() }).distinct()
    }
    val dashboardOpenTasks = workTasks.count { it.optString("status") != "Terminada" }
    val dashboardBlockedTasks = workTasks.count { it.optString("status") == "Bloqueada" }
    val dashboardCompletedTasks = workTasks.count { it.optString("status") == "Terminada" }
    val dashboardPublishedPieces = contentPipeline.count { it.optString("stage") == "Publicado" }
    val dashboardPendingPieces = contentPipeline.count { it.optString("stage") != "Publicado" }
    val dashboardPublishedPosts = queue.count { it.optString("status").startsWith("Publicada") }
    val dashboardPendingPosts = queue.count { !it.optString("status").startsWith("Publicada") }
    val dashboardStepTotal = campaigns.sumOf { campaign ->
        val steps = campaign.optJSONArray("steps") ?: JSONArray()
        steps.length()
    }
    val dashboardStepDone = campaigns.sumOf { campaign ->
        val steps = campaign.optJSONArray("steps") ?: JSONArray()
        (0 until steps.length()).count { steps.optJSONObject(it)?.optBoolean("done", false) == true }
    }
    val dashboardViews = campaignMetrics.sumOf { it.optLong("views", 0L) }
    val dashboardInteractions = campaignMetrics.sumOf { it.optLong("interactions", 0L) }
    val dashboardClicks = campaignMetrics.sumOf { it.optLong("clicks", 0L) }
    val dashboardOverdue = workTasks.count { it.optString("status") != "Terminada" && it.optString("dueDate").matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && it.optString("dueDate") < todayForTasks } +
        contentPipeline.count { it.optString("stage") != "Publicado" && it.optString("dueDate").matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && it.optString("dueDate") < todayForTasks }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("📊 Panel de control general", fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Text("Resumen de producción, campañas, contenido y rendimiento registrado. Los indicadores se calculan con los datos guardados en el dispositivo.", fontSize = 12.sp, color = Color.Gray)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(independentProductions.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Películas y series", fontSize = 10.sp, color = Color.Gray)
                }
                Column(Modifier.weight(1f)) {
                    Text(campaigns.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Campañas", fontSize = 10.sp, color = Color.Gray)
                }
                Column(Modifier.weight(1f)) {
                    Text(if (dashboardStepTotal == 0) "0%" else String.format(java.util.Locale.US, "%.0f%%", dashboardStepDone.toDouble() * 100.0 / dashboardStepTotal.toDouble()), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Avance campañas", fontSize = 10.sp, color = Color.Gray)
                }
            }
            Divider()
            Text("Estado operativo", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Tareas abiertas"); Text(dashboardOpenTasks.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Tareas bloqueadas"); Text(dashboardBlockedTasks.toString(), fontWeight = FontWeight.Bold, color = if (dashboardBlockedTasks > 0) Color(0xFFB3261E) else Color.Unspecified) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Tareas terminadas"); Text(dashboardCompletedTasks.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Piezas pendientes / publicadas"); Text("$dashboardPendingPieces / $dashboardPublishedPieces", fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Publicaciones pendientes / registradas"); Text("$dashboardPendingPosts / $dashboardPublishedPosts", fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Entregas vencidas"); Text(dashboardOverdue.toString(), fontWeight = FontWeight.Bold, color = if (dashboardOverdue > 0) Color(0xFFB3261E) else Color.Unspecified) }
            Divider()
            Text("Rendimiento registrado", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Vistas"); Text(dashboardViews.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Interacciones"); Text(dashboardInteractions.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Clics"); Text(dashboardClicks.toString(), fontWeight = FontWeight.Bold) }
            if (dashboardViews > 0L) {
                Text("Interacción sobre vistas: " + String.format(java.util.Locale.US, "%.2f%%", dashboardInteractions.toDouble() * 100.0 / dashboardViews.toDouble()), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            } else {
                Text("Añade mediciones reales en el panel de análisis para calcular el rendimiento.", fontSize = 11.sp, color = Color.Gray)
            }
            Divider()
            Text("Monetización", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text("Sin ingresos verificados registrados. No se estiman ganancias ni se conectan cuentas externas desde este panel.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Centro de control de producciones", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Vista conjunta de producciones audiovisuales, episodios y piezas para redes. Cada producción guardada conserva su propia ficha.", fontSize = 12.sp, color = Color.Gray)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(independentProductions.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Producciones guardadas", fontSize = 11.sp, color = Color.Gray)
                }
                Column(Modifier.weight(1f)) {
                    Text(contentPipeline.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Piezas en el tablero", fontSize = 11.sp, color = Color.Gray)
                }
                Column(Modifier.weight(1f)) {
                    Text(queue.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("En cola editorial", fontSize = 11.sp, color = Color.Gray)
                }
            }
            Divider()
            val expandedProductionIds = remember { mutableStateMapOf<String, Boolean>() }
            Text("Películas y miniseries", fontWeight = FontWeight.SemiBold)
            if (independentProductions.isEmpty()) {
                Text("Todavía no hay producciones guardadas. Guarda una desde Cine IA Studio para que aparezca aquí.", fontSize = 12.sp, color = Color.Gray)
            } else {
                independentProductions.toList().sortedBy { it.optString("title").lowercase() }.forEach { entry ->
                    val data = entry.optJSONObject("data") ?: JSONObject()
                    val entryId = entry.optString("title")
                    val isExpanded = expandedProductionIds[entryId] == true
                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(entry.optString("title", "Producción sin título"), fontWeight = FontWeight.SemiBold)
                        Text(listOf(data.optString("formatType"), data.optString("genre"), data.optString("episodes")).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Ficha guardada" }, fontSize = 11.sp, color = Color.Gray)
                        TextButton(onClick = { expandedProductionIds[entryId] = !isExpanded }) {
                            Text(if (isExpanded) "Ocultar ficha" else "Consultar ficha y progreso")
                        }
                        if (isExpanded) {
                            val stageProgress = data.optJSONObject("stageProgress") ?: JSONObject()
                            val stageKeys = stageProgress.keys().asSequence().toList()
                            val completedCount = stageKeys.count { stageProgress.optBoolean(it, false) }
                            Text("Etapas completadas: $completedCount de ${stageKeys.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("Materiales guardados: ${data.optJSONObject("artifacts")?.length() ?: 0}", fontSize = 12.sp)
                            val productionTasks = workTasks.filter { it.optString("project").equals(entry.optString("title"), ignoreCase = true) }
                            val productionDone = productionTasks.count { it.optString("status") == "Terminada" }
                            val productionBlocked = productionTasks.count { it.optString("status") == "Bloqueada" }
                            Text("Tareas vinculadas: ${productionTasks.size} · $productionDone terminadas · $productionBlocked bloqueadas", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            productionTasks.forEach { linkedTask ->
                                Text("• ${linkedTask.optString("title")} — ${linkedTask.optString("status")} · ${linkedTask.optString("priority", "Normal")}", fontSize = 11.sp)
                                if (linkedTask.optString("assignee").isNotBlank()) Text("  Responsable: ${linkedTask.optString("assignee")}", fontSize = 11.sp)
                                if (linkedTask.optString("dueDate").isNotBlank()) Text("  Fecha límite: ${linkedTask.optString("dueDate")}", fontSize = 11.sp)
                                if (linkedTask.optString("blocker").isNotBlank()) Text("  Bloqueo: ${linkedTask.optString("blocker")}", fontSize = 11.sp, color = Color(0xFF8A4B00))
                            }
                            listOf(
                                "Sinopsis" to "premise",
                                "Personajes" to "characters",
                                "Enfoque del episodio" to "episodeFocus",
                                "Plan de producción" to "productionPlan",
                                "Calendario de rodaje" to "shootingCalendar",
                                "Presupuesto" to "budgetLimit"
                            ).forEach { (label, key) ->
                                val value = data.optString(key)
                                if (value.isNotBlank()) Text("$label: $value", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            Divider()
            Text("Episodios y contenido para redes", fontWeight = FontWeight.SemiBold)
            if (contentPipeline.isEmpty()) {
                Text("No hay piezas planificadas todavía.", fontSize = 12.sp, color = Color.Gray)
            } else {
                contentPipeline.toList().groupBy { it.optString("project").ifBlank { "Sin proyecto asignado" } }.toSortedMap().forEach { (projectName, pieces) ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(projectName, fontWeight = FontWeight.SemiBold)
                        pieces.forEach { piece ->
                            Text("• ${piece.optString("title")} — ${piece.optString("type")} · ${piece.optString("platform")} · ${piece.optString("stage")}", fontSize = 11.sp)
                        }
                    }
                }
            }
            Text("Este panel es de consulta: no fusiona, renombra ni modifica las fichas originales. Los estados se actualizan en sus respectivos módulos.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    val calendarEvents = mutableListOf<JSONObject>().apply {
            workTasks.forEach { item ->
                val date = item.optString("dueDate").trim()
                if (date.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && item.optString("status") != "Terminada") {
                    add(JSONObject().apply {
                        put("date", date); put("title", item.optString("title"))
                        put("kind", "Entrega de tarea"); put("project", item.optString("project").ifBlank { "General / sin asignar" })
                        put("detail", listOf(item.optString("status"), item.optString("assignee")).filter { it.isNotBlank() }.joinToString(" · "))
                    })
                }
            }
            contentPipeline.forEach { item ->
                val date = item.optString("dueDate").trim()
                if (date.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && item.optString("stage") != "Publicado") {
                    add(JSONObject().apply {
                        put("date", date); put("title", item.optString("title"))
                        put("kind", "Entrega de contenido"); put("project", item.optString("project").ifBlank { "Sin proyecto asignado" })
                        put("detail", item.optString("stage"))
                    })
                }
            }
            queue.forEach { item ->
                val date = item.optString("scheduledAt").trim().take(10)
                if (date.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && !item.optString("status").startsWith("Publicada")) {
                    add(JSONObject().apply {
                        put("date", date); put("title", item.optString("title"))
                        put("kind", "Publicación programada"); put("project", "Distribución")
                        put("detail", item.optString("platforms").let { platforms ->
                            if (platforms.startsWith("[")) runCatching { JSONArray(platforms).let { arr -> (0 until arr.length()).joinToString(", ") { idx -> arr.optString(idx) } } }.getOrDefault("")
                            else platforms
                        })
                    })
                }
            }
    }.sortedBy { it.optString("date") }
    var calendarViewMode by remember { mutableStateOf("Mes") }
    var calendarAnchorDate by remember { mutableStateOf(todayForTasks) }
    var selectedCalendarDate by remember { mutableStateOf(todayForTasks) }
    var notificationFilter by remember { mutableStateOf("Todas") }
    val calendarParser = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    calendarParser.isLenient = false
    val anchorCalendar = java.util.Calendar.getInstance().apply {
        time = runCatching { calendarParser.parse(calendarAnchorDate) }.getOrNull() ?: java.util.Date()
    }
    val monthCalendar = (anchorCalendar.clone() as java.util.Calendar).apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
    }
    val monthFirstOffset = (monthCalendar.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
    val daysInMonth = monthCalendar.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
    val monthCells = (0 until 42).map { index ->
        val day = index - monthFirstOffset + 1
        if (day in 1..daysInMonth) day else null
    }
    val weekStart = (anchorCalendar.clone() as java.util.Calendar).apply {
        val mondayOffset = (get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
        add(java.util.Calendar.DAY_OF_MONTH, -mondayOffset)
    }
    val visibleWeekDates = (0..6).map { offset ->
        (weekStart.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_MONTH, offset) }.time
    }
    fun calendarDateString(date: java.util.Date): String = calendarParser.format(date)
    fun calendarDateForDay(day: Int): String = calendarDateString(
        (monthCalendar.clone() as java.util.Calendar).apply { set(java.util.Calendar.DAY_OF_MONTH, day) }.time
    )
    fun calendarMove(amount: Int) {
        val next = (anchorCalendar.clone() as java.util.Calendar).apply {
            add(if (calendarViewMode == "Mes") java.util.Calendar.MONTH else java.util.Calendar.DAY_OF_MONTH, if (calendarViewMode == "Mes") amount else amount * 7)
        }
        calendarAnchorDate = calendarDateString(next.time)
        selectedCalendarDate = calendarAnchorDate
    }
    val monthTitle = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale("es", "MX")).format(monthCalendar.time)
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale("es", "MX")) else it.toString() }
    val eventsForSelectedDate = calendarEvents.filter { it.optString("date") == selectedCalendarDate }
    val alertHorizonDate = (runCatching { calendarParser.parse(todayForTasks) }.getOrNull()?.let { parsed ->
        java.util.Calendar.getInstance().apply { time = parsed; add(java.util.Calendar.DAY_OF_MONTH, 7) }.time
    } ?: java.util.Date()).let { calendarDateString(it) }
    val overdueAlertEvents = calendarEvents.filter { it.optString("date") < todayForTasks }
    val todayAlertEvents = calendarEvents.filter { it.optString("date") == todayForTasks }
    val upcomingAlertEvents = calendarEvents.filter { it.optString("date") > todayForTasks && it.optString("date") <= alertHorizonDate }
        .sortedBy { it.optString("date") }
    val alertPreviewEvents = (overdueAlertEvents.sortedBy { it.optString("date") } + todayAlertEvents + upcomingAlertEvents).take(5)
    val centerNotifications = calendarEvents.sortedWith(compareBy<JSONObject>({
        when { it.optString("date") < todayForTasks -> 0; it.optString("date") == todayForTasks -> 1; it.optString("date") <= alertHorizonDate -> 2; else -> 3 }
    }, { it.optString("date") }))
    val filteredNotifications = centerNotifications.filter { event ->
        when (notificationFilter) {
            "Atrasadas" -> event.optString("date") < todayForTasks
            "Hoy" -> event.optString("date") == todayForTasks
            "Próximas" -> event.optString("date") > todayForTasks && event.optString("date") <= alertHorizonDate
            else -> true
        }
    }
    val taskNotificationCount = centerNotifications.count { it.optString("kind") == "Entrega de tarea" }
    val contentNotificationCount = centerNotifications.count { it.optString("kind") == "Entrega de contenido" }
    val postNotificationCount = centerNotifications.count { it.optString("kind") == "Publicación programada" }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("📅 Agenda general de producción", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Reúne fechas límite de tareas, entregas del plan de contenido y publicaciones programadas. Cada dato se sigue editando en su módulo original.", fontSize = 12.sp, color = Color.Gray)
            val overdueEvents = calendarEvents.count { it.optString("date") < todayForTasks }
            val todayEvents = calendarEvents.count { it.optString("date") == todayForTasks }
            Text("${calendarEvents.size} evento(s) pendiente(s) · $todayEvents para hoy · $overdueEvents vencido(s)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("🔔 Alertas inteligentes", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Vencidas: ${overdueAlertEvents.size} · Hoy: ${todayAlertEvents.size} · Próximos 7 días: ${upcomingAlertEvents.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    if (alertPreviewEvents.isEmpty()) {
                        Text("No hay entregas atrasadas ni fechas próximas en este momento.", fontSize = 11.sp, color = Color.Gray)
                    } else {
                        alertPreviewEvents.forEach { alert ->
                            val date = alert.optString("date")
                            val alertLabel = when { date < todayForTasks -> "ATRASADO"; date == todayForTasks -> "HOY"; else -> "PRÓXIMO" }
                            val alertColor = when (alertLabel) { "ATRASADO" -> Color(0xFFB3261E); "HOY" -> Color(0xFF9A6700); else -> Color(0xFF246B45) }
                            Text("$alertLabel · $date · ${alert.optString("title").ifBlank { "Evento sin título" }}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = alertColor)
                            Text("${alert.optString("kind")} · ${alert.optString("project")}", fontSize = 10.sp, color = Color.Gray)
                        }
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("📬 Centro de notificaciones", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Avisos reunidos de tareas, contenido y publicaciones. Los cambios se realizan en cada módulo de origen.", fontSize = 11.sp, color = Color.Gray)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column { Text("$taskNotificationCount", fontWeight = FontWeight.Bold); Text("Tareas", fontSize = 10.sp, color = Color.Gray) }
                        Column { Text("$contentNotificationCount", fontWeight = FontWeight.Bold); Text("Contenido", fontSize = 10.sp, color = Color.Gray) }
                        Column { Text("$postNotificationCount", fontWeight = FontWeight.Bold); Text("Publicaciones", fontSize = 10.sp, color = Color.Gray) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Todas", "Atrasadas", "Hoy", "Próximas").forEach { filter ->
                            if (notificationFilter == filter) {
                                Button(onClick = { notificationFilter = filter }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)) { Text(filter, fontSize = 9.sp, maxLines = 1) }
                            } else {
                                OutlinedButton(onClick = { notificationFilter = filter }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)) { Text(filter, fontSize = 9.sp, maxLines = 1) }
                            }
                        }
                    }
                    if (filteredNotifications.isEmpty()) {
                        Text("No hay notificaciones en esta categoría.", fontSize = 11.sp, color = Color.Gray)
                    } else {
                        filteredNotifications.take(12).forEach { notice ->
                            val noticeDate = notice.optString("date")
                            val noticeLabel = when {
                                noticeDate < todayForTasks -> "ATRASADA"
                                noticeDate == todayForTasks -> "HOY"
                                noticeDate <= alertHorizonDate -> "PRÓXIMA"
                                else -> "PROGRAMADA"
                            }
                            val noticeColor = when (noticeLabel) {
                                "ATRASADA" -> Color(0xFFB3261E)
                                "HOY" -> Color(0xFF9A6700)
                                "PRÓXIMA" -> Color(0xFF246B45)
                                else -> Color.Gray
                            }
                            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("$noticeLabel · $noticeDate · ${notice.optString("title").ifBlank { "Evento sin título" }}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = noticeColor)
                                Text("${notice.optString("kind")} · ${notice.optString("project")}", fontSize = 10.sp, color = Color.Gray)
                            }
                            Divider(color = Color.LightGray.copy(alpha = 0.35f))
                        }
                        if (filteredNotifications.size > 12) Text("Se muestran 12 de ${filteredNotifications.size} avisos. Consulta el calendario para ver el resto.", fontSize = 10.sp, color = Color.Gray)
                    }
                    Text("Seguimiento: ${overdueAlertEvents.size} atrasadas · ${todayAlertEvents.size} para hoy · ${upcomingAlertEvents.size} próximas en 7 días", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("Mes", "Semana").forEach { mode ->
                    if (calendarViewMode == mode) {
                        Button(onClick = { calendarViewMode = mode; calendarAnchorDate = selectedCalendarDate }, modifier = Modifier.weight(1f)) { Text(mode) }
                    } else {
                        OutlinedButton(onClick = { calendarViewMode = mode; calendarAnchorDate = selectedCalendarDate }, modifier = Modifier.weight(1f)) { Text(mode) }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OutlinedButton(onClick = { calendarMove(-1) }) { Text("‹ Anterior") }
                Text(if (calendarViewMode == "Mes") monthTitle else {
                    val first = visibleWeekDates.first()
                    val last = visibleWeekDates.last()
                    "${java.text.SimpleDateFormat("dd MMM", java.util.Locale("es", "MX")).format(first)} – ${java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale("es", "MX")).format(last)}"
                }, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                OutlinedButton(onClick = { calendarMove(1) }) { Text("Siguiente ›") }
            }
            if (calendarEvents.isEmpty()) {
                Text("Todavía no hay fechas válidas. Añade fechas con formato AAAA-MM-DD en tareas, piezas o publicaciones programadas.", fontSize = 12.sp, color = Color.Gray)
            } else if (calendarViewMode == "Mes") {
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf("L", "M", "X", "J", "V", "S", "D").forEach { day ->
                        Text(day, modifier = Modifier.weight(1f), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                    }
                }
                monthCells.chunked(7).forEach { week ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        week.forEach { day ->
                            if (day == null) {
                                Box(Modifier.weight(1f).height(48.dp))
                            } else {
                                val date = calendarDateForDay(day)
                                val count = calendarEvents.count { it.optString("date") == date }
                                val isSelected = selectedCalendarDate == date
                                OutlinedButton(
                                    onClick = { selectedCalendarDate = date },
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    contentPadding = PaddingValues(1.dp),
                                    colors = if (isSelected) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ButtonDefaults.outlinedButtonColors()
                                ) {
                                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Text(day.toString(), fontSize = 12.sp, fontWeight = if (date == todayForTasks) FontWeight.Bold else FontWeight.Normal)
                                        if (count > 0) Text("·$count", fontSize = 9.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                visibleWeekDates.forEach { dateValue ->
                    val date = calendarDateString(dateValue)
                    val dayEvents = calendarEvents.filter { it.optString("date") == date }
                    OutlinedButton(
                        onClick = { selectedCalendarDate = date },
                        modifier = Modifier.fillMaxWidth(),
                        colors = if (selectedCalendarDate == date) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ButtonDefaults.outlinedButtonColors()
                    ) {
                        Text("${java.text.SimpleDateFormat("EEEE dd MMM", java.util.Locale("es", "MX")).format(dateValue)} · ${dayEvents.size} evento(s)", modifier = Modifier.fillMaxWidth(), fontSize = 12.sp)
                    }
                }
            }
            Divider()
            Text("Detalle del $selectedCalendarDate", fontWeight = FontWeight.SemiBold)
            if (eventsForSelectedDate.isEmpty()) {
                Text("Sin eventos para esta fecha.", fontSize = 12.sp, color = Color.Gray)
            } else {
                eventsForSelectedDate.forEach { event ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val eventDate = event.optString("date")
                        val eventStatus = when { eventDate < todayForTasks -> "ATRASADO"; eventDate == todayForTasks -> "VENCE HOY"; eventDate <= alertHorizonDate -> "PRÓXIMO"; else -> "PROGRAMADO" }
                        val eventStatusColor = when (eventStatus) { "ATRASADO" -> Color(0xFFB3261E); "VENCE HOY" -> Color(0xFF9A6700); "PRÓXIMO" -> Color(0xFF246B45); else -> Color.Gray }
                        Text("${event.optString("title").ifBlank { "Evento sin título" }} · $eventStatus", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = eventStatusColor)
                        Text("${event.optString("kind")} · ${event.optString("project")}", fontSize = 11.sp, color = Color.Gray)
                        if (event.optString("detail").isNotBlank()) Text(event.optString("detail"), fontSize = 11.sp, color = Color.Gray)
                    }
                }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("🧭 Planificador inteligente de producción", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Organiza cada pieza desde la idea hasta su publicación. Los registros se guardan localmente.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(pipelineTitle, { pipelineTitle = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Idea o pieza de contenido") }, singleLine = true)
            OutlinedTextField(pipelineProject, { pipelineProject = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto o producción") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var typeMenu by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { typeMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(pipelineType, maxLines = 1) }
                    DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                        listOf("Video corto", "Episodio", "Tráiler", "Detrás de cámaras", "Miniatura", "Publicación", "Otro").forEach { option ->
                            DropdownMenuItem(text = { Text(option) }, onClick = { pipelineType = option; typeMenu = false })
                        }
                    }
                }
                var platformMenu by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { platformMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(pipelinePlatform) }
                    DropdownMenu(expanded = platformMenu, onDismissRequest = { platformMenu = false }) {
                        networks.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { pipelinePlatform = option; platformMenu = false }) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var priorityMenu by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { priorityMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Prioridad: $pipelinePriority", maxLines = 1) }
                    DropdownMenu(expanded = priorityMenu, onDismissRequest = { priorityMenu = false }) {
                        listOf("Alta", "Normal", "Baja").forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { pipelinePriority = option; priorityMenu = false }) }
                    }
                }
                OutlinedTextField(pipelineDueDate, { pipelineDueDate = it }, modifier = Modifier.weight(1f), label = { Text("Fecha (opcional)") }, singleLine = true, placeholder = { Text("AAAA-MM-DD") })
            }
            OutlinedTextField(pipelineNotes, { pipelineNotes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Recursos, dependencias y notas") }, minLines = 2)
            Button(onClick = {
                if (pipelineTitle.isBlank()) {
                    status = "Escribe una idea o pieza antes de guardarla."
                } else {
                    contentPipeline.add(JSONObject().apply {
                        put("id", java.util.UUID.randomUUID().toString())
                        put("title", pipelineTitle.trim()); put("project", pipelineProject.trim())
                        put("type", pipelineType); put("platform", pipelinePlatform)
                        put("priority", pipelinePriority); put("dueDate", pipelineDueDate.trim())
                        put("notes", pipelineNotes.trim()); put("stage", "Idea")
                    })
                    persistContentPipeline()
                    pipelineTitle = ""; pipelineProject = ""; pipelineDueDate = ""; pipelineNotes = ""
                    status = "Pieza añadida al plan de producción."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Añadir al plan") }
            Text("Tablero de producción · ${contentPipeline.size} pieza(s)", fontWeight = FontWeight.SemiBold)
            if (contentPipeline.isEmpty()) Text("Todavía no hay piezas. Añade una idea para iniciar el flujo.", color = Color.Gray, fontSize = 12.sp)
            contentPipeline.toList().asReversed().forEach { item ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(item.optString("title"), fontWeight = FontWeight.Bold)
                        Text(listOf(item.optString("project"), item.optString("type"), item.optString("platform"), "Prioridad ${item.optString("priority")}").filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.sp, color = Color.Gray)
                        if (item.optString("dueDate").isNotBlank()) Text("Fecha objetivo: ${item.optString("dueDate")}", fontSize = 12.sp)
                        if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp)
                        var stageMenu by remember(item.optString("id")) { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                OutlinedButton(onClick = { stageMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Etapa: ${item.optString("stage")}", maxLines = 1) }
                                DropdownMenu(expanded = stageMenu, onDismissRequest = { stageMenu = false }) {
                                    pipelineStages.forEach { stage ->
                                        DropdownMenuItem(text = { Text(stage) }, onClick = {
                                            item.put("stage", stage)
                                            val index = contentPipeline.indexOfFirst { it.optString("id") == item.optString("id") }
                                            if (index >= 0) contentPipeline[index] = JSONObject(item.toString())
                                            persistContentPipeline(); stageMenu = false
                                        })
                                    }
                                }
                            }
                            TextButton(onClick = { contentPipeline.removeAll { it.optString("id") == item.optString("id") }; persistContentPipeline() }) { Text("Eliminar") }
                        }
                    }
                }
            }
            Text("El estado solo cambia cuando lo actualizas; añadir una pieza no significa que esté producida ni publicada.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val totalItems = contentPipeline.size
            val finishedItems = contentPipeline.count { it.optString("stage") == "Publicado" }
            val totalTasks = workTasks.size
            val completedTasks = workTasks.count { it.optString("status") == "Terminada" }
            val blockedTasks = workTasks.count { it.optString("status") == "Bloqueada" || it.optString("blocker").isNotBlank() && it.optString("status") != "Terminada" }
            val activeTasks = workTasks.count { it.optString("status") == "En curso" }
            val completion = if (totalTasks == 0) 0 else (completedTasks * 100 / totalTasks)
            Text("Panel de avance general", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Contenido: $totalItems pieza(s) · $finishedItems publicada(s)")
            Text("Tareas: $totalTasks · $completedTasks terminada(s) · $activeTasks en curso · $blockedTasks bloqueada(s)")
            Text("Avance de tareas verificadas: $completion%")
            LinearProgressIndicator(progress = if (totalTasks == 0) 0f else completedTasks.toFloat() / totalTasks.toFloat(), modifier = Modifier.fillMaxWidth())
            Text("El porcentaje solo cuenta tareas que marcaste como terminadas; las piezas publicadas se cuentan por separado.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Lista operativa, entregables y bloqueos", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Convierte el plan en acciones concretas y registra qué impide avanzar.", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(workTaskTitle, { workTaskTitle = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Tarea concreta") }, singleLine = true)
            OutlinedTextField(workTaskDeliverable, { workTaskDeliverable = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Entregable o criterio de terminado") }, minLines = 2)
            OutlinedTextField(workTaskBlocker, { workTaskBlocker = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Bloqueo o dependencia (opcional)") }, minLines = 2)
            OutlinedTextField(workTaskAssignee, { workTaskAssignee = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Responsable (opcional)") }, singleLine = true)
            OutlinedTextField(workTaskDueDate, { workTaskDueDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha límite (AAAA-MM-DD, opcional)") }, singleLine = true)
            var newProjectMenu by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { newProjectMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Producción vinculada: $workTaskProject", maxLines = 1)
                }
                DropdownMenu(expanded = newProjectMenu, onDismissRequest = { newProjectMenu = false }) {
                    workTaskProjectOptions.forEach { projectName ->
                        DropdownMenuItem(text = { Text(projectName) }, onClick = {
                            workTaskProject = projectName
                            newProjectMenu = false
                        })
                    }
                }
            }
            var newPriorityMenu by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { newPriorityMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Prioridad de la tarea: $workTaskPriority") }
                DropdownMenu(expanded = newPriorityMenu, onDismissRequest = { newPriorityMenu = false }) {
                    listOf("Alta", "Normal", "Baja").forEach { value ->
                        DropdownMenuItem(text = { Text(value) }, onClick = { workTaskPriority = value; newPriorityMenu = false })
                    }
                }
            }
            Button(onClick = {
                if (workTaskTitle.isBlank()) {
                    status = "Escribe una tarea antes de guardarla."
                } else {
                    workTasks.add(JSONObject().apply {
                        put("id", java.util.UUID.randomUUID().toString())
                        put("title", workTaskTitle.trim())
                        put("deliverable", workTaskDeliverable.trim())
                        put("blocker", workTaskBlocker.trim())
                        put("project", workTaskProject)
                        put("assignee", workTaskAssignee.trim())
                        put("dueDate", workTaskDueDate.trim())
                        put("priority", workTaskPriority)
                        put("status", if (workTaskBlocker.isBlank()) "Pendiente" else "Bloqueada")
                    })
                    persistWorkTasks()
                    workTaskTitle = ""; workTaskDeliverable = ""; workTaskBlocker = ""
                    workTaskProject = "General / sin asignar"
                    workTaskAssignee = ""; workTaskDueDate = ""
                    status = "Tarea operativa guardada."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Añadir tarea operativa") }
            Text("Seguimiento · ${workTasks.size} tarea(s)", fontWeight = FontWeight.SemiBold)
            if (workTasks.isEmpty()) Text("No hay tareas operativas registradas.", fontSize = 12.sp, color = Color.Gray)
            workTasks.toList().sortedWith(compareBy<JSONObject> { if (it.optString("status") == "Bloqueada" || it.optString("blocker").isNotBlank() && it.optString("status") != "Terminada") 0 else 1 }.thenBy { when (it.optString("priority")) { "Alta" -> 0; "Normal" -> 1; else -> 2 } }).forEach { taskItem ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceBg), shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(taskItem.optString("title"), fontWeight = FontWeight.SemiBold)
                        Text("Producción: ${taskItem.optString("project").ifBlank { "General / sin asignar" }}", fontSize = 11.sp, color = Color.Gray)
                        if (taskItem.optString("assignee").isNotBlank()) Text("Responsable: ${taskItem.optString("assignee")}", fontSize = 12.sp)
                        val taskDueDate = taskItem.optString("dueDate")
                        if (taskDueDate.isNotBlank()) {
                            val isOverdue = taskDueDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && taskDueDate < todayForTasks && taskItem.optString("status") != "Terminada"
                            Text("Fecha límite: $taskDueDate" + if (isOverdue) " · ATRASADA" else "", fontSize = 12.sp, color = if (isOverdue) Color(0xFFB3261E) else Color.Gray, fontWeight = if (isOverdue) FontWeight.Bold else FontWeight.Normal)
                        }
                        Text("Prioridad: ${taskItem.optString("priority", "Normal")}", fontSize = 11.sp, color = if (taskItem.optString("priority") == "Alta") Color(0xFF9C3B20) else Color.Gray)
                        if (taskItem.optString("deliverable").isNotBlank()) Text("Entregable: ${taskItem.optString("deliverable")}", fontSize = 12.sp)
                        if (taskItem.optString("blocker").isNotBlank()) Text("Bloqueo: ${taskItem.optString("blocker")}", fontSize = 12.sp, color = Color(0xFF8A4B00))
                        var taskStatusMenu by remember(taskItem.optString("id")) { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                OutlinedButton(onClick = { taskStatusMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: ${taskItem.optString("status")}", maxLines = 1) }
                                DropdownMenu(expanded = taskStatusMenu, onDismissRequest = { taskStatusMenu = false }) {
                                    workTaskStatuses.forEach { nextStatus ->
                                        DropdownMenuItem(text = { Text(nextStatus) }, onClick = {
                                            taskItem.put("status", nextStatus)
                                            val idx = workTasks.indexOfFirst { it.optString("id") == taskItem.optString("id") }
                                            if (idx >= 0) workTasks[idx] = JSONObject(taskItem.toString())
                                            persistWorkTasks(); taskStatusMenu = false
                                        })
                                    }
                                }
                            }
                            TextButton(onClick = { workTasks.removeAll { it.optString("id") == taskItem.optString("id") }; persistWorkTasks() }) { Text("Eliminar") }
                        }
                    }
                }
            }
            Text("Marca una tarea como terminada solo después de comprobar el entregable. Los bloqueos se registran manualmente.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Guía rápida de adaptación por plataforma", fontWeight = FontWeight.Bold)
            Text("YouTube · Prioriza título descriptivo, miniatura legible, descripción y capítulos cuando correspondan.")
            Text("Instagram · Revisa portada del Reel, encuadre vertical, subtítulos y una descripción fácil de leer.")
            Text("TikTok · Abre con el momento más atractivo, usa texto en pantalla y conserva el contenido dentro de zonas seguras.")
            Text("Facebook · Da contexto al compartir, añade una pregunta o conversación y comprueba la vista previa.")
            Text("X · Ve al punto, coloca el mensaje principal primero y comprueba que enlaces y etiquetas no resten claridad.")
            Text("Las sugerencias son orientativas; verifica requisitos, dimensiones y políticas vigentes antes de exportar.")
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Revisión antes de publicar", fontWeight = FontWeight.Bold)
            Text("• Verifica derechos de música, imágenes, voces, logos y material de terceros.")
            Text("• Adapta proporción, duración, subtítulos, texto alternativo y zona segura.")
            Text("• Revisa enlaces, ortografía, CTA, audiencia y posibles spoilers.")
            Text("• Registra métricas solo cuando la plataforma las muestre; no se inventan resultados.")
            Text("La cola es local. No envía contenido a redes ni programa tareas del sistema.")
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiTeamScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var backendUrl by remember { mutableStateOf(prefs.getString("gemini_backend_url", "") ?: "") }
    var backendToken by remember { mutableStateOf(runCatching { BackendTokenStore.getOrMigrate(context, prefs) }.getOrDefault(prefs.getString("gemini_backend_token", "") ?: "")) }
    var engineName by remember { mutableStateOf(prefs.getString("ai_engine", "AUTO") ?: "AUTO") }
    var allowOpenAiFallback by remember { mutableStateOf(prefs.getBoolean("ai_allow_openai_fallback", false)) }
    val engine = AiEngine.values().firstOrNull { it.name == engineName } ?: AiEngine.AUTO
    var task by remember { mutableStateOf(AiTask.GENERAL) }
    var taskMenu by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf("Ayúdame a mejorar Creador IA 360 con propuestas gratuitas y seguras.") }
    var answer by remember { mutableStateOf("") }
    val history = remember { mutableStateListOf<AiConversationTurn>().apply { addAll(readAiHistory(context)) } }
    var useMemory by remember { mutableStateOf(prefs.getBoolean("ai_use_memory", true)) }
    var status by remember { mutableStateOf("Elige Automático, Gemini, ChatGPT (API) o Local. Automático usa Gemini y recurre a ayuda local si falla.") }
    var loading by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var engineMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    ModuleHeader("🤖 Centro de motores IA", "Un punto de entrada para seleccionar Gemini, ChatGPT mediante OpenAI o ayuda local.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Memoria de trabajo", fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Usar memoria de contexto", fontWeight = FontWeight.SemiBold)
                    Text("Conserva hasta $AI_HISTORY_LIMIT intercambios en este teléfono. Desactiva para no añadir ni enviar contexto; usa Borrar memoria para eliminarlos.", fontSize = 12.sp, color = Color.Gray)
                }
                Switch(checked = useMemory, onCheckedChange = { useMemory = it; prefs.edit().putBoolean("ai_use_memory", it).apply() })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${history.size} intercambio(s) guardado(s)", fontSize = 12.sp, color = Color.Gray)
                TextButton(onClick = { history.clear(); writeAiHistory(context, history); status = "Memoria de trabajo borrada de este dispositivo." }) { Text("Borrar memoria") }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Motor de trabajo", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Orquestador de tareas", fontWeight = FontWeight.SemiBold)
            ExposedDropdownMenuBox(expanded = taskMenu, onExpandedChange = { taskMenu = !taskMenu }) {
                OutlinedTextField(value = task.title, onValueChange = {}, readOnly = true,
                    modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Tipo de trabajo") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(taskMenu) })
                ExposedDropdownMenu(expanded = taskMenu, onDismissRequest = { taskMenu = false }) {
                    AiTask.values().forEach { option ->
                        DropdownMenuItem(text = { Text(option.title) }, onClick = { task = option; taskMenu = false })
                    }
                }
            }
            Text("Cada módulo usa instrucciones especializadas y el mismo enrutador central.", fontSize = 12.sp, color = Color.Gray)
            ExposedDropdownMenuBox(expanded = engineMenu, onExpandedChange = { engineMenu = !engineMenu }) {
                OutlinedTextField(value = engine.label, onValueChange = {}, readOnly = true,
                    modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Seleccionar motor") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(engineMenu) })
                ExposedDropdownMenu(expanded = engineMenu, onDismissRequest = { engineMenu = false }) {
                    AiEngine.values().forEach { option ->
                        DropdownMenuItem(text = { Text(option.label) }, onClick = {
                            engineName = option.name
                            prefs.edit().putString("ai_engine", option.name).apply()
                            engineMenu = false
                        })
                    }
                }
            }
            Text("Automático intenta Gemini primero. Si el respaldo de OpenAI está desactivado, usa ayuda local cuando Gemini falla. Las llamadas a OpenAI pueden generar cargos.", fontSize = 12.sp, color = Color.Gray)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Permitir OpenAI como respaldo", fontWeight = FontWeight.SemiBold)
                    Text("Solo en modo Automático y solo si activas esta opción. Puede generar costos según tu cuenta y servidor.", fontSize = 12.sp, color = Color.Gray)
                }
                Switch(
                    checked = allowOpenAiFallback,
                    onCheckedChange = {
                        allowOpenAiFallback = it
                        prefs.edit().putBoolean("ai_allow_openai_fallback", it).apply()
                    }
                )
            }
            Text("Dirección HTTPS del backend IA", fontWeight = FontWeight.SemiBold)
            OutlinedTextField(value = backendUrl, onValueChange = {
                backendUrl = it
                prefs.edit().putString("gemini_backend_url", it).apply()
            }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("https://tu-servidor.example.com") },
                supportingText = { Text("No pegues aquí claves API. Las claves de Gemini y OpenAI permanecen en el servidor.") })
            OutlinedTextField(value = backendToken, onValueChange = {
                backendToken = it.trim()
                runCatching { BackendTokenStore.save(context, prefs, backendToken) }
                    .onFailure { status = "No se pudo guardar el token cifrado. El valor anterior se conserva: ${it.message ?: "error de almacenamiento"}" }
            }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Token privado del backend") },
                supportingText = { Text("Se guarda en las preferencias privadas de este teléfono. No es la clave de Gemini.") })
            OutlinedButton(enabled = !checking && backendUrl.startsWith("https://"), onClick = {
                checking = true
                status = "Comprobando servidor…"
                scope.launch {
                    try { status = GeminiBackendClient.checkHealth(backendUrl, backendToken) }
                    catch (error: Exception) { status = error.message ?: "No se pudo comprobar el servidor." }
                    finally { checking = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (checking) "Comprobando…" else "Comprobar conexión del servidor") }
            OutlinedTextField(request, { request = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("¿Qué necesitas hacer?") })
            Button(enabled = !loading && request.isNotBlank() && (engine != AiEngine.GEMINI && engine != AiEngine.OPENAI || backendUrl.startsWith("https://")), onClick = {
                loading = true
                answer = ""
                status = "El centro de motores está procesando la consulta…"
                scope.launch {
                    try {
                        val contextText = buildString {
                            if (useMemory) {
                                append(history.takeLast(4).joinToString("\n\n") { turn ->
                                    "USUARIO (${turn.task}): ${turn.question.take(500)}\nASISTENTE (${turn.engine}): ${turn.answer.take(900)}"
                                })
                            }
                            if (task == AiTask.CONTENT_PRODUCTION_PLAN) {
                                val pipeline = runCatching { JSONArray(prefs.getString("publishing_content_pipeline_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                val queueData = runCatching { JSONArray(prefs.getString("publishing_queue_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                val campaignsData = runCatching { JSONArray(prefs.getString("publishing_campaigns_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                append("\n\nTABLERO LOCAL DE PRODUCCIÓN (datos manuales; no implica tareas completadas):\n")
                                for (i in 0 until minOf(pipeline.length(), 100)) {
                                    val item = pipeline.optJSONObject(i) ?: continue
                                    append("- ").append(item.optString("title")).append(" | proyecto: ").append(item.optString("project")).append(" | tipo: ").append(item.optString("type")).append(" | plataforma: ").append(item.optString("platform")).append(" | prioridad: ").append(item.optString("priority")).append(" | fecha: ").append(item.optString("dueDate")).append(" | etapa: ").append(item.optString("stage")).append(" | notas: ").append(item.optString("notes")).append("\n")
                                }
                                append("CAMPAÑAS EXISTENTES:\n")
                                for (i in 0 until minOf(campaignsData.length(), 40)) {
                                    val item = campaignsData.optJSONObject(i) ?: continue
                                    append("- ").append(item.optString("name")).append(" | proyecto: ").append(item.optString("project")).append(" | objetivo: ").append(item.optString("goal")).append("\n")
                                }
                                append("COLA EDITORIAL:\n")
                                for (i in 0 until minOf(queueData.length(), 60)) {
                                    val item = queueData.optJSONObject(i) ?: continue
                                    append("- ").append(item.optString("title")).append(" | estado: ").append(item.optString("status")).append(" | plataformas: ").append(item.optString("platforms")).append("\n")
                                }
                                append("TAREAS OPERATIVAS Y BLOQUEOS:\n")
                                val tasksData = runCatching { JSONArray(prefs.getString("publishing_work_tasks_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                for (i in 0 until minOf(tasksData.length(), 100)) {
                                    val item = tasksData.optJSONObject(i) ?: continue
                                    append("- ").append(item.optString("title")).append(" | producción: ").append(item.optString("project").ifBlank { "General / sin asignar" }).append(" | responsable: ").append(item.optString("assignee")).append(" | fecha límite: ").append(item.optString("dueDate")).append(" | estado: ").append(item.optString("status")).append(" | prioridad: ").append(item.optString("priority")).append(" | entregable: ").append(item.optString("deliverable")).append(" | bloqueo: ").append(item.optString("blocker")).append("\n")
                                }
                            }
                            if (task == AiTask.PERFORMANCE_ANALYSIS || task == AiTask.CONTENT_RECOMMENDATIONS) {
                                val metrics = runCatching { JSONArray(prefs.getString("publishing_campaign_metrics_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                val campaigns = runCatching { JSONArray(prefs.getString("publishing_campaigns_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                val experiments = runCatching { JSONArray(prefs.getString("publishing_content_experiments_v1", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                append("\n\nDATOS LOCALES DE CAMPAÑAS Y PUBLICACIONES (registros manuales del usuario; no son datos en vivo):\n")
                                append("CAMPAÑAS:\n")
                                for (i in 0 until minOf(campaigns.length(), 30)) {
                                    val item = campaigns.optJSONObject(i) ?: continue
                                    append("- ").append(item.optString("name")).append(" | proyecto: ").append(item.optString("project")).append(" | objetivo: ").append(item.optString("goal")).append("\n")
                                }
                                append("MÉTRICAS:\n")
                                for (i in 0 until minOf(metrics.length(), 100)) {
                                    val item = metrics.optJSONObject(i) ?: continue
                                    append("- campaña: ").append(item.optString("campaignName")).append(" | plataforma: ").append(item.optString("platform")).append(" | fecha: ").append(item.optString("date")).append(" | formato: ").append(item.optString("format")).append(" | vistas: ").append(item.optLong("views")).append(" | interacciones: ").append(item.optLong("interactions")).append(" | clics: ").append(item.optLong("clicks")).append("\n")
                                }
                                append("EXPERIMENTOS:\n")
                                for (i in 0 until minOf(experiments.length(), 60)) {
                                    val item = experiments.optJSONObject(i) ?: continue
                                    append("- idea: ").append(item.optString("idea")).append(" | hipótesis: ").append(item.optString("hypothesis")).append(" | variable: ").append(item.optString("variable")).append(" | resultado: ").append(item.optString("result")).append(" | revisado: ").append(item.optBoolean("done")).append("\n")
                                }
                            }
                        }
                        val orchestrated = AiOrchestrator.execute(
                            engine, backendUrl, task, request, contextText, backendToken,
                            allowOpenAiFallback
                        )
                        val result = orchestrated.result
                        answer = result.text
                        if (useMemory) {
                            history.add(AiConversationTurn(request.trim().take(2_000), result.text.take(5_000), result.engine.label, task.title))
                            while (history.size > AI_HISTORY_LIMIT) history.removeAt(0)
                            writeAiHistory(context, history)
                        }
                        status = "${task.title}: respuesta de ${result.engine.label} · ${orchestrated.attempts} intento(s). " + result.note
                    } catch (error: Exception) {
                        status = error.message ?: "No se pudo completar la consulta."
                    } finally { loading = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (loading) "Procesando…" else "Consultar motor seleccionado") }
            Text(status, color = if (status.startsWith("Respuesta") || status.startsWith("Servidor disponible")) Purple else Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
    if (history.isNotEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Conversaciones recientes", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                history.takeLast(3).asReversed().forEach { turn ->
                    Divider(color = Color(0xFFE7E2F0))
                    Text("${turn.task} · ${turn.engine}", fontSize = 11.sp, color = Purple, fontWeight = FontWeight.SemiBold)
                    Text("Tú: ${turn.question}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("IA: ${turn.answer}", fontSize = 12.sp, maxLines = 5)
                }
            }
        }
    }
    if (answer.isNotBlank()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Resultado", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(answer, fontSize = 13.sp, lineHeight = 19.sp)
                OutlinedButton(onClick = {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, answer) }
                    context.startActivity(Intent.createChooser(sendIntent, "Compartir respuesta"))
                }, modifier = Modifier.fillMaxWidth()) { Text("Compartir respuesta") }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Estado real de las integraciones", fontWeight = FontWeight.Bold)
            Text("• Gemini: requiere backend HTTPS y GEMINI_API_KEY configurada en el servidor.", fontSize = 13.sp)
            Text("• Local: plantillas y reglas sencillas; no es un modelo generativo.", fontSize = 13.sp)
            Text("• ChatGPT/OpenAI: opción reservada para un backend compatible adicional; no está habilitada en el Worker Gemini incluido. El uso de API puede tener costo.", fontSize = 13.sp)
            Text("• Automático utiliza Gemini; si no responde, cambia a ayuda local básica.", fontSize = 13.sp)
            Text("No se activan servicios de pago ni se publican contenidos automáticamente.", color = Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
}

@Composable
private fun SettingsScreen(context: Context, savedProjects: MutableList<CreatorProject>) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var notifications by remember { mutableStateOf(prefs.getBoolean("notifications", true)) }
    var backups by remember { mutableStateOf(prefs.getBoolean("local_backups", true)) }
    var diagnostics by remember { mutableStateOf(prefs.getBoolean("diagnostics", true)) }
    var backupStatus by remember { mutableStateOf("Exporta una copia de tus proyectos para conservarla fuera del teléfono.") }
    var localSnapshotCount by remember { mutableIntStateOf(readProjectSnapshotCount(context)) }
    var showSnapshotRestoreDialog by remember { mutableStateOf(false) }
    var neuralModelInstalled by remember { mutableStateOf(SupertonicModelManager.isInstalled(context)) }
    var neuralDownloading by remember { mutableStateOf(false) }
    var neuralProgress by remember { mutableIntStateOf(0) }
    var neuralStatus by remember { mutableStateOf(if (neuralModelInstalled) "Modelo neuronal instalado y listo para uso sin conexión." else "Descarga opcional; el modelo no se incluye en el APK.") }
    var showNeuralLicenseDialog by remember { mutableStateOf(false) }
    val settingsScope = rememberCoroutineScope()

    val exportProjectsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val projects = readProjects(context)
                val array = JSONArray()
                projects.forEach { project ->
                    array.put(JSONObject().apply {
                        put("name", project.name)
                        put("prompt", project.prompt)
                        put("style", project.style)
                        put("duration", project.duration)
                        put("voice", project.voice)
                        put("script", project.script)
                    })
                }
                val backup = JSONObject().apply {
                    put("format", "creador-ia-360-project-backup")
                    put("schemaVersion", 1)
                    put("package", context.packageName)
                    put("createdAt", System.currentTimeMillis())
                    put("projects", array)
                }
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(backup.toString(2).toByteArray(Charsets.UTF_8))
                } ?: error("No se pudo abrir el archivo de destino.")
                backupStatus = "Copia exportada: ${projects.size} proyecto(s)."
                Toast.makeText(context, backupStatus, Toast.LENGTH_LONG).show()
            }.onFailure {
                backupStatus = "No se pudo exportar la copia: ${it.message ?: "error desconocido"}"
                Toast.makeText(context, backupStatus, Toast.LENGTH_LONG).show()
            }
        }
    }

    val importProjectsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.use {
                    readBoundedUtf8(it, 2 * 1024 * 1024)
                } ?: error("No se pudo leer el archivo.")
                val backup = JSONObject(raw)
                require(backup.optString("format") == "creador-ia-360-project-backup") {
                    "El archivo no pertenece a una copia de Creador IA 360."
                }
                require(backup.optInt("schemaVersion") == 1) { "Versión de copia no compatible." }
                val array = backup.optJSONArray("projects") ?: error("La copia no contiene proyectos.")
                require(array.length() <= 500) { "La copia supera el límite de 500 proyectos." }
                val imported = buildList {
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i)
                            ?: error("El proyecto ${i + 1} no tiene un formato válido.")
                        require(item.has("name") && item.opt("name") is String) {
                            "El proyecto ${i + 1} no contiene un nombre válido."
                        }
                        val name = item.getString("name").trim()
                        require(name.isNotBlank() && name.length <= 200) {
                            "El nombre del proyecto ${i + 1} está vacío o supera 200 caracteres."
                        }
                        fun stringField(key: String, default: String, maxLength: Int): String {
                            if (!item.has(key) || item.isNull(key)) return default
                            val value = item.opt(key) as? String
                                ?: error("El campo '$key' del proyecto ${i + 1} no es texto.")
                            require(value.length <= maxLength) {
                                "El campo '$key' del proyecto ${i + 1} supera el límite permitido."
                            }
                            return value
                        }
                        val voice = if (!item.has("voice") || item.isNull("voice")) true else {
                            item.opt("voice") as? Boolean
                                ?: error("El campo 'voice' del proyecto ${i + 1} no es válido.")
                        }
                        add(CreatorProject(
                            name = name,
                            prompt = stringField("prompt", "", 12_000),
                            style = stringField("style", "Cine realista", 100),
                            duration = stringField("duration", "30 segundos", 100),
                            voice = voice,
                            script = stringField("script", "", 50_000)
                        ))
                    }
                }
                for (i in imported.indices) {
                    require(imported.take(i).none { it.name.equals(imported[i].name, ignoreCase = true) }) {
                        "La copia contiene nombres de proyecto duplicados."
                    }
                }
                val merged = readProjects(context).toMutableList()
                imported.forEach { project ->
                    val index = merged.indexOfFirst { it.name.equals(project.name, ignoreCase = true) }
                    if (index >= 0) merged[index] = project else merged.add(project)
                }
                require(merged.size <= 1_000) { "La restauración superaría el límite de 1,000 proyectos." }
                writeProjects(context, merged)
                localSnapshotCount = readProjectSnapshotCount(context)
                savedProjects.clear()
                savedProjects.addAll(merged)
                backupStatus = "Restauración completada: ${imported.size} proyecto(s) importado(s). Los proyectos con el mismo nombre se actualizaron."
                Toast.makeText(context, backupStatus, Toast.LENGTH_LONG).show()
            }.onFailure {
                backupStatus = "No se pudo restaurar la copia: ${it.message ?: "archivo no válido"}"
                Toast.makeText(context, backupStatus, Toast.LENGTH_LONG).show()
            }
        }
    }

    ModuleHeader("⚙️ Ajustes y mantenimiento", "Controla las preferencias locales y revisa el estado de los módulos.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingSwitch("Notificaciones de fallas", notifications) { notifications = it; prefs.edit().putBoolean("notifications", it).apply() }
            SettingSwitch("Historial automático de proyectos", backups) { backups = it; prefs.edit().putBoolean("local_backups", it).apply() }
            SettingSwitch("Diagnóstico al abrir la app", diagnostics) { diagnostics = it; prefs.edit().putBoolean("diagnostics", it).apply() }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Voces neuronales sin conexión", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Supertonic 3 genera voces en el dispositivo, sin créditos por síntesis ni llamadas a servicios externos. Incluye voces femeninas y masculinas en español. El acento mexicano específico no está garantizado.", fontSize = 12.sp, color = Color.Gray)
            Text("Descarga única aproximada: 123 MB (se recomienda Wi-Fi). Después funciona sin conexión y se guarda en el almacenamiento privado de la app; no ocupa espacio dentro del APK.", fontSize = 12.sp)
            if (neuralModelInstalled) {
                Text("✓ Modelo instalado", color = Color(0xFF26734D), fontSize = 13.sp)
            } else if (neuralDownloading) {
                LinearProgressIndicator(progress = { neuralProgress / 100f }, modifier = Modifier.fillMaxWidth())
                Text("Descargando y verificando: $neuralProgress%", fontSize = 12.sp)
            }
            Button(
                onClick = { showNeuralLicenseDialog = true },
                enabled = !neuralDownloading && !neuralModelInstalled,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (neuralModelInstalled) "Modelo neuronal listo" else if (neuralDownloading) "Descargando…" else "Descargar voces neuronales (~123 MB)") }
            Text(neuralStatus, fontSize = 12.sp, color = Purple)
            Text("Si el modelo no está instalado o falla, la exportación conserva Android TTS como respaldo. Las voces generadas deben identificarse como audio sintético de IA.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Respaldo y recuperación de proyectos", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Guarda tus proyectos en un archivo JSON que puedes conservar en Drive, una memoria USB u otra ubicación. También puedes restaurarlos desde ese archivo.", fontSize = 12.sp, color = Color.Gray)
            Button(onClick = { exportProjectsLauncher.launch("Creador-IA-360-respaldo.json") }, modifier = Modifier.fillMaxWidth()) {
                Text("Exportar copia de mis proyectos")
            }
            OutlinedButton(onClick = { importProjectsLauncher.launch(arrayOf("application/json", "text/json", "text/plain")) }, modifier = Modifier.fillMaxWidth()) {
                Text("Restaurar proyectos desde una copia")
            }
            Text(backupStatus, fontSize = 12.sp, color = Purple)
            Text("Historial automático: $localSnapshotCount de $PROJECT_SNAPSHOT_LIMIT copias locales guardadas. Se crea una copia de los proyectos anteriores cada vez que se guardan cambios; las más antiguas se rotan automáticamente.", fontSize = 11.sp, color = Color.Gray)
            OutlinedButton(onClick = { showSnapshotRestoreDialog = true }, enabled = localSnapshotCount > 0, modifier = Modifier.fillMaxWidth()) {
                Text("Recuperar la copia automática más reciente")
            }
            Text("La restauración combina los proyectos: si un nombre ya existe, se actualiza ese proyecto. No borra los demás.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Estado del proyecto", fontWeight = FontWeight.Bold)
            Text("✓ Proyectos y borradores locales", fontSize = 13.sp)
            Text("✓ Preferencias guardadas en el dispositivo", fontSize = 13.sp)
            Text("✓ Exportación y restauración manual de proyectos", fontSize = 13.sp)
            Text("Pendiente: radar en vivo, API de IA, publicación oficial y diagnóstico avanzado", fontSize = 12.sp, color = Color(0xFF8A4B00))
            Text("La aplicación no puede actualizarse a sí misma silenciosamente. Las nuevas versiones se revisarán y se instalarán con tu autorización.", fontSize = 12.sp, color = Color.Gray)
        }
    }
    if (showNeuralLicenseDialog) {
        AlertDialog(
            onDismissRequest = { showNeuralLicenseDialog = false },
            title = { Text("Licencia y uso responsable de Supertonic 3") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Antes de descargar, revisa la licencia OpenRAIL-M. El modelo tiene restricciones de uso: no debe emplearse para actividades ilegales, causar daño, explotar a menores, difundir desinformación dañina o vulnerar la privacidad.")
                    Text("El audio generado es sintético. No lo presentes como una grabación de una persona real ni uses una voz para suplantar a alguien sin autorización.")
                    Text("La descarga es de aproximadamente 123 MB. La síntesis posterior se realiza localmente.")
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/Supertone/supertonic-3/blob/main/LICENSE"))) }
                    }) { Text("Leer licencia OpenRAIL-M completa") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showNeuralLicenseDialog = false
                    prefs.edit().putBoolean("supertonic_openrail_accepted", true).apply()
                    settingsScope.launch {
                        neuralDownloading = true
                        neuralProgress = 0
                        neuralStatus = "Descargando el modelo oficial y verificando su integridad…"
                        try {
                            SupertonicModelManager.download(context) { value ->
                                settingsScope.launch { neuralProgress = value }
                            }
                            neuralModelInstalled = true
                            neuralStatus = "Descarga verificada. Las voces neuronales ya están disponibles sin conexión."
                        } catch (error: Exception) {
                            neuralStatus = "No se pudo instalar el modelo: ${error.message ?: "error de descarga"}"
                        } finally {
                            neuralDownloading = false
                        }
                    }
                }) { Text("Acepto la licencia y descargar") }
            },
            dismissButton = {
                TextButton(onClick = { showNeuralLicenseDialog = false }) { Text("Cancelar") }
            }
        )
    }
    if (showSnapshotRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showSnapshotRestoreDialog = false },
            title = { Text("Recuperar copia automática") },
            text = { Text("Se combinará la copia anterior más reciente con tus proyectos actuales. Los proyectos con el mismo nombre se actualizarán. Antes de recuperar, se guardará una copia del estado actual.") },
            confirmButton = {
                TextButton(onClick = {
                    val snapshot = readLatestProjectSnapshot(context)
                    if (snapshot != null) {
                        val merged = savedProjects.toMutableList()
                        snapshot.forEach { project ->
                            val index = merged.indexOfFirst { it.name.equals(project.name, ignoreCase = true) }
                            if (index >= 0) merged[index] = project else merged.add(project)
                        }
                        writeProjects(context, merged)
                        savedProjects.clear()
                        savedProjects.addAll(merged)
                        localSnapshotCount = readProjectSnapshotCount(context)
                        backupStatus = "Copia automática recuperada: ${snapshot.size} proyecto(s)."
                    } else {
                        backupStatus = "No se encontró una copia automática válida."
                    }
                    showSnapshotRestoreDialog = false
                }) { Text("Recuperar") }
            },
            dismissButton = { TextButton(onClick = { showSnapshotRestoreDialog = false }) { Text("Cancelar") } }
        )
    }
    SigningIdentityCard(context)
}

@Composable
private fun SettingSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}


@Composable
private fun SigningIdentityCard(context: Context) {
    val identity = remember {
        runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            val signers = if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            }
            val fingerprints = signers?.map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                    .joinToString(":") { byte -> "%02X".format(byte) }
            }.orEmpty()
            val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            Triple("${info.versionName ?: "Desconocida"} (code $versionCode)", fingerprints.joinToString("\n"), context.packageName)
        }.getOrElse { Triple("No disponible", "No se pudo leer el certificado de esta instalación.", context.packageName) }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("🔐 Respaldo y seguridad", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Identidad de esta instalación", fontWeight = FontWeight.SemiBold)
            Text("Paquete Android", fontSize = 11.sp, color = Color.Gray)
            Text(identity.third, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Versión instalada", fontSize = 11.sp, color = Color.Gray)
            Text(identity.first, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Huella digital SHA-256 del certificado", fontSize = 11.sp, color = Color.Gray)
            Text(identity.second.ifBlank { "El sistema no devolvió un certificado de firma." }, fontSize = 11.sp, lineHeight = 16.sp)
            OutlinedButton(onClick = {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Identidad de firma — Creador IA 360")
                    putExtra(Intent.EXTRA_TEXT, "Paquete: ${identity.third}\nVersión: ${identity.first}\nSHA-256:\n${identity.second}")
                }
                context.startActivity(Intent.createChooser(share, "Guardar o compartir identidad pública"))
            }, modifier = Modifier.fillMaxWidth()) { Text("Compartir / guardar huella digital") }
            Text("Esta huella es pública y permite comparar certificados; no recupera la clave privada. El keystore original debe conservarse cifrado fuera del teléfono y del repositorio.", fontSize = 12.sp, color = Color(0xFF8A4B00))
            Text("Documentación: repositorio / signing / RESGUARDO_FACIL.md", fontSize = 11.sp, color = Color.Gray)
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreatorMediaKitScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var creatorName by remember { mutableStateOf(prefs.getString("media_kit_creator_name", "") ?: "") }
    var bio by remember { mutableStateOf(prefs.getString("media_kit_bio", "") ?: "") }
    var niche by remember { mutableStateOf(prefs.getString("media_kit_niche", "") ?: "") }
    var location by remember { mutableStateOf(prefs.getString("media_kit_location", "") ?: "") }
    var platforms by remember { mutableStateOf(prefs.getString("media_kit_platforms", "") ?: "") }
    var audience by remember { mutableStateOf(prefs.getString("media_kit_audience", "") ?: "") }
    var formats by remember { mutableStateOf(prefs.getString("media_kit_formats", "Videos cortos, Reels, Shorts, historias") ?: "Videos cortos, Reels, Shorts, historias") }
    var contact by remember { mutableStateOf(prefs.getString("media_kit_contact", "") ?: "") }
    var website by remember { mutableStateOf(prefs.getString("media_kit_website", "") ?: "") }
    var status by remember { mutableStateOf("Completa tu perfil y prepara una presentación para marcas.") }
    val metrics = remember {
        runCatching {
            val saved = JSONArray(prefs.getString("publishing_campaign_metrics_v1", "[]") ?: "[]")
            buildList { for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
        }.getOrDefault(emptyList())
    }
    val totalViews = metrics.sumOf { it.optLong("views", 0L).coerceAtLeast(0L) }
    val totalInteractions = metrics.sumOf { it.optLong("interactions", 0L).coerceAtLeast(0L) }
    val totalClicks = metrics.sumOf { it.optLong("clicks", 0L).coerceAtLeast(0L) }
    val mediaText = buildString {
        appendLine("KIT DE MEDIOS — CREADOR IA 360")
        appendLine()
        appendLine("CREADOR / PROYECTO: ${creatorName.ifBlank { "Por completar" }}")
        appendLine("BIOGRAFÍA: ${bio.ifBlank { "Por completar" }}")
        appendLine("NICHO: ${niche.ifBlank { "Por completar" }}")
        if (location.isNotBlank()) appendLine("UBICACIÓN: $location")
        appendLine()
        appendLine("PLATAFORMAS: ${platforms.ifBlank { "Por completar" }}")
        appendLine("AUDIENCIA: ${audience.ifBlank { "Descripción pendiente" }}")
        appendLine()
        appendLine("RESULTADOS REGISTRADOS (datos manuales)")
        appendLine("Vistas / reproducciones: $totalViews")
        appendLine("Interacciones: $totalInteractions")
        appendLine("Clics: $totalClicks")
        appendLine("Registros de medición: ${metrics.size}")
        appendLine()
        appendLine("FORMATOS Y COLABORACIONES")
        appendLine(formats.ifBlank { "Por definir" })
        appendLine()
        appendLine("CONTACTO: ${contact.ifBlank { "Por completar" }}")
        if (website.isNotBlank()) appendLine("SITIO / PORTAFOLIO: $website")
        appendLine()
        appendLine("Las métricas son registros manuales guardados en la aplicación; no representan estadísticas verificadas ni datos en tiempo real de las plataformas.")
    }
    val exportMediaKit = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(mediaText.toByteArray(Charsets.UTF_8)) }
            }.onSuccess {
                status = "Kit de medios exportado como archivo de texto."
                Toast.makeText(context, "Kit de medios exportado", Toast.LENGTH_SHORT).show()
            }.onFailure {
                status = "No se pudo exportar el archivo. Inténtalo otra vez."
            }
        }
    }
    LaunchedEffect(creatorName, bio, niche, location, platforms, audience, formats, contact, website) {
        prefs.edit()
            .putString("media_kit_creator_name", creatorName)
            .putString("media_kit_bio", bio)
            .putString("media_kit_niche", niche)
            .putString("media_kit_location", location)
            .putString("media_kit_platforms", platforms)
            .putString("media_kit_audience", audience)
            .putString("media_kit_formats", formats)
            .putString("media_kit_contact", contact)
            .putString("media_kit_website", website)
            .apply()
    }

    ModuleHeader("📣 Kit de medios para creadores", "Prepara una presentación profesional para marcas con tu perfil, audiencia, formatos y resultados registrados.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Perfil del creador", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(creatorName, { creatorName = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre del creador o proyecto") }, singleLine = true)
            OutlinedTextField(bio, { bio = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Biografía breve") }, minLines = 3)
            OutlinedTextField(niche, { niche = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Temática / nicho") }, placeholder = { Text("Comedia, cine, viajes, educación...") }, singleLine = true)
            OutlinedTextField(location, { location = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Ciudad o región (opcional)") }, singleLine = true)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Audiencia y plataformas", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(platforms, { platforms = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Redes y enlaces de perfiles") }, placeholder = { Text("YouTube, TikTok, Instagram...") }, minLines = 2)
            OutlinedTextField(audience, { audience = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Descripción de audiencia") }, placeholder = { Text("Público al que llega tu contenido; agrega rangos o datos que conozcas.") }, minLines = 3)
            Text("Resultados guardados en Publicar", fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Vistas registradas"); Text(totalViews.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Interacciones"); Text(totalInteractions.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Clics"); Text(totalClicks.toString(), fontWeight = FontWeight.Bold) }
            Text("${metrics.size} medición(es) manual(es). No hay conexión automática ni verificación con redes sociales.", fontSize = 12.sp, color = Color(0xFF8A4B00))
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Colaboraciones y contacto", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(formats, { formats = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Formatos y entregables disponibles") }, minLines = 3)
            OutlinedTextField(contact, { contact = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Correo o contacto comercial") }, singleLine = true)
            OutlinedTextField(website, { website = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Portafolio o sitio web (opcional)") }, singleLine = true)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Vista previa del kit", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(mediaText, fontSize = 13.sp, lineHeight = 19.sp)
            Button(onClick = {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Kit de medios — ${creatorName.ifBlank { "Creador IA 360" }}")
                    putExtra(Intent.EXTRA_TEXT, mediaText)
                }
                context.startActivity(Intent.createChooser(share, "Compartir kit de medios"))
            }, modifier = Modifier.fillMaxWidth()) { Text("Compartir kit de medios") }
            OutlinedButton(onClick = {
                val fileName = "Kit_medios_${creatorName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "Creador" }}.txt"
                exportMediaKit.launch(fileName)
            }, modifier = Modifier.fillMaxWidth()) { Text("Exportar kit como .txt") }
            Text(status, color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrandNegotiationAssistantScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val opportunities = remember {
        runCatching {
            val saved = JSONArray(prefs.getString("commercial_opportunities_v1", "[]") ?: "[]")
            buildList { for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
        }.getOrDefault(emptyList())
    }
    val creatorName = prefs.getString("media_kit_creator_name", "") ?: ""
    val creatorBio = prefs.getString("media_kit_bio", "") ?: ""
    val creatorNiche = prefs.getString("media_kit_niche", "") ?: ""
    val creatorPlatforms = prefs.getString("media_kit_platforms", "") ?: ""
    val creatorAudience = prefs.getString("media_kit_audience", "") ?: ""
    var brand by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var offeredAmount by remember { mutableStateOf("") }
    var targetAmount by remember { mutableStateOf("") }
    var deliverables by remember { mutableStateOf(prefs.getString("media_kit_formats", "1 video corto + 2 historias") ?: "1 video corto + 2 historias") }
    var contextNotes by remember { mutableStateOf("") }
    var validity by remember { mutableStateOf("7 días") }
    var kind by remember { mutableStateOf("Responder a una propuesta") }
    var draft by remember { mutableStateOf("") }
    var opportunityMenu by remember { mutableStateOf(false) }
    var kindMenu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Completa los datos y genera un borrador para revisar.") }
    val kinds = listOf("Responder a una propuesta", "Presentar contraoferta", "Proponer paquete de colaboración", "Dar seguimiento", "Aceptar y confirmar", "Rechazar cordialmente")
    fun money(value: String): String = if (value.isBlank()) "[monto por definir]" else "$" + value.trim() + " MXN"
    fun generateDraft(): String {
        val name = if (contact.isBlank()) "equipo de " + brand.ifBlank { "la marca" } else contact.trim()
        val brandName = brand.ifBlank { "[Nombre de la marca]" }
        val projectName = project.ifBlank { "[proyecto o campaña]" }
        val deliverableText = deliverables.ifBlank { "[entregables por acordar]" }
        val creator = creatorName.ifBlank { "[nombre del creador]" }
        val profile = listOf(creatorBio, creatorNiche, creatorPlatforms, creatorAudience).filter { it.isNotBlank() }.joinToString(" · ")
        val details = if (contextNotes.isBlank()) "" else "\n\nContexto: " + contextNotes.trim()
        return when (kind) {
            "Responder a una propuesta" -> "Hola " + name + ", muchas gracias por considerar a " + creator + " para colaborar con " + brandName + ". Me interesa conocer más sobre " + projectName + " y revisar cómo podemos lograr los objetivos de la campaña.\n\nLa propuesta que recibí es de " + money(offeredAmount) + ". ¿Podrían compartirme el alcance, calendario, derechos de uso y entregables esperados para confirmar una propuesta adecuada?" + details + "\n\nQuedo atento/a.\n" + creator
            "Presentar contraoferta" -> "Hola " + name + ", gracias por la propuesta de colaboración con " + brandName + ". Me entusiasma la posibilidad de trabajar juntos en " + projectName + ".\n\nPara los entregables de " + deliverableText + ", mi propuesta sería de " + money(targetAmount.ifBlank { offeredAmount }) + ". Los derechos de uso ampliados o exclusividad se pueden cotizar por separado.\n\nLa propuesta tiene una vigencia de " + validity + "." + details + "\n\nSaludos,\n" + creator
            "Proponer paquete de colaboración" -> "Hola " + name + ", me gustaría proponer a " + brandName + " una colaboración para " + projectName + ".\n\nEntregables: " + deliverableText + ".\nInversión propuesta: " + money(targetAmount) + ".\nVigencia: " + validity + ".\n\nSobre el creador: " + creator + ". " + profile + "\n\nLos derechos de uso, exclusividad y pauta se definirían expresamente en el acuerdo." + details
            "Dar seguimiento" -> "Hola " + name + ", espero que estén muy bien. Quería dar seguimiento a la propuesta de colaboración entre " + creator + " y " + brandName + " para " + projectName + ".\n\n¿Tuvieron oportunidad de revisarla? Estoy disponible para resolver dudas o ajustar entregables, calendario e inversión.\n\nMuchas gracias y quedo atento/a."
            "Aceptar y confirmar" -> "Hola " + name + ", muchas gracias. Confirmo mi interés y aceptación de la colaboración con " + brandName + " para " + projectName + ", considerando estos entregables: " + deliverableText + ".\n\nImporte acordado: " + money(offeredAmount.ifBlank { targetAmount }) + ". Antes de iniciar, propongo dejar por escrito fechas, revisiones, forma y fecha de pago, derechos de uso y exclusividad, si aplica." + details + "\n\nQuedo atento/a para confirmar el acuerdo final.\n" + creator
            else -> "Hola " + name + ", muchas gracias por pensar en " + creator + " para colaborar con " + brandName + ". Después de revisar la propuesta de " + projectName + ", por ahora no podré aceptarla.\n\nAprecio mucho el contacto y me gustaría mantener abierta la posibilidad de colaborar en otra ocasión si encontramos un alcance y condiciones que encajen mejor.\n\nLes deseo mucho éxito con la campaña."
        }
    }
    ModuleHeader("🤝 Asistente de negociación con marcas", "Prepara respuestas, contraofertas y seguimientos a partir de tu CRM y tu kit de medios. Los textos son borradores editables; tú decides cuándo enviarlos.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Cargar oportunidad del CRM", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            ExposedDropdownMenuBox(expanded = opportunityMenu, onExpandedChange = { opportunityMenu = !opportunityMenu }) {
                OutlinedTextField(if (opportunities.isEmpty()) "No hay oportunidades guardadas" else "Seleccionar oportunidad (" + opportunities.size + ")", onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(opportunityMenu) }, shape = RoundedCornerShape(12.dp))
                ExposedDropdownMenu(expanded = opportunityMenu, onDismissRequest = { opportunityMenu = false }) {
                    opportunities.forEach { item ->
                        DropdownMenuItem(text = { Text(item.optString("brand", "Marca") + " · " + item.optString("project", "Proyecto")) }, onClick = {
                            brand = item.optString("brand"); contact = item.optString("contact"); project = item.optString("project")
                            offeredAmount = item.optString("amount"); contextNotes = item.optString("notes")
                            opportunityMenu = false; draft = ""; status = "Oportunidad cargada. Ajusta los datos y genera el mensaje."
                        })
                    }
                }
            }
            Text("Perfil disponible: " + creatorName.ifBlank { "sin nombre configurado" } + " · " + creatorNiche.ifBlank { "nicho pendiente" }, fontSize = 12.sp, color = Purple)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Datos de la negociación", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            OutlinedTextField(brand, { brand = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Marca") }, singleLine = true)
            OutlinedTextField(contact, { contact = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre o equipo de contacto") }, singleLine = true)
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto o campaña") }, singleLine = true)
            OutlinedTextField(offeredAmount, { offeredAmount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Oferta recibida (MXN)") }, singleLine = true)
            OutlinedTextField(targetAmount, { targetAmount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Tu propuesta / contraoferta (MXN)") }, singleLine = true)
            OutlinedTextField(deliverables, { deliverables = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Entregables") }, minLines = 2)
            OutlinedTextField(validity, { validity = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Vigencia de la propuesta") }, singleLine = true)
            OutlinedTextField(contextNotes, { contextNotes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Contexto y condiciones importantes") }, minLines = 3)
            ExposedDropdownMenuBox(expanded = kindMenu, onExpandedChange = { kindMenu = !kindMenu }) {
                OutlinedTextField(kind, onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Tipo de mensaje") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(kindMenu) })
                ExposedDropdownMenu(expanded = kindMenu, onDismissRequest = { kindMenu = false }) { kinds.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { kind = option; kindMenu = false; draft = "" }) } }
            }
            Button(onClick = { draft = generateDraft(); status = "Borrador generado. Revísalo y edítalo antes de compartirlo." }, modifier = Modifier.fillMaxWidth()) { Text("Generar borrador") }
        }
    }
    if (draft.isNotBlank()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Borrador editable", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedTextField(draft, { draft = it }, modifier = Modifier.fillMaxWidth(), minLines = 8)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; clipboard.setPrimaryClip(ClipData.newPlainText("Negociación con marca", draft)); status = "Borrador copiado. Revísalo antes de enviarlo." }, modifier = Modifier.weight(1f)) { Text("Copiar") }
                    Button(onClick = { val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, draft) }; context.startActivity(Intent.createChooser(share, "Compartir borrador")) }, modifier = Modifier.weight(1f)) { Text("Compartir") }
                }
            }
        }
    }
    Text(status, color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    Text("Asistente de plantillas local: no envía mensajes automáticamente ni consulta ChatGPT, Gemini o datos externos. Revisa importes, fechas, derechos de uso y condiciones antes de enviar.", fontSize = 12.sp, color = Color(0xFF8A4B00))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrandAgreementsScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val agreements = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("brand_agreements_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    val campaigns = remember {
        runCatching {
            val saved = JSONArray(prefs.getString("sponsorship_campaigns_v1", "[]") ?: "[]")
            buildList { for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
        }.getOrDefault(emptyList())
    }
    fun persist() { val array = JSONArray(); agreements.forEach { array.put(it) }; prefs.edit().putString("brand_agreements_v1", array.toString()).apply() }
    var brand by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var agreementType by remember { mutableStateOf("Colaboración patrocinada") }
    var amount by remember { mutableStateOf("") }
    var paymentTerms by remember { mutableStateOf("") }
    var usageRights by remember { mutableStateOf("Uso orgánico en los canales acordados") }
    var exclusivity by remember { mutableStateOf("Sin exclusividad") }
    var deliverables by remember { mutableStateOf("") }
    var deliveryDate by remember { mutableStateOf("") }
    var paymentDate by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf("Borrador") }
    var notes by remember { mutableStateOf("") }
    var campaignMenu by remember { mutableStateOf(false) }
    var stageMenu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Registra las condiciones acordadas y lleva el control de cada documento.") }
    val stages = listOf("Borrador", "En revisión", "Pendiente de firma", "Firmado", "En ejecución", "Completado", "Cancelado")
    val active = agreements.count { it.optString("stage") !in listOf("Completado", "Cancelado") }
    val signed = agreements.count { it.optString("stage") == "Firmado" || it.optString("stage") == "En ejecución" }
    ModuleHeader("📄 Centro de contratos y acuerdos", "Organiza condiciones comerciales, entregables, derechos de uso, exclusividad, pagos y estado de cada acuerdo.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Resumen de acuerdos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Registrados"); Text(agreements.size.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Activos"); Text(active.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Firmados / en ejecución"); Text(signed.toString(), fontWeight = FontWeight.Bold) }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Crear acuerdo", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (campaigns.isNotEmpty()) {
                ExposedDropdownMenuBox(expanded = campaignMenu, onExpandedChange = { campaignMenu = !campaignMenu }) {
                    OutlinedTextField(if (campaigns.isEmpty()) "Sin campañas" else "Tomar datos de una campaña existente", onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(campaignMenu) })
                    ExposedDropdownMenu(expanded = campaignMenu, onDismissRequest = { campaignMenu = false }) {
                        campaigns.forEach { item -> DropdownMenuItem(text = { Text(item.optString("brand", "Marca") + " · " + item.optString("project", "Proyecto")) }, onClick = {
                            brand = item.optString("brand"); project = item.optString("project"); amount = item.optString("amount"); deliverables = item.optString("deliverables"); deliveryDate = item.optString("deliveryDate");
                            notes = item.optString("notes"); campaignMenu = false; status = "Datos de campaña cargados. Completa las condiciones del acuerdo."
                        }) }
                    }
                }
            }
            OutlinedTextField(brand, { brand = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Marca / patrocinador") }, singleLine = true)
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto o campaña") }, singleLine = true)
            OutlinedTextField(agreementType, { agreementType = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Tipo de acuerdo") }, singleLine = true)
            OutlinedTextField(amount, { amount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Importe acordado (MXN)") }, singleLine = true)
            OutlinedTextField(paymentTerms, { paymentTerms = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Forma y condiciones de pago") }, minLines = 2)
            OutlinedTextField(usageRights, { usageRights = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Derechos de uso del contenido") }, minLines = 2)
            OutlinedTextField(exclusivity, { exclusivity = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Exclusividad / restricciones") }, minLines = 2)
            OutlinedTextField(deliverables, { deliverables = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Entregables y revisiones") }, minLines = 3)
            OutlinedTextField(deliveryDate, { deliveryDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha de entrega (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(paymentDate, { paymentDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha prevista de pago (AAAA-MM-DD)") }, singleLine = true)
            ExposedDropdownMenuBox(expanded = stageMenu, onExpandedChange = { stageMenu = !stageMenu }) {
                OutlinedTextField(stage, onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Estado del acuerdo") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(stageMenu) })
                ExposedDropdownMenu(expanded = stageMenu, onDismissRequest = { stageMenu = false }) { stages.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { stage = item; stageMenu = false }) } }
            }
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas, condiciones adicionales o enlace al documento") }, minLines = 3)
            Button(onClick = {
                val validAmount = amount.isBlank() || amount.toDoubleOrNull()?.let { it.isFinite() && it >= 0.0 } == true
                val validDelivery = deliveryDate.isBlank() || deliveryDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
                val validPayment = paymentDate.isBlank() || paymentDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
                if (brand.isBlank() || project.isBlank()) status = "Indica al menos la marca y el proyecto."
                else if (!validAmount) status = "El importe debe ser un número válido igual o mayor que cero."
                else if (!validDelivery || !validPayment) status = "Usa el formato de fecha AAAA-MM-DD o deja el campo vacío."
                else {
                    agreements.add(JSONObject().apply {
                        put("id", java.util.UUID.randomUUID().toString()); put("brand", brand.trim()); put("project", project.trim()); put("agreementType", agreementType.trim())
                        put("amount", amount.toDoubleOrNull() ?: 0.0); put("paymentTerms", paymentTerms.trim()); put("usageRights", usageRights.trim()); put("exclusivity", exclusivity.trim())
                        put("deliverables", deliverables.trim()); put("deliveryDate", deliveryDate.trim()); put("paymentDate", paymentDate.trim()); put("stage", stage); put("notes", notes.trim())
                        put("createdAt", System.currentTimeMillis())
                    })
                    persist(); brand = ""; project = ""; amount = ""; paymentTerms = ""; usageRights = "Uso orgánico en los canales acordados"; exclusivity = "Sin exclusividad"
                    deliverables = ""; deliveryDate = ""; paymentDate = ""; stage = "Borrador"; notes = ""; status = "Acuerdo guardado en este dispositivo."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Guardar acuerdo") }
        }
    }
    Text(status, color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    agreements.forEach { agreement ->
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(agreement.optString("brand") + " · " + agreement.optString("project"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(agreement.optString("agreementType") + " · " + agreement.optString("stage"), color = Purple, fontWeight = FontWeight.SemiBold)
                Text("Importe: $" + agreement.optDouble("amount", 0.0).toString() + " MXN")
                Text("Entregables: " + agreement.optString("deliverables", "Pendientes de definir"))
                Text("Pago: " + agreement.optString("paymentTerms", "Por definir"))
                Text("Derechos de uso: " + agreement.optString("usageRights", "Por definir"))
                Text("Exclusividad: " + agreement.optString("exclusivity", "Por definir"))
                Text("Entrega: " + agreement.optString("deliveryDate", "Sin fecha") + " · Pago previsto: " + agreement.optString("paymentDate", "Sin fecha"))
                if (agreement.optString("notes").isNotBlank()) Text("Notas: " + agreement.optString("notes"))
                var editStageMenu by remember(agreement.optString("id")) { mutableStateOf(false) }
                ExposedDropdownMenuBox(expanded = editStageMenu, onExpandedChange = { editStageMenu = !editStageMenu }) {
                    OutlinedTextField(agreement.optString("stage"), onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Actualizar estado") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(editStageMenu) })
                    ExposedDropdownMenu(expanded = editStageMenu, onDismissRequest = { editStageMenu = false }) { stages.forEach { next -> DropdownMenuItem(text = { Text(next) }, onClick = { agreement.put("stage", next); persist(); editStageMenu = false }) } }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        val shareText = "ACUERDO — " + agreement.optString("brand") + "\nProyecto: " + agreement.optString("project") + "\nTipo: " + agreement.optString("agreementType") + "\nImporte: $" + agreement.optDouble("amount", 0.0) + " MXN\nPago: " + agreement.optString("paymentTerms") + "\nDerechos: " + agreement.optString("usageRights") + "\nExclusividad: " + agreement.optString("exclusivity") + "\nEntregables: " + agreement.optString("deliverables") + "\nEntrega: " + agreement.optString("deliveryDate") + "\nPago previsto: " + agreement.optString("paymentDate") + "\nEstado: " + agreement.optString("stage") + "\nNotas: " + agreement.optString("notes")
                        val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, shareText) }; context.startActivity(Intent.createChooser(share, "Compartir resumen del acuerdo"))
                    }) { Text("Compartir resumen") }
                    TextButton(onClick = { agreements.removeAll { it.optString("id") == agreement.optString("id") }; persist(); status = "Acuerdo eliminado del registro local." }) { Text("Eliminar") }
                }
            }
        }
    }
    Text("Este registro es una herramienta de organización, no un contrato legal ni firma electrónica. Adjunta o conserva el documento firmado original y valida las condiciones con asesoría profesional cuando corresponda. Los estados no verifican firmas ni pagos.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiagnosticsCenterScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var refresh by remember { mutableIntStateOf(0) }
    val diagnostics = remember(refresh) {
        val checks = mutableListOf<Pair<String, String>>()
        fun checkJson(label: String, key: String) {
            val raw = prefs.getString(key, "[]") ?: "[]"
            val valid = runCatching { JSONArray(raw); true }.getOrDefault(false)
            checks.add(label to if (valid) "Correcto" else "Revisar formato")
        }
        checkJson("Proyectos guardados", PROJECTS_KEY)
        checkJson("Historial de copias de proyectos", PROJECT_SNAPSHOTS_KEY)
        checkJson("Ingresos", "publishing_income_records_v1")
        checkJson("Gastos", "financial_expenses_v1")
        checkJson("Presupuestos", "project_budgets_v1")
        checkJson("Oportunidades comerciales", "commercial_opportunities_v1")
        checkJson("Acuerdos de marca", "brand_agreements_v1")
        checkJson("Cobros", "billing_receivables_v1")
        val all = prefs.all
        val estimatedBytes = all.entries.sumOf { (key, value) -> key.length * 2L + when (value) { is String -> value.length * 2L; is Set<*> -> value.sumOf { (it?.toString()?.length ?: 0) * 2L }; else -> 16L } }
        val projects = readProjects(context).size
        val issues = checks.count { it.second != "Correcto" }
        Triple(checks, estimatedBytes, Pair(projects, issues))
    }
    val checks = diagnostics.first
    val estimatedKb = diagnostics.second / 1024.0
    val projectCount = diagnostics.third.first
    val issueCount = diagnostics.third.second
    ModuleHeader("🧰 Centro de seguridad y diagnóstico", "Revisa la integridad básica de los datos locales y consulta recomendaciones de mantenimiento.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Estado general", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(if (issueCount == 0) "No se detectaron errores de formato en los registros revisados." else "Se encontraron $issueCount registro(s) que necesitan revisión.", color = if (issueCount == 0) Color(0xFF237547) else Color(0xFFB3261E))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Proyectos guardados"); Text(projectCount.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Claves locales"); Text(prefs.all.size.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Tamaño aproximado de preferencias"); Text(String.format(java.util.Locale("es", "MX"), "%.1f KB", estimatedKb), fontWeight = FontWeight.Bold) }
            Text("La estimación es orientativa y no representa el espacio total usado por la aplicación.", fontSize = 11.sp, color = Color.Gray)
            OutlinedButton(onClick = { refresh++ }, modifier = Modifier.fillMaxWidth()) { Text("Volver a revisar") }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Integridad de registros", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            checks.forEach { (name, result) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(name, modifier = Modifier.weight(1f), fontSize = 13.sp)
                    Text(result, color = if (result == "Correcto") Color(0xFF237547) else Color(0xFFB3261E), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Recomendaciones", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("• Guarda respaldos externos con regularidad.")
            Text("• Mantén espacio libre en el teléfono para exportar y guardar archivos.")
            Text("• Si un registro aparece con formato incorrecto, crea primero un respaldo y evita borrar datos manualmente.")
            Text("• Este diagnóstico revisa formatos JSON seleccionados; no sustituye pruebas completas ni analiza el hardware, la red o los permisos del sistema.", color = Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
    AppSelfImprovementAssistant(context, prefs)
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScriptSceneCenterScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_scripts_v1"
    data class ScriptScene(val id: String, val project: String, val episode: String, val sceneNumber: String, val title: String, val location: String, val timeOfDay: String, val action: String, val dialogue: String, val characters: String, val version: String, val status: String, val updatedAt: Long)
    fun readScenes(): List<ScriptScene> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(ScriptScene(o.optString("id"), o.optString("project"), o.optString("episode"), o.optString("sceneNumber"), o.optString("title"), o.optString("location"), o.optString("timeOfDay"), o.optString("action"), o.optString("dialogue"), o.optString("characters"), o.optString("version", "1"), o.optString("status", "Borrador"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var scenes by remember { mutableStateOf(readScenes()) }
    var filter by remember { mutableStateOf("Todas") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(prefs.getString("cine_title", "") ?: "") }
    var episode by remember { mutableStateOf("") }
    var sceneNumber by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var timeOfDay by remember { mutableStateOf("Día") }
    var action by remember { mutableStateOf("") }
    var dialogue by remember { mutableStateOf("") }
    var characters by remember { mutableStateOf("") }
    var version by remember { mutableStateOf("1") }
    var status by remember { mutableStateOf("Borrador") }
    var formError by remember { mutableStateOf("") }
    val statuses = listOf("Borrador", "En revisión", "Aprobado")
    fun persist(updated: List<ScriptScene>) {
        val array = JSONArray()
        updated.forEach { item -> array.put(JSONObject().apply {
            put("id", item.id); put("project", item.project); put("episode", item.episode); put("sceneNumber", item.sceneNumber)
            put("title", item.title); put("location", item.location); put("timeOfDay", item.timeOfDay); put("action", item.action)
            put("dialogue", item.dialogue); put("characters", item.characters); put("version", item.version); put("status", item.status); put("updatedAt", item.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        scenes = updated
    }
    fun resetEditor() {
        editingId = null; project = prefs.getString("cine_title", "") ?: ""; episode = ""; sceneNumber = ""; title = ""
        location = ""; timeOfDay = "Día"; action = ""; dialogue = ""; characters = ""; version = "1"; status = "Borrador"
        formError = ""; showEditor = true
    }
    fun editScene(item: ScriptScene) {
        editingId = item.id; project = item.project; episode = item.episode; sceneNumber = item.sceneNumber; title = item.title
        location = item.location; timeOfDay = item.timeOfDay; action = item.action; dialogue = item.dialogue; characters = item.characters
        version = item.version; status = item.status; formError = ""; showEditor = true
    }
    val visible = scenes.filter { filter == "Todas" || it.status == filter }
        .sortedWith(compareBy<ScriptScene> { it.project.lowercase(java.util.Locale.ROOT) }.thenBy { it.episode }.thenBy { it.sceneNumber })
    val draftCount = scenes.count { it.status == "Borrador" }
    val reviewCount = scenes.count { it.status == "En revisión" }
    val approvedCount = scenes.count { it.status == "Aprobado" }
    ModuleHeader("📝 Centro de guiones y escenas", "Organiza películas y miniseries por episodios, secuencias, diálogos y versiones del guion.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Control de guion", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Escenas: ${scenes.size}  ·  Borradores: $draftCount  ·  En revisión: $reviewCount  ·  Aprobadas: $approvedCount", fontSize = 12.sp)
            Text("Proyecto de Cine IA: " + (prefs.getString("cine_title", "")?.ifBlank { "Sin título" } ?: "Sin título"), color = Color.Gray, fontSize = 12.sp)
            Button(onClick = { resetEditor() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Añadir escena") }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        (listOf("Todas") + statuses).forEach { item -> FilterChip(selected = filter == item, onClick = { filter = item }, label = { Text(item) }) }
    }
    if (visible.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Todavía no hay escenas", fontWeight = FontWeight.Bold)
                Text("Crea la primera ficha para empezar a estructurar episodios y secuencias.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${item.project.ifBlank { "Proyecto sin asignar" }} · Episodio ${item.episode.ifBlank { "—" }} · Escena ${item.sceneNumber.ifBlank { "—" }}", color = Purple, fontSize = 12.sp)
                Text("${item.status} · Versión ${item.version}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (item.location.isNotBlank()) Text("Lugar: ${item.location} · ${item.timeOfDay}", fontSize = 12.sp)
                if (item.characters.isNotBlank()) Text("Personajes: ${item.characters}", fontSize = 12.sp)
                if (item.action.isNotBlank()) Text(item.action, fontSize = 13.sp)
                if (item.dialogue.isNotBlank()) Text("Diálogo:\n${item.dialogue}", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editScene(item) }) { Text("Editar") }
                    TextButton(onClick = { persist(scenes.filterNot { it.id == item.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                }
            }
        }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Nueva escena" else "Editar escena") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Película / miniserie") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedTextField(episode, { episode = it }, modifier = Modifier.weight(1f), label = { Text("Episodio") }, singleLine = true)
                OutlinedTextField(sceneNumber, { sceneNumber = it }, modifier = Modifier.weight(1f), label = { Text("N.º de escena") }, singleLine = true)
            }
            OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Título de escena *") }, singleLine = true)
            OutlinedTextField(location, { location = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Lugar / localización") }, singleLine = true)
            Text("Momento", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("Día", "Noche", "Amanecer", "Atardecer", "Interior", "Exterior").forEach { option ->
                    FilterChip(selected = timeOfDay == option, onClick = { timeOfDay = option }, label = { Text(option) })
                }
            }
            OutlinedTextField(characters, { characters = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Personajes") }, minLines = 2)
            OutlinedTextField(action, { action = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Acción y descripción") }, minLines = 3)
            OutlinedTextField(dialogue, { dialogue = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Diálogos") }, minLines = 4)
            OutlinedTextField(version, { version = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Versión del guion") }, singleLine = true)
            Text("Estado", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                statuses.forEach { option -> FilterChip(selected = status == option, onClick = { status = option }, label = { Text(option) }) }
            }
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            val cleanTitle = title.trim()
            if (cleanTitle.isBlank()) formError = "Escribe un título para la escena."
            else {
                val item = ScriptScene(editingId ?: java.util.UUID.randomUUID().toString(), project.trim(), episode.trim(), sceneNumber.trim(), cleanTitle, location.trim(), timeOfDay, action.trim(), dialogue.trim(), characters.trim(), version.trim().ifBlank { "1" }, status, System.currentTimeMillis())
                persist(if (editingId == null) scenes + item else scenes.map { if (it.id == item.id) item else it })
                showEditor = false
            }
        }) { Text("Guardar escena") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("Los guiones se guardan localmente en este dispositivo. El centro organiza fichas y versiones declaradas; no genera diálogos automáticamente ni sincroniza archivos externos.", color = Color.Gray, fontSize = 11.sp)
}





@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionShootingPlannerScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_shooting_days_v1"
    data class ShootingDay(val id: String, val project: String, val date: String, val callTime: String, val wrapTime: String, val location: String, val scenes: String, val notes: String, val status: String, val updatedAt: Long)
    fun readDays(): List<ShootingDay> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(ShootingDay(o.optString("id"), o.optString("project"), o.optString("date"), o.optString("callTime"), o.optString("wrapTime"), o.optString("location"), o.optString("scenes"), o.optString("notes"), o.optString("status", "Planificada"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var days by remember { mutableStateOf(readDays()) }
    var filter by remember { mutableStateOf("Todas") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(prefs.getString("cine_title", "") ?: "") }
    var date by remember { mutableStateOf("") }
    var callTime by remember { mutableStateOf("08:00") }
    var wrapTime by remember { mutableStateOf("18:00") }
    var location by remember { mutableStateOf("") }
    var scenes by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Planificada") }
    var formError by remember { mutableStateOf("") }
    val statuses = listOf("Planificada", "Confirmada", "En curso", "Completada", "Cancelada")
    fun validDate(value: String): Boolean = runCatching {
        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
        formatter.isLenient = false
        formatter.parse(value.trim()) != null
    }.getOrDefault(false) && value.trim().matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
    fun validTime(value: String): Boolean = value.trim().matches(Regex("(?:[01]\\d|2[0-3]):[0-5]\\d"))
    fun persist(updated: List<ShootingDay>) {
        val array = JSONArray()
        updated.forEach { item -> array.put(JSONObject().apply {
            put("id", item.id); put("project", item.project); put("date", item.date); put("callTime", item.callTime)
            put("wrapTime", item.wrapTime); put("location", item.location); put("scenes", item.scenes)
            put("notes", item.notes); put("status", item.status); put("updatedAt", item.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        days = updated
    }
    fun resetEditor() {
        editingId = null; project = prefs.getString("cine_title", "") ?: ""; date = ""; callTime = "08:00"; wrapTime = "18:00"
        location = ""; scenes = ""; notes = ""; status = "Planificada"; formError = ""; showEditor = true
    }
    fun editDay(item: ShootingDay) {
        editingId = item.id; project = item.project; date = item.date; callTime = item.callTime; wrapTime = item.wrapTime
        location = item.location; scenes = item.scenes; notes = item.notes; status = item.status; formError = ""; showEditor = true
    }
    val visible = days.filter { filter == "Todas" || it.status == filter }
        .sortedWith(compareBy<ShootingDay> { it.date }.thenBy { it.callTime }.thenBy { it.project.lowercase(java.util.Locale.ROOT) })
    val confirmed = days.count { it.status == "Confirmada" }
    val completed = days.count { it.status == "Completada" }
    ModuleHeader("📅 Planificador de rodaje", "Organiza jornadas, llamados, horarios, localizaciones y escenas de cada producción.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Calendario de jornadas", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Jornadas: ${days.size} · Confirmadas: $confirmed · Completadas: $completed", fontSize = 12.sp)
            Button(onClick = { resetEditor() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Programar jornada") }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("Todas") + statuses).forEach { option ->
            FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option) })
        }
    }
    if (visible.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("No hay jornadas programadas", fontWeight = FontWeight.Bold)
                Text("Crea una jornada para ordenar el calendario de rodaje por fecha y hora.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.date + " · " + item.project.ifBlank { "Proyecto sin asignar" }, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("${item.callTime} – ${item.wrapTime} · ${item.status}", color = Purple, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (item.location.isNotBlank()) Text("Localización: ${item.location}", fontSize = 13.sp)
                if (item.scenes.isNotBlank()) Text("Escenas: ${item.scenes}", fontSize = 13.sp)
                if (item.notes.isNotBlank()) Text(item.notes, fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editDay(item) }) { Text("Editar") }
                    TextButton(onClick = { persist(days.filterNot { it.id == item.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                }
            }
        }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Programar jornada" else "Editar jornada") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Película / miniserie") }, singleLine = true)
            OutlinedTextField(date, { date = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha (AAAA-MM-DD) *") }, singleLine = true, placeholder = { Text("2027-01-15") })
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedTextField(callTime, { callTime = it }, modifier = Modifier.weight(1f), label = { Text("Llamado (HH:MM)") }, singleLine = true)
                OutlinedTextField(wrapTime, { wrapTime = it }, modifier = Modifier.weight(1f), label = { Text("Fin (HH:MM)") }, singleLine = true)
            }
            OutlinedTextField(location, { location = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Localización") }, singleLine = true)
            OutlinedTextField(scenes, { scenes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Escenas previstas") }, minLines = 2)
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas de jornada / preparación") }, minLines = 3)
            Text("Estado", fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                statuses.chunked(3).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { option -> FilterChip(selected = status == option, onClick = { status = option }, label = { Text(option) }) }
                } }
            }
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            when {
                !validDate(date) -> formError = "Introduce una fecha real con formato AAAA-MM-DD."
                !validTime(callTime) || !validTime(wrapTime) -> formError = "Los horarios deben tener formato HH:MM (24 horas)."
                callTime.trim() >= wrapTime.trim() -> formError = "La hora de fin debe ser posterior al llamado. Divide jornadas nocturnas en registros separados."
                else -> {
                    val now = System.currentTimeMillis()
                    val item = ShootingDay(editingId ?: java.util.UUID.randomUUID().toString(), project.trim(), date.trim(), callTime.trim(), wrapTime.trim(), location.trim(), scenes.trim(), notes.trim(), status, now)
                    persist(if (editingId == null) days + item else days.map { if (it.id == editingId) item else it })
                    showEditor = false
                }
            }
        }) { Text("Guardar jornada") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("Las jornadas se guardan localmente. Los horarios y localizaciones son planificación manual; no verifican disponibilidad de personal, permisos, clima ni transporte.", color = Color.Gray, fontSize = 11.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionTeamCoordinationScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_team_assignments_v1"
    data class TeamAssignment(val id: String, val project: String, val name: String, val department: String, val role: String, val task: String, val date: String, val time: String, val availability: String, val status: String, val contact: String, val notes: String, val updatedAt: Long)
    fun readAssignments(): List<TeamAssignment> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(TeamAssignment(o.optString("id"), o.optString("project"), o.optString("name"), o.optString("department"), o.optString("role"), o.optString("task"), o.optString("date"), o.optString("time"), o.optString("availability", "Por confirmar"), o.optString("status", "Pendiente"), o.optString("contact"), o.optString("notes"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var assignments by remember { mutableStateOf(readAssignments()) }
    var filter by remember { mutableStateOf("Todos") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(prefs.getString("cine_title", "") ?: "") }
    var name by remember { mutableStateOf("") }
    var department by remember { mutableStateOf("Producción") }
    var role by remember { mutableStateOf("") }
    var task by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    var availability by remember { mutableStateOf("Por confirmar") }
    var status by remember { mutableStateOf("Pendiente") }
    var contact by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf("") }
    val departments = listOf("Producción", "Dirección", "Cámara", "Iluminación", "Sonido", "Arte", "Vestuario", "Maquillaje", "Efectos", "Localización", "Logística", "Seguridad", "Edición", "Postproducción", "Reparto", "Otro")
    val availabilityOptions = listOf("Por confirmar", "Disponible", "Reservado", "No disponible")
    val statusOptions = listOf("Pendiente", "Asignado", "En curso", "Completado", "Cancelado")
    fun validDate(value: String): Boolean = runCatching {
        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
        formatter.isLenient = false
        formatter.parse(value.trim()) != null
    }.getOrDefault(false) && value.trim().matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
    fun persist(updated: List<TeamAssignment>) {
        val array = JSONArray()
        updated.forEach { item -> array.put(JSONObject().apply {
            put("id", item.id); put("project", item.project); put("name", item.name); put("department", item.department)
            put("role", item.role); put("task", item.task); put("date", item.date); put("time", item.time)
            put("availability", item.availability); put("status", item.status); put("contact", item.contact)
            put("notes", item.notes); put("updatedAt", item.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        assignments = updated
    }
    fun resetEditor() {
        editingId = null; project = prefs.getString("cine_title", "") ?: ""; name = ""; department = "Producción"
        role = ""; task = ""; date = ""; time = ""; availability = "Por confirmar"; status = "Pendiente"
        contact = ""; notes = ""; formError = ""; showEditor = true
    }
    fun editAssignment(item: TeamAssignment) {
        editingId = item.id; project = item.project; name = item.name; department = item.department
        role = item.role; task = item.task; date = item.date; time = item.time; availability = item.availability
        status = item.status; contact = item.contact; notes = item.notes; formError = ""; showEditor = true
    }
    val visible = assignments.filter { filter == "Todos" || it.status == filter }
        .sortedWith(compareBy<TeamAssignment> { it.date.ifBlank { "9999-99-99" } }.thenBy { it.department }.thenBy { it.name.lowercase(java.util.Locale.ROOT) })
    val active = assignments.count { it.status in listOf("Asignado", "En curso") }
    val completed = assignments.count { it.status == "Completado" }
    val unavailable = assignments.count { it.availability == "No disponible" }
    ModuleHeader("👥 Centro de coordinación de equipo", "Organiza personal, departamentos, responsabilidades, asignaciones y disponibilidad declarada para cada producción.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Resumen del equipo", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Registros: " + assignments.size + " · Activos: " + active + " · Completados: " + completed, fontSize = 12.sp)
            Text("Marcados no disponibles: " + unavailable, fontSize = 12.sp, color = Color.Gray)
            Button(onClick = { resetEditor() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Añadir integrante o asignación") }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("Todos") + statusOptions).forEach { option ->
            FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option) })
        }
    }
    if (visible.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("No hay asignaciones registradas", fontWeight = FontWeight.Bold)
                Text("Añade integrantes y define sus departamentos, tareas y disponibilidad.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(item.department + " · " + item.role, color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                if (item.project.isNotBlank()) Text("Producción: " + item.project, fontSize = 12.sp)
                if (item.task.isNotBlank()) Text("Responsabilidad: " + item.task, fontSize = 13.sp)
                if (item.date.isNotBlank()) Text("Fecha: " + item.date + if (item.time.isNotBlank()) " · " + item.time else "", fontSize = 12.sp)
                Text("Disponibilidad: " + item.availability + " · Estado: " + item.status, fontSize = 12.sp)
                if (item.contact.isNotBlank()) Text("Contacto: " + item.contact, fontSize = 12.sp)
                if (item.notes.isNotBlank()) Text("Notas: " + item.notes, fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editAssignment(item) }) { Text("Editar") }
                    TextButton(onClick = { persist(assignments.filterNot { it.id == item.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                }
            }
        }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Nueva asignación de equipo" else "Editar asignación") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Película / miniserie") }, singleLine = true)
            OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre del integrante *") }, singleLine = true)
            var departmentMenu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { departmentMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Departamento: " + department) }
                DropdownMenu(expanded = departmentMenu, onDismissRequest = { departmentMenu = false }) {
                    departments.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { department = option; departmentMenu = false }) }
                }
            }
            OutlinedTextField(role, { role = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Cargo / especialidad") }, singleLine = true)
            OutlinedTextField(task, { task = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Tarea o responsabilidad") }, minLines = 2)
            OutlinedTextField(date, { date = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha de asignación (AAAA-MM-DD, opcional)") }, singleLine = true)
            OutlinedTextField(time, { time = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Hora (HH:MM, opcional)") }, singleLine = true)
            Text("Disponibilidad declarada", fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                availabilityOptions.forEach { option -> FilterChip(selected = availability == option, onClick = { availability = option }, label = { Text(option) }) }
            }
            Text("Estado de la asignación", fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                statusOptions.forEach { option -> FilterChip(selected = status == option, onClick = { status = option }, label = { Text(option) }) }
            }
            OutlinedTextField(contact, { contact = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Contacto (opcional)") }, singleLine = true)
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas") }, minLines = 2)
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            when {
                name.isBlank() -> formError = "Escribe el nombre del integrante."
                date.isNotBlank() && !validDate(date) -> formError = "La fecha debe ser real y usar AAAA-MM-DD."
                time.isNotBlank() && !time.trim().matches(Regex("(?:[01]\\d|2[0-3]):[0-5]\\d")) -> formError = "La hora debe usar formato HH:MM (24 horas)."
                else -> {
                    val item = TeamAssignment(editingId ?: java.util.UUID.randomUUID().toString(), project.trim(), name.trim(), department, role.trim(), task.trim(), date.trim(), time.trim(), availability, status, contact.trim(), notes.trim(), System.currentTimeMillis())
                    persist(if (editingId == null) assignments + item else assignments.map { if (it.id == editingId) item else it })
                    showEditor = false
                }
            }
        }) { Text("Guardar asignación") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("La disponibilidad y los contactos son datos declarados manualmente. Este centro no confirma asistencia, no contacta al personal ni sincroniza calendarios externos.", color = Color.Gray, fontSize = 11.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionCallSheetScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_call_sheets_v1"
    data class CallSheet(val id: String, val project: String, val date: String, val callTime: String, val location: String, val address: String, val cast: String, val crew: String, val scenes: String, val contacts: String, val emergency: String, val instructions: String, val status: String, val updatedAt: Long)
    fun readSheets(): List<CallSheet> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(CallSheet(o.optString("id"), o.optString("project"), o.optString("date"), o.optString("callTime"), o.optString("location"), o.optString("address"), o.optString("cast"), o.optString("crew"), o.optString("scenes"), o.optString("contacts"), o.optString("emergency"), o.optString("instructions"), o.optString("status", "Borrador"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var sheets by remember { mutableStateOf(readSheets()) }
    var filter by remember { mutableStateOf("Todas") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(prefs.getString("cine_title", "") ?: "") }
    var date by remember { mutableStateOf("") }
    var callTime by remember { mutableStateOf("07:00") }
    var location by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var cast by remember { mutableStateOf("") }
    var crew by remember { mutableStateOf("") }
    var scenes by remember { mutableStateOf("") }
    var contacts by remember { mutableStateOf("") }
    var emergency by remember { mutableStateOf("") }
    var instructions by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Borrador") }
    var formError by remember { mutableStateOf("") }
    val statuses = listOf("Borrador", "Listo para enviar", "Confirmado", "Cerrado")
    fun validDate(value: String): Boolean = runCatching {
        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
        formatter.isLenient = false
        formatter.parse(value.trim()) != null
    }.getOrDefault(false) && value.trim().matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
    fun persist(updated: List<CallSheet>) {
        val array = JSONArray()
        updated.forEach { item -> array.put(JSONObject().apply {
            put("id", item.id); put("project", item.project); put("date", item.date); put("callTime", item.callTime)
            put("location", item.location); put("address", item.address); put("cast", item.cast); put("crew", item.crew)
            put("scenes", item.scenes); put("contacts", item.contacts); put("emergency", item.emergency)
            put("instructions", item.instructions); put("status", item.status); put("updatedAt", item.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        sheets = updated
    }
    fun resetEditor() {
        editingId = null; project = prefs.getString("cine_title", "") ?: ""; date = ""; callTime = "07:00"
        location = ""; address = ""; cast = ""; crew = ""; scenes = ""; contacts = ""; emergency = ""; instructions = ""
        status = "Borrador"; formError = ""; showEditor = true
    }
    fun editSheet(item: CallSheet) {
        editingId = item.id; project = item.project; date = item.date; callTime = item.callTime; location = item.location
        address = item.address; cast = item.cast; crew = item.crew; scenes = item.scenes; contacts = item.contacts
        emergency = item.emergency; instructions = item.instructions; status = item.status; formError = ""; showEditor = true
    }
    val visible = sheets.filter { filter == "Todas" || it.status == filter }
        .sortedWith(compareBy<CallSheet> { it.date }.thenBy { it.callTime }.thenBy { it.project.lowercase(java.util.Locale.ROOT) })
    val ready = sheets.count { it.status == "Listo para enviar" || it.status == "Confirmado" }
    ModuleHeader("📋 Centro de producción y llamados", "Prepara hojas de llamado con reparto, equipo, escenas, localización, contactos e instrucciones para cada jornada.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hojas de llamado", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Hojas guardadas: " + sheets.size + " · Listas o confirmadas: " + ready, fontSize = 12.sp)
            Button(onClick = { resetEditor() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Crear hoja de llamado") }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("Todas") + statuses).forEach { option ->
            FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option) })
        }
    }
    if (visible.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Todavía no hay hojas de llamado", fontWeight = FontWeight.Bold)
                Text("Crea una hoja para reunir la información esencial de una jornada de producción.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.project.ifBlank { "Producción sin título" }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(item.date + " · Llamado " + item.callTime + " · " + item.status, color = Purple, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (item.location.isNotBlank()) Text("Localización: " + item.location, fontSize = 13.sp)
                if (item.address.isNotBlank()) Text("Dirección: " + item.address, fontSize = 12.sp)
                if (item.cast.isNotBlank()) Text("Reparto:\n" + item.cast, fontSize = 12.sp)
                if (item.crew.isNotBlank()) Text("Equipo:\n" + item.crew, fontSize = 12.sp)
                if (item.scenes.isNotBlank()) Text("Escenas:\n" + item.scenes, fontSize = 12.sp)
                if (item.contacts.isNotBlank()) Text("Contactos:\n" + item.contacts, fontSize = 12.sp)
                if (item.emergency.isNotBlank()) Text("Emergencias: " + item.emergency, fontSize = 12.sp)
                if (item.instructions.isNotBlank()) Text("Instrucciones:\n" + item.instructions, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editSheet(item) }) { Text("Editar hoja") }
                    TextButton(onClick = { persist(sheets.filterNot { it.id == item.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                }
            }
        }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Nueva hoja de llamado" else "Editar hoja de llamado") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Película / miniserie") }, singleLine = true)
            OutlinedTextField(date, { date = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha (AAAA-MM-DD) *") }, singleLine = true, placeholder = { Text("2027-01-15") })
            OutlinedTextField(callTime, { callTime = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Hora de llamado (HH:MM) *") }, singleLine = true)
            OutlinedTextField(location, { location = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Localización / set") }, singleLine = true)
            OutlinedTextField(address, { address = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Dirección y punto de acceso") }, minLines = 2)
            OutlinedTextField(cast, { cast = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Reparto y horarios individuales") }, minLines = 3)
            OutlinedTextField(crew, { crew = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Equipo técnico y horarios") }, minLines = 3)
            OutlinedTextField(scenes, { scenes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Escenas, orden y requerimientos") }, minLines = 3)
            OutlinedTextField(contacts, { contacts = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Contactos de producción") }, minLines = 2)
            OutlinedTextField(emergency, { emergency = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Información de emergencia / seguridad") }, minLines = 2)
            OutlinedTextField(instructions, { instructions = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Instrucciones, vestuario, comida y notas") }, minLines = 3)
            Text("Estado", fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                statuses.forEach { option -> FilterChip(selected = status == option, onClick = { status = option }, label = { Text(option) }) }
            }
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            when {
                !validDate(date) -> formError = "Introduce una fecha real con formato AAAA-MM-DD."
                !callTime.trim().matches(Regex("(?:[01]\\d|2[0-3]):[0-5]\\d")) -> formError = "La hora debe tener formato HH:MM (24 horas)."
                project.isBlank() -> formError = "Escribe el nombre de la producción."
                else -> {
                    val item = CallSheet(editingId ?: java.util.UUID.randomUUID().toString(), project.trim(), date.trim(), callTime.trim(), location.trim(), address.trim(), cast.trim(), crew.trim(), scenes.trim(), contacts.trim(), emergency.trim(), instructions.trim(), status, System.currentTimeMillis())
                    persist(if (editingId == null) sheets + item else sheets.map { if (it.id == editingId) item else it })
                    showEditor = false
                }
            }
        }) { Text("Guardar hoja") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("Las hojas se guardan localmente en este dispositivo. Los datos de reparto, equipo, contactos y seguridad son introducidos manualmente; el módulo no envía llamados ni verifica disponibilidad, clima, permisos o servicios de emergencia.", color = Color.Gray, fontSize = 11.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionDirectionScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_direction_items_v1"
    data class DirectionItem(val id: String, val project: String, val episode: String, val scene: String, val department: String, val title: String, val details: String, val assignedTo: String, val priority: String, val status: String, val updatedAt: Long)
    fun readItems(): List<DirectionItem> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(DirectionItem(o.optString("id"), o.optString("project"), o.optString("episode"), o.optString("scene"), o.optString("department", "Técnica"), o.optString("title"), o.optString("details"), o.optString("assignedTo"), o.optString("priority", "Media"), o.optString("status", "Pendiente"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var items by remember { mutableStateOf(readItems()) }
    var filterDepartment by remember { mutableStateOf("Todos") }
    var filterStatus by remember { mutableStateOf("Todos") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(prefs.getString("cine_title", "") ?: "") }
    var episode by remember { mutableStateOf("") }
    var scene by remember { mutableStateOf("") }
    var department by remember { mutableStateOf("Iluminación") }
    var title by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var assignedTo by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("Media") }
    var status by remember { mutableStateOf("Pendiente") }
    var formError by remember { mutableStateOf("") }
    val departments = listOf("Iluminación", "Sonido", "Localización", "Utilería", "Vestuario", "Maquillaje", "Cámara", "Arte", "Efectos", "Seguridad", "Logística", "Técnica")
    val statuses = listOf("Pendiente", "En preparación", "Listo")
    val priorities = listOf("Baja", "Media", "Alta", "Crítica")
    fun persist(updated: List<DirectionItem>) {
        val array = JSONArray()
        updated.forEach { item -> array.put(JSONObject().apply {
            put("id", item.id); put("project", item.project); put("episode", item.episode); put("scene", item.scene)
            put("department", item.department); put("title", item.title); put("details", item.details)
            put("assignedTo", item.assignedTo); put("priority", item.priority); put("status", item.status); put("updatedAt", item.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        items = updated
    }
    fun resetEditor() {
        editingId = null; project = prefs.getString("cine_title", "") ?: ""; episode = ""; scene = ""; department = "Iluminación"
        title = ""; details = ""; assignedTo = ""; priority = "Media"; status = "Pendiente"; formError = ""; showEditor = true
    }
    fun editItem(item: DirectionItem) {
        editingId = item.id; project = item.project; episode = item.episode; scene = item.scene; department = item.department
        title = item.title; details = item.details; assignedTo = item.assignedTo; priority = item.priority; status = item.status
        formError = ""; showEditor = true
    }
    val visible = items.filter { (filterDepartment == "Todos" || it.department == filterDepartment) && (filterStatus == "Todos" || it.status == filterStatus) }
        .sortedWith(compareBy<DirectionItem> { it.project.lowercase(java.util.Locale.ROOT) }.thenBy { it.episode }.thenBy { it.scene }.thenBy { it.department })
    val readyCount = items.count { it.status == "Listo" }
    val pendingCount = items.count { it.status == "Pendiente" }
    ModuleHeader("🎥 Centro de dirección audiovisual", "Controla las necesidades técnicas y artísticas de cada escena antes del rodaje.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Preparación de producción", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Requisitos: ${items.size} · Pendientes: $pendingCount · Listos: $readyCount", fontSize = 12.sp)
            Button(onClick = { resetEditor() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Añadir requisito") }
        }
    }
    Text("Departamento", fontWeight = FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("Todos") + departments).forEach { option ->
            FilterChip(selected = filterDepartment == option, onClick = { filterDepartment = option }, label = { Text(option) })
        }
    }
    Text("Estado", fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("Todos") + statuses).forEach { option ->
            FilterChip(selected = filterStatus == option, onClick = { filterStatus = option }, label = { Text(option) })
        }
    }
    if (visible.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("No hay requisitos registrados", fontWeight = FontWeight.Bold)
                Text("Añade necesidades de iluminación, sonido, localización, utilería y otros departamentos.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${item.project.ifBlank { "Proyecto sin asignar" }} · Episodio ${item.episode.ifBlank { "—" }} · Escena ${item.scene.ifBlank { "—" }}", color = Purple, fontSize = 12.sp)
                Text("${item.department} · ${item.status} · Prioridad ${item.priority}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (item.assignedTo.isNotBlank()) Text("Responsable: ${item.assignedTo}", fontSize = 12.sp)
                if (item.details.isNotBlank()) Text(item.details, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editItem(item) }) { Text("Editar") }
                    TextButton(onClick = { persist(items.filterNot { it.id == item.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                }
            }
        }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Nuevo requisito" else "Editar requisito") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Película / miniserie") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedTextField(episode, { episode = it }, modifier = Modifier.weight(1f), label = { Text("Episodio") }, singleLine = true)
                OutlinedTextField(scene, { scene = it }, modifier = Modifier.weight(1f), label = { Text("Escena") }, singleLine = true)
            }
            Text("Departamento", fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                departments.chunked(2).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { option -> FilterChip(selected = department == option, onClick = { department = option }, label = { Text(option) }) }
                } }
            }
            OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Requisito *") }, singleLine = true)
            OutlinedTextField(details, { details = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Detalles / especificaciones") }, minLines = 3)
            OutlinedTextField(assignedTo, { assignedTo = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Responsable") }, singleLine = true)
            Text("Prioridad", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                priorities.forEach { option -> FilterChip(selected = priority == option, onClick = { priority = option }, label = { Text(option) }) }
            }
            Text("Estado", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                statuses.forEach { option -> FilterChip(selected = status == option, onClick = { status = option }, label = { Text(option) }) }
            }
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            val cleanTitle = title.trim()
            if (cleanTitle.isBlank()) formError = "Escribe el requisito que se necesita preparar."
            else {
                val now = System.currentTimeMillis()
                val item = DirectionItem(editingId ?: java.util.UUID.randomUUID().toString(), project.trim(), episode.trim(), scene.trim(), department, cleanTitle, details.trim(), assignedTo.trim(), priority, status, now)
                persist(if (editingId == null) items + item else items.map { if (it.id == editingId) item else it })
                showEditor = false
            }
        }) { Text("Guardar requisito") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("Los requisitos se guardan localmente en este dispositivo. Este centro sirve para planificación; no confirma disponibilidad real de equipo, personal ni localizaciones.", color = Color.Gray, fontSize = 11.sp)
}

@Composable
private fun ProductionSceneDossierScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var refreshKey by remember { mutableStateOf(0) }
    val scripts = remember(refreshKey) {
        runCatching {
            val array = JSONArray(prefs.getString("production_scripts_v1", "[]") ?: "[]")
            buildList {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    add(o)
                }
            }
        }.getOrDefault(emptyList())
    }
    val shots = remember(refreshKey) {
        runCatching {
            val array = JSONArray(prefs.getString("production_storyboard_shots_v1", "[]") ?: "[]")
            buildList {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    add(o)
                }
            }
        }.getOrDefault(emptyList())
    }
    val continuity = remember(refreshKey) {
        runCatching {
            val array = JSONArray(prefs.getString("production_continuity_records_v1", "[]") ?: "[]")
            buildList {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    add(o)
                }
            }
        }.getOrDefault(emptyList())
    }
    val projects = remember(scripts, shots, continuity) {
        (scripts.map { it.optString("project").trim() } +
            shots.map { it.optString("project").trim() } +
            continuity.map { it.optString("project").trim() })
            .filter { it.isNotBlank() }.distinct().sorted()
    }
    var selectedProject by remember(projects) {
        mutableStateOf(projects.firstOrNull() ?: (prefs.getString("cine_title", "") ?: "").ifBlank { "Todos los proyectos" })
    }
    val projectScripts = scripts.filter { selectedProject == "Todos los proyectos" || it.optString("project").trim().equals(selectedProject, true) }
        .sortedWith(compareBy<JSONObject> { it.optString("episode") }.thenBy { it.optString("sceneNumber") })
    val projectShots = shots.filter { selectedProject == "Todos los proyectos" || it.optString("project").trim().equals(selectedProject, true) }
        .sortedWith(compareBy<JSONObject> { it.optString("episode") }.thenBy { it.optString("scene") }.thenBy { it.optString("number") })
    val projectContinuity = continuity.filter { selectedProject == "Todos los proyectos" || it.optString("project").trim().equals(selectedProject, true) }
    ModuleHeader("🎬 Fichas integradas de producción", "Reúne guion, storyboard y continuidad en una vista de trabajo por proyecto, sin duplicar los datos originales.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Resumen del proyecto", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Escenas: ${projectScripts.size} · Planos: ${projectShots.size} · Referencias de continuidad: ${projectContinuity.size}", fontSize = 12.sp)
            Text("Los datos se leen de los tres centros existentes. Edita cada elemento desde su módulo original.", color = Color.Gray, fontSize = 12.sp)
            OutlinedButton(onClick = { refreshKey++ }, modifier = Modifier.fillMaxWidth()) { Text("Actualizar información") }
        }
    }
    if (projects.isNotEmpty()) {
        Text("Proyecto", fontWeight = FontWeight.SemiBold)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            projects.forEach { name ->
                FilterChip(selected = selectedProject == name, onClick = { selectedProject = name }, label = { Text(name) })
            }
            FilterChip(selected = selectedProject == "Todos los proyectos", onClick = { selectedProject = "Todos los proyectos" }, label = { Text("Todos los proyectos") })
        }
    }
    if (projectScripts.isEmpty() && projectShots.isEmpty() && projectContinuity.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Todavía no hay material de producción", fontWeight = FontWeight.Bold)
                Text("Añade escenas en Guiones, planos en Storyboard y referencias en Continuidad. Aquí aparecerán reunidos por proyecto.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
    if (projectScripts.isNotEmpty()) {
        Text("Guion y escenas", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        projectScripts.forEach { sceneItem ->
            val episode = sceneItem.optString("episode")
            val sceneNo = sceneItem.optString("sceneNumber")
            val sceneShots = projectShots.filter {
                it.optString("episode").equals(episode, true) &&
                    it.optString("scene").equals(sceneNo, true)
            }
            Card(shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Episodio ${episode.ifBlank { "—" }} · Escena ${sceneNo.ifBlank { "—" }} · ${sceneItem.optString("title")}", fontWeight = FontWeight.Bold)
                    Text("Estado: ${sceneItem.optString("status", "Borrador")} · Versión: ${sceneItem.optString("version", "1")}", color = Purple, fontSize = 12.sp)
                    if (sceneItem.optString("location").isNotBlank()) Text("Localización: ${sceneItem.optString("location")} · ${sceneItem.optString("timeOfDay")}", fontSize = 12.sp)
                    if (sceneItem.optString("characters").isNotBlank()) Text("Personajes: ${sceneItem.optString("characters")}", fontSize = 12.sp)
                    if (sceneItem.optString("action").isNotBlank()) Text("Acción: ${sceneItem.optString("action")}", fontSize = 13.sp)
                    if (sceneItem.optString("dialogue").isNotBlank()) Text("Diálogo:\n${sceneItem.optString("dialogue")}", fontSize = 13.sp)
                    Divider()
                    Text("Storyboard vinculado: ${sceneShots.size} planos", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    sceneShots.forEach { shot ->
                        Text("• ${shot.optString("number").ifBlank { "Plano" }} — ${shot.optString("title")} | ${shot.optString("framing")} | ${shot.optString("angle")} | ${shot.optString("movement")}", fontSize = 12.sp)
                        if (shot.optString("visual").isNotBlank()) Text("  Referencia: ${shot.optString("visual")}", fontSize = 12.sp, color = Color.Gray)
                    }
                }
            }
        }
    }
    if (projectShots.isNotEmpty() && projectScripts.isEmpty()) {
        Text("Planos de storyboard", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        projectShots.forEach { shot ->
            Card(shape = RoundedCornerShape(13.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${shot.optString("title")} · Plano ${shot.optString("number")}", fontWeight = FontWeight.Bold)
                    Text("Episodio ${shot.optString("episode")} · Escena ${shot.optString("scene")} · ${shot.optString("framing")} · ${shot.optString("movement")}", fontSize = 12.sp)
                }
            }
        }
    }
    if (projectContinuity.isNotEmpty()) {
        Text("Referencias de continuidad", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        projectContinuity.forEach { record ->
            Card(shape = RoundedCornerShape(13.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${record.optString("type")} · ${record.optString("name")}", fontWeight = FontWeight.Bold)
                    if (record.optString("episodeScene").isNotBlank()) Text("Referencia: ${record.optString("episodeScene")}", fontSize = 12.sp)
                    if (record.optString("appearance").isNotBlank()) Text("Apariencia: ${record.optString("appearance")}", fontSize = 12.sp)
                    if (record.optString("voice").isNotBlank()) Text("Voz: ${record.optString("voice")}", fontSize = 12.sp)
                    if (record.optString("notes").isNotBlank()) Text(record.optString("notes"), fontSize = 12.sp)
                }
            }
        }
    }
    Text("Esta vista consolida información existente y es de solo lectura. No modifica guiones, planos ni fichas originales; los cambios se realizan en sus módulos respectivos. La asociación de planos utiliza proyecto, episodio y número de escena.", color = Color.Gray, fontSize = 11.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoryboardPlanningScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_storyboard_shots_v1"
    data class Shot(val id: String, val project: String, val episode: String, val scene: String, val number: String, val title: String, val framing: String, val angle: String, val movement: String, val duration: String, val visual: String, val notes: String, val updatedAt: Long)
    fun readShots(): List<Shot> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(Shot(o.optString("id"), o.optString("project"), o.optString("episode"), o.optString("scene"), o.optString("number"), o.optString("title"), o.optString("framing"), o.optString("angle"), o.optString("movement"), o.optString("duration"), o.optString("visual"), o.optString("notes"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var shots by remember { mutableStateOf(readShots()) }
    var filter by remember { mutableStateOf("Todos") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(prefs.getString("cine_title", "") ?: "") }
    var episode by remember { mutableStateOf("") }
    var scene by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var framing by remember { mutableStateOf("Plano general") }
    var angle by remember { mutableStateOf("Normal") }
    var movement by remember { mutableStateOf("Fija") }
    var duration by remember { mutableStateOf("") }
    var visual by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf("") }
    val framings = listOf("Gran plano general", "Plano general", "Plano entero", "Plano medio", "Primer plano", "Primerísimo primer plano", "Detalle")
    val angles = listOf("Normal", "Picado", "Contrapicado", "Cenital", "Nadir", "Holandés")
    val movements = listOf("Fija", "Paneo", "Tilt", "Travelling", "Dolly", "Zoom", "Seguimiento", "Cámara en mano")
    fun persist(updated: List<Shot>) {
        val array = JSONArray()
        updated.forEach { item -> array.put(JSONObject().apply {
            put("id", item.id); put("project", item.project); put("episode", item.episode); put("scene", item.scene); put("number", item.number)
            put("title", item.title); put("framing", item.framing); put("angle", item.angle); put("movement", item.movement)
            put("duration", item.duration); put("visual", item.visual); put("notes", item.notes); put("updatedAt", item.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        shots = updated
    }
    fun resetEditor() {
        editingId = null; project = prefs.getString("cine_title", "") ?: ""; episode = ""; scene = ""; number = ""; title = ""
        framing = "Plano general"; angle = "Normal"; movement = "Fija"; duration = ""; visual = ""; notes = ""; formError = ""; showEditor = true
    }
    fun editShot(item: Shot) {
        editingId = item.id; project = item.project; episode = item.episode; scene = item.scene; number = item.number; title = item.title
        framing = item.framing; angle = item.angle; movement = item.movement; duration = item.duration; visual = item.visual; notes = item.notes
        formError = ""; showEditor = true
    }
    val visible = shots.filter { filter == "Todos" || it.project == filter }
        .sortedWith(compareBy<Shot> { it.project.lowercase(java.util.Locale.ROOT) }.thenBy { it.episode }.thenBy { it.scene }.thenBy { it.number })
    val projects = listOf("Todos") + shots.map { it.project }.filter { it.isNotBlank() }.distinct().sorted()
    ModuleHeader("🎞️ Storyboard y planificación de planos", "Desglosa cada escena en planos y define encuadre, ángulo, movimiento y referencia visual.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Plan de rodaje visual", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Planos registrados: ${shots.size} · Proyectos: ${shots.map { it.project }.filter { it.isNotBlank() }.distinct().size}", fontSize = 12.sp)
            Button(onClick = { resetEditor() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Añadir plano") }
        }
    }
    if (projects.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        projects.forEach { item -> FilterChip(selected = filter == item, onClick = { filter = item }, label = { Text(item) }) }
    }
    if (visible.isEmpty()) Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Todavía no hay planos", fontWeight = FontWeight.Bold)
            Text("Añade el primer plano y vincúlalo con su proyecto, episodio y escena.", color = Color.Gray, fontSize = 13.sp)
        }
    }
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${item.number.ifBlank { "Plano" }} · ${item.title}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${item.project.ifBlank { "Proyecto sin asignar" }} · Episodio ${item.episode.ifBlank { "—" }} · Escena ${item.scene.ifBlank { "—" }}", color = Purple, fontSize = 12.sp)
                Text("${item.framing} · Ángulo ${item.angle} · ${item.movement}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (item.duration.isNotBlank()) Text("Duración estimada: ${item.duration}", fontSize = 12.sp)
                if (item.visual.isNotBlank()) Text("Referencia visual: ${item.visual}", fontSize = 13.sp)
                if (item.notes.isNotBlank()) Text("Notas: ${item.notes}", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editShot(item) }) { Text("Editar") }
                    TextButton(onClick = { persist(shots.filterNot { it.id == item.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                }
            }
        }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Nuevo plano" else "Editar plano") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Película / miniserie") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedTextField(episode, { episode = it }, modifier = Modifier.weight(1f), label = { Text("Episodio") }, singleLine = true)
                OutlinedTextField(scene, { scene = it }, modifier = Modifier.weight(1f), label = { Text("Escena") }, singleLine = true)
                OutlinedTextField(number, { number = it }, modifier = Modifier.weight(1f), label = { Text("Plano") }, singleLine = true)
            }
            OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Descripción breve *") }, singleLine = true)
            Text("Encuadre", fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                framings.chunked(2).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { option -> FilterChip(selected = framing == option, onClick = { framing = option }, label = { Text(option) }) }
                } }
            }
            Text("Ángulo de cámara", fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                angles.chunked(3).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { option -> FilterChip(selected = angle == option, onClick = { angle = option }, label = { Text(option) }) }
                } }
            }
            Text("Movimiento", fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                movements.chunked(2).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { option -> FilterChip(selected = movement == option, onClick = { movement = option }, label = { Text(option) }) }
                } }
            }
            OutlinedTextField(duration, { duration = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Duración estimada (ej. 8 s)") }, singleLine = true)
            OutlinedTextField(visual, { visual = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Referencia visual / prompt") }, minLines = 3)
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas de producción") }, minLines = 2)
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            val cleanTitle = title.trim()
            if (cleanTitle.isBlank()) formError = "Describe el plano para poder guardarlo."
            else {
                val now = System.currentTimeMillis()
                val item = Shot(editingId ?: java.util.UUID.randomUUID().toString(), project.trim(), episode.trim(), scene.trim(), number.trim(), cleanTitle, framing, angle, movement, duration.trim(), visual.trim(), notes.trim(), now)
                persist(if (editingId == null) shots + item else shots.map { if (it.id == editingId) item else it })
                showEditor = false
            }
        }) { Text("Guardar plano") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("El storyboard guarda fichas de planificación localmente. Las referencias visuales son texto descriptivo; no generan imágenes ni sincronizan automáticamente con herramientas externas.", color = Color.Gray, fontSize = 11.sp)
}

@Composable
fun ProductionContinuityCenterScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_continuity_records_v1"
    data class ContinuityRecord(val id: String, val project: String, val type: String, val name: String, val episodeScene: String, val appearance: String, val voice: String, val notes: String, val updatedAt: Long)
    fun readRecords(): List<ContinuityRecord> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(ContinuityRecord(o.optString("id"), o.optString("project"), o.optString("type", "Personaje"), o.optString("name"), o.optString("episodeScene"), o.optString("appearance"), o.optString("voice"), o.optString("notes"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var records by remember { mutableStateOf(readRecords()) }
    var filter by remember { mutableStateOf("Todos") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(prefs.getString("cine_title", "") ?: "") }
    var type by remember { mutableStateOf("Personaje") }
    var name by remember { mutableStateOf("") }
    var episodeScene by remember { mutableStateOf("") }
    var appearance by remember { mutableStateOf("") }
    var voice by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf("") }
    fun persist(updated: List<ContinuityRecord>) {
        val array = JSONArray()
        updated.forEach { record -> array.put(JSONObject().apply {
            put("id", record.id); put("project", record.project); put("type", record.type); put("name", record.name)
            put("episodeScene", record.episodeScene); put("appearance", record.appearance); put("voice", record.voice)
            put("notes", record.notes); put("updatedAt", record.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        records = updated
    }
    fun newRecord() {
        editingId = null; project = prefs.getString("cine_title", "") ?: ""; type = "Personaje"
        name = ""; episodeScene = ""; appearance = ""; voice = ""; notes = ""; formError = ""; showEditor = true
    }
    fun editRecord(record: ContinuityRecord) {
        editingId = record.id; project = record.project; type = record.type; name = record.name
        episodeScene = record.episodeScene; appearance = record.appearance; voice = record.voice; notes = record.notes
        formError = ""; showEditor = true
    }
    val visible = records.filter { filter == "Todos" || it.type == filter }
        .sortedWith(compareBy<ContinuityRecord> { it.project.lowercase(java.util.Locale.ROOT) }.thenBy { it.type }.thenBy { it.name.lowercase(java.util.Locale.ROOT) })
    val characterCount = records.count { it.type == "Personaje" }
    val sceneCount = records.count { it.type == "Escena" }
    val propCount = records.count { it.type == "Vestuario / objeto" }
    ModuleHeader("🎬 Centro de continuidad audiovisual", "Conserva referencias de personajes, escenas, vestuario y objetos para mantener coherencia entre episodios y secuencias.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Biblioteca de continuidad", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Personajes: $characterCount", fontSize = 12.sp)
                Text("Escenas: $sceneCount", fontSize = 12.sp)
                Text("Vestuario/objetos: $propCount", fontSize = 12.sp)
            }
            Text("Proyecto actual de Cine IA: " + (prefs.getString("cine_title", "")?.ifBlank { "Sin título" } ?: "Sin título"), color = Color.Gray, fontSize = 12.sp)
            Button(onClick = { newRecord() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Añadir referencia") }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        listOf("Todos", "Personaje", "Escena", "Vestuario / objeto").forEach { item ->
            FilterChip(selected = filter == item, onClick = { filter = item }, label = { Text(item) })
        }
    }
    if (visible.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Todavía no hay referencias guardadas", fontWeight = FontWeight.Bold)
                Text("Añade una ficha por personaje, escena, vestuario u objeto importante. Puedes asociarla a una película o miniserie.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
    visible.forEach { record ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(record.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(record.type + " · " + record.project.ifBlank { "Proyecto sin asignar" }, color = Purple, fontSize = 12.sp)
                if (record.episodeScene.isNotBlank()) Text("Episodio / escena: " + record.episodeScene, fontSize = 12.sp)
                if (record.appearance.isNotBlank()) Text("Apariencia / detalles: " + record.appearance, fontSize = 13.sp)
                if (record.voice.isNotBlank()) Text("Voz / sonido: " + record.voice, fontSize = 13.sp)
                if (record.notes.isNotBlank()) Text("Continuidad: " + record.notes, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editRecord(record) }) { Text("Editar") }
                    TextButton(onClick = { persist(records.filterNot { it.id == record.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                }
            }
        }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Nueva referencia" else "Editar referencia") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Película / miniserie") }, singleLine = true)
            Text("Tipo de referencia", fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("Personaje", "Escena", "Vestuario / objeto").forEach { option ->
                    FilterChip(selected = type == option, onClick = { type = option }, label = { Text(option) })
                }
            }
            OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre o identificador *") }, singleLine = true)
            OutlinedTextField(episodeScene, { episodeScene = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Episodio / escena") }, singleLine = true)
            OutlinedTextField(appearance, { appearance = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Apariencia, vestuario o detalles visuales") })
            OutlinedTextField(voice, { voice = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Voz, acento o ambiente sonoro") })
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Reglas de continuidad y observaciones") })
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            val cleanName = name.trim()
            if (cleanName.isBlank()) formError = "Escribe un nombre o identificador."
            else {
                val old = records.firstOrNull { it.id == editingId }
                val item = ContinuityRecord(editingId ?: java.util.UUID.randomUUID().toString(), project.trim(), type, cleanName, episodeScene.trim(), appearance.trim(), voice.trim(), notes.trim(), System.currentTimeMillis())
                persist(if (old == null) records + item else records.map { if (it.id == item.id) item else it })
                showEditor = false
            }
        }) { Text("Guardar referencia") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("Las fichas son referencias de producción guardadas localmente. No generan ni sincronizan automáticamente imágenes, voces o escenas; úsalas como guía para mantener la coherencia creativa.", color = Color.Gray, fontSize = 11.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionTaskCenterScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_tasks_v1"
    data class Task(val id: String, val title: String, val project: String, val description: String, val dueDate: String, val priority: String, val status: String, val createdAt: Long, val updatedAt: Long)
    fun readTasks(): List<Task> = runCatching {
        val array = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            add(Task(o.optString("id"), o.optString("title"), o.optString("project"), o.optString("description"), o.optString("dueDate"), o.optString("priority", "Media"), o.optString("status", "Pendiente"), o.optLong("createdAt"), o.optLong("updatedAt")))
        } }
    }.getOrDefault(emptyList())
    var tasks by remember { mutableStateOf(readTasks()) }
    var filter by remember { mutableStateOf("Todas") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var dueDate by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("Media") }
    var formError by remember { mutableStateOf("") }
    val today = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()) }
    fun persist(updated: List<Task>) {
        val array = JSONArray()
        updated.forEach { task -> array.put(JSONObject().apply {
            put("id", task.id); put("title", task.title); put("project", task.project); put("description", task.description)
            put("dueDate", task.dueDate); put("priority", task.priority); put("status", task.status)
            put("createdAt", task.createdAt); put("updatedAt", task.updatedAt)
        }) }
        prefs.edit().putString(storageKey, array.toString()).apply()
        tasks = updated
    }
    fun openNew() { editingId = null; title = ""; project = ""; description = ""; dueDate = ""; priority = "Media"; formError = ""; showEditor = true }
    fun openEdit(task: Task) { editingId = task.id; title = task.title; project = task.project; description = task.description; dueDate = task.dueDate; priority = task.priority; formError = ""; showEditor = true }
    val visible = tasks.filter { filter == "Todas" || it.status == filter }.sortedWith(compareBy<Task> { if (it.dueDate.isBlank()) "9999-99-99" else it.dueDate }.thenByDescending { it.priority == "Alta" }.thenByDescending { it.updatedAt })
    val pending = tasks.count { it.status == "Pendiente" }
    val inProgress = tasks.count { it.status == "En progreso" }
    val completed = tasks.count { it.status == "Completada" }
    val overdue = tasks.count { it.status != "Completada" && it.dueDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && it.dueDate < today }
    ModuleHeader("📋 Centro de tareas de producción", "Organiza el trabajo de cada proyecto desde la preparación hasta su entrega.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Pendientes" to pending, "En progreso" to inProgress, "Completadas" to completed, "Vencidas" to overdue).forEach { (label, count) ->
            Card(modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp)) { Column(Modifier.padding(9.dp)) { Text(count.toString(), fontWeight = FontWeight.Bold, fontSize = 19.sp); Text(label, fontSize = 10.sp, color = Color.Gray) } }
        }
    }
    Button(onClick = { openNew() }, modifier = Modifier.fillMaxWidth()) { Text("＋ Nueva tarea") }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        listOf("Todas", "Pendiente", "En progreso", "Completada").forEach { item -> FilterChip(selected = filter == item, onClick = { filter = item }, label = { Text(item) }) }
    }
    if (visible.isEmpty()) {
        Card(shape = RoundedCornerShape(16.dp)) { Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (tasks.isEmpty()) "Aún no hay tareas" else "No hay tareas en este filtro", fontWeight = FontWeight.Bold)
            Text("Crea una tarea y asígnala a un proyecto para empezar a dar seguimiento.", color = Color.Gray, fontSize = 13.sp)
        } }
    }
    visible.forEach { task ->
        Card(shape = RoundedCornerShape(16.dp)) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(task.title, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(task.priority, color = if (task.priority == "Alta") Color(0xFFB3261E) else Color(0xFF6750A4), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            }
            if (task.project.isNotBlank()) Text("Proyecto: ${task.project}", fontSize = 12.sp, color = Color.Gray)
            if (task.description.isNotBlank()) Text(task.description, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (task.dueDate.isBlank()) "Sin fecha límite" else "Entrega: ${task.dueDate}" + if (task.status != "Completada" && task.dueDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && task.dueDate < today) " · Vencida" else "", fontSize = 11.sp, color = if (task.status != "Completada" && task.dueDate.isNotBlank() && task.dueDate < today) Color(0xFFB3261E) else Color.Gray)
                Text(task.status, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { openEdit(task) }) { Text("Editar") }
                TextButton(onClick = { val next = if (task.status == "Pendiente") "En progreso" else if (task.status == "En progreso") "Completada" else "Pendiente"; persist(tasks.map { if (it.id == task.id) it.copy(status = next, updatedAt = System.currentTimeMillis()) else it }) }) { Text(if (task.status == "Completada") "Reabrir" else "Avanzar estado") }
                TextButton(onClick = { persist(tasks.filterNot { it.id == task.id }) }) { Text("Eliminar", color = Color(0xFFB3261E)) }
            }
        } }
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false },
        title = { Text(if (editingId == null) "Nueva tarea" else "Editar tarea") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Tarea *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = project, onValueChange = { project = it }, label = { Text("Proyecto (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Detalles") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedTextField(value = dueDate, onValueChange = { dueDate = it }, label = { Text("Fecha límite (AAAA-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Prioridad", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Baja", "Media", "Alta").forEach { p -> FilterChip(selected = priority == p, onClick = { priority = p }, label = { Text(p) }) } }
            if (formError.isNotBlank()) Text(formError, color = Color(0xFFB3261E), fontSize = 12.sp)
        } },
        confirmButton = { Button(onClick = {
            val cleanTitle = title.trim()
            val cleanDate = dueDate.trim()
            val validDate = cleanDate.isBlank() || runCatching {
                val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).apply { isLenient = false }
                formatter.parse(cleanDate) != null && formatter.format(formatter.parse(cleanDate)!!) == cleanDate
            }.getOrDefault(false)
            if (cleanTitle.isBlank()) formError = "Escribe el nombre de la tarea."
            else if (!validDate) formError = "Usa una fecha válida con formato AAAA-MM-DD."
            else {
                val now = System.currentTimeMillis()
                val previous = tasks.firstOrNull { it.id == editingId }
                val task = Task(editingId ?: java.util.UUID.randomUUID().toString(), cleanTitle, project.trim(), description.trim(), cleanDate, priority, previous?.status ?: "Pendiente", previous?.createdAt ?: now, now)
                persist(if (previous == null) tasks + task else tasks.map { if (it.id == task.id) task else it })
                showEditor = false
            }
        }) { Text("Guardar tarea") } },
        dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancelar") } }
    )
    Text("Las tareas se guardan localmente en el dispositivo. Las fechas y estados son de seguimiento manual; no generan avisos automáticos ni publican contenido.", color = Color.Gray, fontSize = 11.sp)
}
@Composable
private fun BackupCenterScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var status by remember { mutableStateOf("Crea una copia completa antes de cambiar de teléfono o reinstalar la aplicación.") }
    var backupJson by remember { mutableStateOf("") }
    var restorePreview by remember { mutableStateOf<JSONObject?>(null) }
    var showRestoreDialog by remember { mutableStateOf(false) }
    fun isSensitiveKey(key: String): Boolean {
        val normalized = key.lowercase(java.util.Locale.ROOT)
        return normalized.contains("token") || normalized.contains("secret") || normalized.contains("api_key") || normalized.contains("apikey") || normalized.contains("password")
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(backupJson.toByteArray(Charsets.UTF_8)) }
                    ?: error("No se pudo abrir el archivo de destino.")
            }.onSuccess { status = "Copia de seguridad exportada correctamente."; Toast.makeText(context, "Respaldo guardado", Toast.LENGTH_SHORT).show() }
             .onFailure { status = "No se pudo exportar el respaldo: ${it.message ?: "error de archivo"}" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("No se pudo leer el archivo seleccionado.")
                require(raw.length <= 20_000_000) { "El archivo supera el tamaño permitido." }
                val backup = JSONObject(raw)
                require(backup.optString("format") == "creador-ia-360-full-backup") { "El archivo no es un respaldo completo de Creador IA 360." }
                require(backup.optInt("schemaVersion") == 1) { "La versión del respaldo no es compatible." }
                require(backup.optString("package") == context.packageName) { "El respaldo pertenece a otra aplicación." }
                val values = backup.optJSONObject("preferences") ?: error("El respaldo no contiene preferencias.")
                require(values.length() > 0) { "El respaldo está vacío." }
                val keys = values.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val entry = values.optJSONObject(key) ?: error("Entrada de respaldo inválida: $key")
                    require(!isSensitiveKey(key)) { "El respaldo contiene un campo privado no admitido." }
                    require(entry.optString("type") in setOf("string", "boolean", "int", "long", "float", "stringSet")) { "Tipo de dato no compatible." }
                    if (entry.optString("type") == "stringSet") require(entry.optJSONArray("value") != null) { "Conjunto de datos inválido." }
                }
                restorePreview = backup
                showRestoreDialog = true
                status = "Respaldo validado. Confirma la restauración para combinar sus datos con los actuales."
            }.onFailure { status = "No se pudo validar el respaldo: ${it.message ?: "archivo inválido"}" }
        }
    }
    fun createBackup(): String {
        val values = JSONObject()
        prefs.all.forEach { (key, value) ->
            if (!isSensitiveKey(key)) {
                val entry = JSONObject()
                when (value) {
                    is String -> entry.put("type", "string").put("value", value)
                    is Boolean -> entry.put("type", "boolean").put("value", value)
                    is Int -> entry.put("type", "int").put("value", value)
                    is Long -> entry.put("type", "long").put("value", value)
                    is Float -> entry.put("type", "float").put("value", value.toDouble())
                    is Set<*> -> entry.put("type", "stringSet").put("value", JSONArray(value.filterIsInstance<String>()))
                    else -> return@forEach
                }
                values.put(key, entry)
            }
        }
        return JSONObject().apply {
            put("format", "creador-ia-360-full-backup")
            put("schemaVersion", 1)
            put("package", context.packageName)
            put("createdAt", System.currentTimeMillis())
            put("preferences", values)
        }.toString(2)
    }
    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text("Confirmar restauración") },
            text = { Text("Se combinarán los datos del respaldo con los actuales. Las claves incluidas en el archivo reemplazarán sus valores actuales; las demás se conservarán. Se omiten credenciales y tokens privados. ¿Deseas continuar?") },
            confirmButton = {
                TextButton(onClick = {
                    val backup = restorePreview
                    if (backup != null) {
                        runCatching {
                            val values = backup.getJSONObject("preferences")
                            val editor = prefs.edit()
                            val keys = values.keys()
                            while (keys.hasNext()) {
                                val key = keys.next(); val entry = values.getJSONObject(key)
                                when (entry.getString("type")) {
                                    "string" -> editor.putString(key, entry.optString("value"))
                                    "boolean" -> editor.putBoolean(key, entry.optBoolean("value"))
                                    "int" -> editor.putInt(key, entry.getInt("value"))
                                    "long" -> editor.putLong(key, entry.getLong("value"))
                                    "float" -> editor.putFloat(key, entry.getDouble("value").toFloat())
                                    "stringSet" -> {
                                        val array = entry.getJSONArray("value")
                                        val set = buildSet { for (i in 0 until array.length()) add(array.getString(i)) }
                                        editor.putStringSet(key, set)
                                    }
                                }
                            }
                            check(editor.commit()) { "No se pudieron guardar todos los datos." }
                        }.onSuccess { status = "Respaldo restaurado. Cierra y vuelve a abrir las secciones para actualizar sus datos."; Toast.makeText(context, "Restauración completada", Toast.LENGTH_LONG).show() }
                         .onFailure { status = "La restauración no se completó: ${it.message ?: "error"}" }
                    }
                    showRestoreDialog = false; restorePreview = null
                }) { Text("Restaurar") }
            },
            dismissButton = { TextButton(onClick = { showRestoreDialog = false; restorePreview = null }) { Text("Cancelar") } }
        )
    }
    ModuleHeader("🛡️ Centro de respaldos", "Protege los datos locales de tus proyectos y módulos con copias JSON que puedes guardar fuera del dispositivo.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Copia completa", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Incluye proyectos, borradores, producciones, ingresos, gastos, presupuestos, acuerdos y configuraciones guardadas en el almacenamiento local compatible.", fontSize = 13.sp)
            Button(onClick = { backupJson = createBackup(); exportLauncher.launch("Creador_IA_360_respaldo.json") }, modifier = Modifier.fillMaxWidth()) { Text("Crear y guardar respaldo") }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Seleccionar respaldo para restaurar") }
            if (status.isNotBlank()) Text(status, fontSize = 12.sp, color = if (status.startsWith("No se pudo") || status.startsWith("La restauración")) Color(0xFFB3261E) else Color(0xFF237547))
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Protección y límites", fontWeight = FontWeight.Bold)
            Text("• Las credenciales, tokens, contraseñas y claves privadas se excluyen del archivo.")
            Text("• La restauración combina datos; no borra claves que no estén en el respaldo.")
            Text("• Los valores incluidos reemplazan los de la misma clave para recuperar el estado guardado.")
            Text("• Guarda el archivo en un lugar seguro. No lo compartas públicamente.")
            Text("• La copia local no sustituye un respaldo externo frecuente.", color = Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
}
@Composable
private fun ReportCenterScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    fun readArray(key: String): List<JSONObject> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) array.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
    }.getOrDefault(emptyList())
    val incomes = remember { readArray("publishing_income_records_v1") }
    val expenses = remember { readArray("financial_expenses_v1") }
    val budgets = remember { readArray("project_budgets_v1") }
    val projects = remember { readProjects(context) }
    var pendingCsv by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(pendingCsv.toByteArray(Charsets.UTF_8)) }
                    ?: throw IllegalStateException("No se pudo abrir el archivo")
            }.onSuccess { status = "Reporte CSV guardado correctamente."; Toast.makeText(context, "Reporte exportado", Toast.LENGTH_SHORT).show() }
             .onFailure { status = "No se pudo guardar el reporte. Inténtalo de nuevo." }
        }
    }
    fun csvCell(value: String): String = "\"" + value.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ") + "\""
    fun buildReport(): String {
        val lines = mutableListOf("Tipo,Proyecto,Concepto,Fecha,Estado,Importe MXN,Notas")
        incomes.forEach { item ->
            lines.add(listOf("Ingreso", item.optString("project"), item.optString("source"), item.optString("date"), item.optString("status"), item.optDouble("amount", 0.0).toString(), item.optString("notes")).joinToString(",") { csvCell(it) })
        }
        expenses.forEach { item ->
            lines.add(listOf("Gasto", item.optString("project"), item.optString("category"), item.optString("date"), "Registrado", item.optDouble("amount", 0.0).toString(), item.optString("notes")).joinToString(",") { csvCell(it) })
        }
        budgets.forEach { item ->
            lines.add(listOf("Presupuesto", item.optString("project"), "Límite asignado", item.optString("startDate") + if (item.optString("endDate").isNotBlank()) " a " + item.optString("endDate") else "", "Planificado", item.optDouble("amount", 0.0).toString(), item.optString("notes")).joinToString(",") { csvCell(it) })
        }
        lines.add("")
        lines.add(listOf("Resumen", "Total", "Ingresos cobrados", "", "", incomes.filter { it.optString("status") == "Cobrado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }.toString(), "").joinToString(",") { csvCell(it) })
        lines.add(listOf("Resumen", "Total", "Ingresos pendientes", "", "", incomes.filter { it.optString("status") == "Pendiente" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }.toString(), "").joinToString(",") { csvCell(it) })
        lines.add(listOf("Resumen", "Total", "Ingresos estimados", "", "", incomes.filter { it.optString("status") == "Estimado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }.toString(), "").joinToString(",") { csvCell(it) })
        lines.add(listOf("Resumen", "Total", "Gastos registrados", "", "", expenses.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }.toString(), "").joinToString(",") { csvCell(it) })
        lines.add(listOf("Resumen", "Total", "Presupuestos asignados", "", "", budgets.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }.toString(), "").joinToString(",") { csvCell(it) })
        return "\uFEFF" + lines.joinToString("\n")
    }
    val collected = incomes.filter { it.optString("status") == "Cobrado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val pending = incomes.filter { it.optString("status") == "Pendiente" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val estimated = incomes.filter { it.optString("status") == "Estimado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val spent = expenses.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val budgetTotal = budgets.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    fun money(value: Double) = String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", value)
    ModuleHeader("📑 Centro de reportes", "Concentra tus movimientos y planes en un informe descargable para revisar o compartir.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Resumen general", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Proyectos guardados"); Text(projects.size.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Ingresos cobrados"); Text(money(collected), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Ingresos pendientes"); Text(money(pending)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Ingresos estimados"); Text(money(estimated)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Gastos registrados"); Text(money(spent)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Presupuestos asignados"); Text(money(budgetTotal)) }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Resultado cobrado menos gastos", fontWeight = FontWeight.Bold); Text(money(collected - spent), fontWeight = FontWeight.Bold, color = if (collected >= spent) Color(0xFF237547) else Color(0xFFB3261E)) }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Exportar informe", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("El archivo incluye ingresos, gastos, presupuestos y un resumen de totales. Puedes abrirlo en Excel o Google Sheets.", fontSize = 13.sp, color = Color.Gray)
            Button(onClick = { pendingCsv = buildReport(); exportLauncher.launch("Creador_IA_360_reporte.csv") }, modifier = Modifier.fillMaxWidth()) { Text("Exportar reporte CSV") }
            if (status.isNotBlank()) Text(status, fontSize = 12.sp, color = if (status.startsWith("No se pudo")) Color(0xFFB3261E) else Color(0xFF237547))
        }
    }
    Text("Los reportes se generan a partir de los datos locales disponibles en el momento de exportar. Exportar no modifica ni elimina proyectos, ingresos, gastos ni presupuestos.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectBudgetPlanningScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val budgets = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("project_budgets_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    val expenses = remember {
        runCatching {
            val saved = JSONArray(prefs.getString("financial_expenses_v1", "[]") ?: "[]")
            buildList { for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
        }.getOrDefault(emptyList())
    }
    fun key(value: String) = value.trim().lowercase(java.util.Locale.ROOT)
    fun money(value: Double) = String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", value)
    fun persist() {
        val saved = JSONArray(); budgets.forEach { saved.put(it) }
        prefs.edit().putString("project_budgets_v1", saved.toString()).apply()
    }
    var project by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf("") }
    var endDate by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    val spentByProject = expenses.groupBy { key(it.optString("project")) }.mapValues { entry ->
        entry.value.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    }
    data class BudgetView(val record: JSONObject, val spent: Double) {
        val limit: Double get() = record.optDouble("amount", 0.0).coerceAtLeast(0.0)
        val remaining: Double get() = limit - spent
        val percent: Double get() = if (limit > 0.0) spent / limit * 100.0 else 0.0
    }
    val views = budgets.map { item -> BudgetView(item, spentByProject[key(item.optString("project"))] ?: 0.0) }
        .sortedByDescending { it.percent }
    val totalBudget = views.sumOf { it.limit }
    val totalSpent = views.sumOf { it.spent }
    val overCount = views.count { it.remaining < -0.005 }
    ModuleHeader("📊 Presupuestos y planificación", "Define un límite por producción y controla los gastos registrados antes de que se salga de presupuesto.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Resumen de presupuestos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Presupuesto total"); Text(money(totalBudget), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Gastos registrados"); Text(money(totalSpent), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Saldo conjunto"); Text(money(totalBudget - totalSpent), fontWeight = FontWeight.Bold, color = if (totalBudget >= totalSpent) Color(0xFF237547) else Color(0xFFB3261E)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Proyectos excedidos"); Text(overCount.toString(), fontWeight = FontWeight.Bold, color = if (overCount == 0) Color(0xFF237547) else Color(0xFFB3261E)) }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(if (editingId == null) "Crear presupuesto" else "Editar presupuesto", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(value = project, onValueChange = { project = it; message = "" }, label = { Text("Nombre del proyecto") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = amount, onValueChange = { amount = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } }, label = { Text("Presupuesto máximo (MXN)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = startDate, onValueChange = { startDate = it }, label = { Text("Fecha inicial (AAAA-MM-DD, opcional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = endDate, onValueChange = { endDate = it }, label = { Text("Fecha final (AAAA-MM-DD, opcional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notas (opcional)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            if (message.isNotBlank()) Text(message, color = Color(0xFFB3261E), fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val normalizedAmount = amount.trim().replace(",", ".").toDoubleOrNull()
                    val datePattern = Regex("\\d{4}-\\d{2}-\\d{2}")
                    val datesValid = (startDate.isBlank() || datePattern.matches(startDate)) && (endDate.isBlank() || datePattern.matches(endDate))
                    when {
                        project.isBlank() -> message = "Escribe el nombre del proyecto."
                        normalizedAmount == null || !normalizedAmount.isFinite() || normalizedAmount <= 0.0 -> message = "El presupuesto debe ser un número mayor que cero."
                        !datesValid -> message = "Usa el formato de fecha AAAA-MM-DD."
                        startDate.isNotBlank() && endDate.isNotBlank() && endDate < startDate -> message = "La fecha final no puede ser anterior a la inicial."
                        else -> {
                            val existing = budgets.indexOfFirst { key(it.optString("project")) == key(project) && it.optString("id") != editingId }
                            if (existing >= 0) {
                                message = "Ese proyecto ya tiene un presupuesto. Se actualizará el registro existente."
                                val target = budgets[existing]
                                target.put("amount", normalizedAmount).put("startDate", startDate.trim()).put("endDate", endDate.trim()).put("notes", notes.trim())
                                if (editingId != null) budgets.removeAll { it.optString("id") == editingId }
                                target.put("project", project.trim())
                            } else {
                                val record = budgets.firstOrNull { it.optString("id") == editingId }
                                val target = record ?: JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("createdAt", System.currentTimeMillis()).also { budgets.add(it) }
                                target.put("project", project.trim()).put("amount", normalizedAmount).put("startDate", startDate.trim()).put("endDate", endDate.trim()).put("notes", notes.trim())
                            }
                            persist(); project = ""; amount = ""; startDate = ""; endDate = ""; notes = ""; editingId = null; message = ""
                        }
                    }
                }) { Text(if (editingId == null) "Guardar presupuesto" else "Actualizar") }
                if (editingId != null) TextButton(onClick = { project = ""; amount = ""; startDate = ""; endDate = ""; notes = ""; editingId = null; message = "" }) { Text("Cancelar") }
            }
        }
    }
    Text("Control por proyecto", fontWeight = FontWeight.Bold, fontSize = 18.sp)
    if (views.isEmpty()) Text("Todavía no hay presupuestos. Crea uno para empezar a controlar los gastos de una producción.", color = Color.Gray, fontSize = 13.sp)
    views.forEach { view ->
        val item = view.record
        Card(shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.optString("project"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Límite"); Text(money(view.limit), fontWeight = FontWeight.SemiBold) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Gastado"); Text(money(view.spent), fontWeight = FontWeight.SemiBold) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(if (view.remaining >= 0.0) "Disponible" else "Excedido"); Text(money(kotlin.math.abs(view.remaining)), fontWeight = FontWeight.Bold, color = if (view.remaining >= 0.0) Color(0xFF237547) else Color(0xFFB3261E)) }
                Text(String.format(java.util.Locale("es", "MX"), "Uso del presupuesto: %.1f%%", view.percent), fontSize = 12.sp, color = if (view.percent > 100.0) Color(0xFFB3261E) else Color.Gray)
                val dates = listOf(item.optString("startDate"), item.optString("endDate")).filter { it.isNotBlank() }
                if (dates.isNotEmpty()) Text("Periodo: " + dates.joinToString(" — "), fontSize = 12.sp)
                if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editingId = item.optString("id"); project = item.optString("project"); amount = item.optDouble("amount").toString(); startDate = item.optString("startDate"); endDate = item.optString("endDate"); notes = item.optString("notes"); message = "" }) { Text("Editar") }
                    TextButton(onClick = { budgets.removeAll { it.optString("id") == item.optString("id") }; persist(); if (editingId == item.optString("id")) { editingId = null; project = ""; amount = ""; startDate = ""; endDate = ""; notes = "" } }) { Text("Eliminar") }
                }
            }
        }
    }
    Text("Los gastos se leen del módulo Finanzas y no se modifican desde aquí. El control compara los importes registrados; no bloquea compras ni pagos automáticamente.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}
@Composable
private fun ProjectProfitabilityScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val incomes = remember {
        runCatching {
            val saved = JSONArray(prefs.getString("publishing_income_records_v1", "[]") ?: "[]")
            buildList { for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
        }.getOrDefault(emptyList())
    }
    val expenses = remember {
        runCatching {
            val saved = JSONArray(prefs.getString("financial_expenses_v1", "[]") ?: "[]")
            buildList { for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
        }.getOrDefault(emptyList())
    }
    fun clean(value: String) = value.trim().ifBlank { "Sin proyecto asignado" }
    fun money(value: Double) = String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", value)
    val projectNames = (incomes.map { clean(it.optString("project")) } + expenses.map { clean(it.optString("project")) }).distinct().sorted()
    data class ProjectResult(val name: String, val collected: Double, val pending: Double, val estimated: Double, val costs: Double) { val net: Double get() = collected - costs }
    val results = projectNames.map { name ->
        val projectIncome = incomes.filter { clean(it.optString("project")) == name }
        val projectExpenses = expenses.filter { clean(it.optString("project")) == name }
        ProjectResult(
            name,
            projectIncome.filter { it.optString("status") == "Cobrado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) },
            projectIncome.filter { it.optString("status") == "Pendiente" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) },
            projectIncome.filter { it.optString("status") == "Estimado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) },
            projectExpenses.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
        )
    }.sortedByDescending { it.net }
    val totalNet = results.sumOf { it.net }
    val profitable = results.count { it.net > 0.005 }
    val negative = results.count { it.net < -0.005 }
    ModuleHeader("🎯 Rentabilidad por proyecto", "Compara ingresos efectivamente cobrados contra gastos registrados para conocer el resultado de cada producción.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Panorama de proyectos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Proyectos con movimientos"); Text(results.size.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Con resultado positivo"); Text(profitable.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Con resultado negativo"); Text(negative.toString(), fontWeight = FontWeight.Bold) }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Resultado neto conjunto", fontWeight = FontWeight.Bold); Text(money(totalNet), fontWeight = FontWeight.Bold, color = if (totalNet >= 0.0) Color(0xFF237547) else Color(0xFFB3261E)) }
        }
    }
    Text("Resultados por proyecto", fontWeight = FontWeight.Bold, fontSize = 18.sp)
    if (results.isEmpty()) Text("Todavía no hay movimientos para comparar. Registra ingresos cobrados y gastos en Finanzas.", color = Color.Gray, fontSize = 13.sp)
    results.forEach { item ->
        Card(shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Ingresos cobrados"); Text(money(item.collected), fontWeight = FontWeight.SemiBold) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Gastos"); Text(money(item.costs), fontWeight = FontWeight.SemiBold) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Resultado neto"); Text(money(item.net), fontWeight = FontWeight.Bold, color = if (item.net >= 0.0) Color(0xFF237547) else Color(0xFFB3261E)) }
                if (item.pending > 0.0) Text("Por cobrar: " + money(item.pending), fontSize = 12.sp)
                if (item.estimated > 0.0) Text("Ingreso estimado: " + money(item.estimated), fontSize = 12.sp)
                Text("Los pendientes y estimados se muestran aparte y no se consideran utilidad.", fontSize = 11.sp, color = Color.Gray)
            }
        }
    }
    Text("El análisis depende de que los nombres de proyecto coincidan en los registros de ingresos y gastos. No incluye impuestos, comisiones, depreciación ni costos no capturados; es una estimación de gestión, no contabilidad fiscal.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}
@Composable
private fun FinancialAnalysisScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val incomes = remember {
        runCatching {
            val saved = JSONArray(prefs.getString("publishing_income_records_v1", "[]") ?: "[]")
            buildList { for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
        }.getOrDefault(emptyList())
    }
    val expenses = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("financial_expenses_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persistExpenses() {
        val saved = JSONArray(); expenses.forEach { saved.put(it) }
        prefs.edit().putString("financial_expenses_v1", saved.toString()).apply()
    }
    val collected = incomes.filter { it.optString("status") == "Cobrado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val pending = incomes.filter { it.optString("status") == "Pendiente" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val estimated = incomes.filter { it.optString("status") == "Estimado" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val expenseTotal = expenses.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val net = collected - expenseTotal
    var project by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Producción") }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())) }
    var notes by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Registra tus gastos para conocer la rentabilidad real de tus proyectos.") }
    var categoryMenu by remember { mutableStateOf(false) }
    val datePattern = Regex("\\d{4}-\\d{2}-\\d{2}")
    fun money(value: Double) = String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", value)
    ModuleHeader("📊 Centro de análisis financiero", "Consulta ingresos cobrados, importes pendientes, gastos y resultado neto con los registros que capturas manualmente.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Resumen financiero", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Ingresos cobrados"); Text(money(collected), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Ingresos pendientes"); Text(money(pending), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Ingresos estimados"); Text(money(estimated), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Gastos registrados"); Text(money(expenseTotal), fontWeight = FontWeight.Bold) }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Resultado neto (cobrado − gastos)", fontWeight = FontWeight.Bold); Text(money(net), fontWeight = FontWeight.Bold, color = if (net >= 0.0) Color(0xFF237547) else Color(0xFFB3261E)) }
            Text("Los importes pendientes y estimados se muestran por separado y no se suman al resultado neto.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Registrar gasto", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto / concepto") }, singleLine = true)
            Box {
                OutlinedButton(onClick = { categoryMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Categoría: $category") }
                DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                    listOf("Producción", "Equipo", "Software", "Publicidad", "Transporte", "Personal", "Otros").forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { category = option; categoryMenu = false }) }
                }
            }
            OutlinedTextField(amount, { amount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Importe del gasto (MXN)") }, singleLine = true)
            OutlinedTextField(date, { date = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas (opcional)") }, minLines = 2)
            Button(onClick = {
                val value = amount.trim().replace(",", ".").toDoubleOrNull()
                if (project.isBlank()) status = "Escribe el proyecto o concepto del gasto."
                else if (value == null || !value.isFinite() || value <= 0.0) status = "El gasto debe ser un importe válido mayor que cero."
                else if (!datePattern.matches(date)) status = "Usa el formato de fecha AAAA-MM-DD."
                else {
                    expenses.add(JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("project", project.trim()).put("category", category).put("amount", value).put("date", date).put("notes", notes.trim()).put("createdAt", System.currentTimeMillis()))
                    persistExpenses(); project = ""; amount = ""; notes = ""; status = "Gasto guardado en este dispositivo."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("＋ Guardar gasto") }
            Text(status, color = Purple, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    Text("Historial de gastos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
    if (expenses.isEmpty()) Text("Todavía no hay gastos registrados.", color = Color.Gray, fontSize = 13.sp)
    expenses.toList().asReversed().forEach { item ->
        Card(shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.optString("project"), fontWeight = FontWeight.Bold)
                Text(item.optString("category") + " · " + item.optString("date"), fontSize = 12.sp)
                Text(money(item.optDouble("amount", 0.0)), fontWeight = FontWeight.SemiBold)
                if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp)
                TextButton(onClick = { expenses.removeAll { it.optString("id") == item.optString("id") }; persistExpenses(); status = "Gasto eliminado." }) { Text("Eliminar gasto") }
            }
        }
    }
    Text("Los ingresos se leen del registro existente y no se duplican. Los pagos capturados en Cobros no se suman automáticamente aquí; registra o concilia cada ingreso cobrado una sola vez en el libro de ingresos. Este análisis es orientativo y no sustituye la contabilidad ni las obligaciones fiscales.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrandBillingScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("billing_receivables_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    val agreements = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("brand_agreements_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString("billing_receivables_v1", array.toString()).apply()
    }
    fun paidTotal(item: JSONObject): Double {
        val payments = item.optJSONArray("payments") ?: JSONArray()
        var total = 0.0
        for (i in 0 until payments.length()) total += payments.optJSONObject(i)?.optDouble("amount", 0.0)?.coerceAtLeast(0.0) ?: 0.0
        return total
    }
    var selectedAgreement by remember { mutableStateOf("") }
    var agreementMenu by remember { mutableStateOf(false) }
    var brand by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var reference by remember { mutableStateOf("") }
    var issueDate by remember { mutableStateOf(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())) }
    var dueDate by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var initialPayment by remember { mutableStateOf("") }
    var initialPaymentDate by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Registra una cuenta por cobrar y controla anticipos o pagos parciales.") }
    val billed = records.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val collected = records.sumOf { paidTotal(it) }
    val outstanding = records.sumOf { (it.optDouble("amount", 0.0) - paidTotal(it)).coerceAtLeast(0.0) }
    val datePattern = Regex("\\d{4}-\\d{2}-\\d{2}")

    ModuleHeader("🧾 Centro de facturación y cobros", "Control interno de importes acordados, anticipos, pagos parciales, vencimientos y saldos pendientes.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Resumen de cobros", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Importe registrado"); Text(String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", billed), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Cobrado (registrado aquí)"); Text(String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", collected), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Saldo pendiente"); Text(String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", outstanding), fontWeight = FontWeight.Bold) }
            Text("Los importes se calculan solo con este registro de cobros.", color = Color.Gray, fontSize = 11.sp)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Nueva cuenta por cobrar", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (agreements.isNotEmpty()) {
                ExposedDropdownMenuBox(expanded = agreementMenu, onExpandedChange = { agreementMenu = !agreementMenu }) {
                    OutlinedTextField(
                        if (selectedAgreement.isBlank()) "Sin vincular a un acuerdo" else agreements.firstOrNull { it.optString("id") == selectedAgreement }?.let { it.optString("brand") + " · " + it.optString("project") } ?: "Acuerdo no disponible",
                        onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(),
                        label = { Text("Cargar datos de un acuerdo (opcional)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(agreementMenu) }
                    )
                    ExposedDropdownMenu(expanded = agreementMenu, onDismissRequest = { agreementMenu = false }) {
                        DropdownMenuItem(text = { Text("Sin vincular") }, onClick = { selectedAgreement = ""; agreementMenu = false })
                        agreements.forEach { agreement ->
                            DropdownMenuItem(text = { Text(agreement.optString("brand") + " · " + agreement.optString("project")) }, onClick = {
                                selectedAgreement = agreement.optString("id")
                                brand = agreement.optString("brand")
                                project = agreement.optString("project")
                                amount = agreement.optDouble("amount", 0.0).toString()
                                dueDate = agreement.optString("paymentDate")
                                agreementMenu = false
                            })
                        }
                    }
                }
            }
            OutlinedTextField(brand, { brand = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Marca / cliente") }, singleLine = true)
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto / concepto") }, singleLine = true)
            OutlinedTextField(reference, { reference = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Folio o referencia interna (opcional)") }, singleLine = true)
            OutlinedTextField(amount, { amount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Importe total acordado (MXN)") }, singleLine = true)
            OutlinedTextField(issueDate, { issueDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha de registro (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(dueDate, { dueDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha límite de pago (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(initialPayment, { initialPayment = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Anticipo recibido (opcional, MXN)") }, singleLine = true)
            OutlinedTextField(initialPaymentDate, { initialPaymentDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha del anticipo (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas y condiciones de pago") }, minLines = 2)
            Button(onClick = {
                val total = amount.trim().replace(",", ".").toDoubleOrNull()
                val deposit = if (initialPayment.isBlank()) 0.0 else initialPayment.trim().replace(",", ".").toDoubleOrNull()
                val validDates = datePattern.matches(issueDate) && (dueDate.isBlank() || datePattern.matches(dueDate)) && (initialPaymentDate.isBlank() || datePattern.matches(initialPaymentDate))
                if (brand.isBlank() || project.isBlank()) status = "Indica la marca y el proyecto o concepto."
                else if (total == null || !total.isFinite() || total <= 0.0) status = "El importe total debe ser un número mayor que cero."
                else if (deposit == null || !deposit.isFinite() || deposit < 0.0 || deposit > total) status = "El anticipo debe ser válido y no superar el importe total."
                else if (!validDates) status = "Revisa las fechas: usa el formato AAAA-MM-DD."
                else {
                    val payments = JSONArray()
                    if (deposit > 0.0) payments.put(JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("amount", deposit).put("date", if (initialPaymentDate.isBlank()) issueDate else initialPaymentDate).put("method", "Anticipo").put("notes", ""))
                    records.add(JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("agreementId", selectedAgreement).put("brand", brand.trim()).put("project", project.trim()).put("reference", reference.trim()).put("issueDate", issueDate).put("dueDate", dueDate.trim()).put("amount", total).put("payments", payments).put("notes", notes.trim()).put("createdAt", System.currentTimeMillis()))
                    persist()
                    brand = ""; project = ""; reference = ""; amount = ""; initialPayment = ""; initialPaymentDate = ""; dueDate = ""; notes = ""; selectedAgreement = ""
                    status = "Cuenta por cobrar guardada en este dispositivo."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("＋ Guardar cuenta por cobrar") }
            Text(status, color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }
    }
    Text("Seguimiento de cuentas y pagos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
    if (records.isEmpty()) Text("Todavía no hay cuentas por cobrar registradas.", color = Color.Gray, fontSize = 13.sp)
    records.toList().asReversed().forEach { item ->
        var paymentAmount by remember(item.optString("id")) { mutableStateOf("") }
        var paymentDate by remember(item.optString("id")) { mutableStateOf(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())) }
        var paymentMethod by remember(item.optString("id")) { mutableStateOf("Transferencia") }
        var paymentMethodMenu by remember(item.optString("id")) { mutableStateOf(false) }
        val paid = paidTotal(item)
        val total = item.optDouble("amount", 0.0).coerceAtLeast(0.0)
        val balance = (total - paid).coerceAtLeast(0.0)
        val state = if (balance <= 0.005) "Pagado" else if (paid > 0.0) "Pago parcial" else "Pendiente"
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(item.optString("brand") + " · " + item.optString("project"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (item.optString("reference").isNotBlank()) Text("Referencia: " + item.optString("reference"), fontSize = 12.sp)
                Text("Estado: " + state, color = Purple, fontWeight = FontWeight.SemiBold)
                Text("Total: " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", total) + " · Cobrado: " + String.format(java.util.Locale("es", "MX"), "$%,.2f", paid))
                Text("Saldo pendiente: " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", balance), fontWeight = FontWeight.Bold)
                Text("Registro: " + item.optString("issueDate") + " · Vencimiento: " + item.optString("dueDate", "Sin fecha"), fontSize = 12.sp)
                if (item.optString("notes").isNotBlank()) Text("Notas: " + item.optString("notes"), fontSize = 12.sp)
                val payments = item.optJSONArray("payments") ?: JSONArray()
                if (payments.length() > 0) {
                    Text("Pagos recibidos", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    for (i in 0 until payments.length()) {
                        val payment = payments.optJSONObject(i) ?: continue
                        Text("• " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", payment.optDouble("amount", 0.0)) + " · " + payment.optString("date") + " · " + payment.optString("method"), fontSize = 12.sp)
                    }
                }
                if (balance > 0.005) {
                    Text("Registrar pago parcial o liquidación", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    OutlinedTextField(paymentAmount, { paymentAmount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Importe recibido (MXN)") }, singleLine = true)
                    OutlinedTextField(paymentDate, { paymentDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha de recepción (AAAA-MM-DD)") }, singleLine = true)
                    ExposedDropdownMenuBox(expanded = paymentMethodMenu, onExpandedChange = { paymentMethodMenu = !paymentMethodMenu }) {
                        OutlinedTextField(paymentMethod, onValueChange = {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Método") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(paymentMethodMenu) })
                        ExposedDropdownMenu(expanded = paymentMethodMenu, onDismissRequest = { paymentMethodMenu = false }) {
                            listOf("Transferencia", "Efectivo", "Depósito", "Tarjeta", "Otro").forEach { method ->
                                DropdownMenuItem(text = { Text(method) }, onClick = { paymentMethod = method; paymentMethodMenu = false })
                            }
                        }
                    }
                    Button(onClick = {
                        val value = paymentAmount.trim().replace(",", ".").toDoubleOrNull()
                        if (value == null || !value.isFinite() || value <= 0.0) status = "El pago debe ser un número mayor que cero."
                        else if (!datePattern.matches(paymentDate)) status = "La fecha del pago debe usar AAAA-MM-DD."
                        else if (value > balance + 0.005) status = "El pago supera el saldo pendiente."
                        else {
                            val updatedPayments = JSONArray(payments.toString())
                            updatedPayments.put(JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("amount", value).put("date", paymentDate).put("method", paymentMethod).put("notes", ""))
                            item.put("payments", updatedPayments)
                            val index = records.indexOfFirst { it.optString("id") == item.optString("id") }
                            if (index >= 0) records[index] = JSONObject(item.toString())
                            persist()
                            paymentAmount = ""
                            status = "Pago registrado. Saldo actualizado."
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("＋ Registrar pago") }
                }
                TextButton(onClick = {
                    records.removeAll { it.optString("id") == item.optString("id") }
                    persist()
                    status = "Cuenta por cobrar eliminada."
                }) { Text("Eliminar registro") }
            }
        }
    }
    Text("Este módulo es un control interno de cuentas por cobrar; no emite CFDI ni facturas fiscales, no verifica depósitos y no envía solicitudes de pago. Los cobros registrados aquí no se copian automáticamente al libro de ingresos para evitar duplicarlos; concilia ambos registros manualmente si también llevas el ingreso en ese módulo.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SponsorshipCampaignsScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString("sponsorship_campaigns_v1", "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString("sponsorship_campaigns_v1", array.toString()).apply()
    }
    var brand by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var deliverables by remember { mutableStateOf("1 video corto + 2 historias") }
    var deliveryDate by remember { mutableStateOf("") }
    var publishDate by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf("Por iniciar") }
    var stageMenu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Registra una colaboración confirmada y da seguimiento a sus entregables.") }
    val stages = listOf("Por iniciar", "En producción", "En revisión", "Aprobada", "Publicada", "Cerrada")
    val totalValue = records.filter { it.optString("stage") != "Cancelada" }.sumOf { it.optDouble("amount", 0.0).coerceAtLeast(0.0) }
    val activeCount = records.count { it.optString("stage") !in listOf("Publicada", "Cerrada", "Cancelada") }
    val publishedCount = records.count { it.optString("stage") == "Publicada" }

    ModuleHeader("🤝 Centro de campañas y patrocinios", "Controla colaboraciones confirmadas, entregables, fechas de entrega y publicación, e inversión acordada.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Resumen de colaboraciones", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Campañas registradas"); Text(records.size.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("En seguimiento"); Text(activeCount.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Publicadas"); Text(publishedCount.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Valor registrado"); Text(String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", totalValue), fontWeight = FontWeight.Bold) }
            Text("El valor corresponde a importes introducidos manualmente; no confirma cobros.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Nueva campaña patrocinada", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(brand, { brand = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Marca / patrocinador") }, singleLine = true)
            OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto o contenido") }, singleLine = true)
            OutlinedTextField(deliverables, { deliverables = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Entregables acordados") }, minLines = 2)
            OutlinedTextField(deliveryDate, { deliveryDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha límite de entrega (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(publishDate, { publishDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha de publicación (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(amount, { amount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Importe acordado (MXN)") }, singleLine = true)
            Box {
                OutlinedButton(onClick = { stageMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $stage") }
                DropdownMenu(expanded = stageMenu, onDismissRequest = { stageMenu = false }) {
                    stages.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { stage = item; stageMenu = false }) }
                }
            }
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas, condiciones y seguimiento") }, minLines = 2)
            Button(onClick = {
                val cleanAmount = amount.trim().replace(",", ".").toDoubleOrNull() ?: 0.0
                val validDelivery = deliveryDate.isBlank() || deliveryDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
                val validPublish = publishDate.isBlank() || publishDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
                if (brand.isBlank()) status = "Escribe el nombre de la marca patrocinadora."
                else if (!cleanAmount.isFinite() || cleanAmount < 0.0) status = "El importe debe ser un número igual o mayor que cero."
                else if (!validDelivery || !validPublish) status = "Usa el formato de fecha AAAA-MM-DD."
                else {
                    records.add(JSONObject().put("id", System.currentTimeMillis().toString()).put("brand", brand.trim()).put("project", project.trim()).put("deliverables", deliverables.trim()).put("deliveryDate", deliveryDate.trim()).put("publishDate", publishDate.trim()).put("amount", cleanAmount).put("stage", stage).put("notes", notes.trim()).put("createdAt", System.currentTimeMillis()))
                    persist()
                    brand = ""; project = ""; deliverables = "1 video corto + 2 historias"; deliveryDate = ""; publishDate = ""; amount = ""; notes = ""; stage = "Por iniciar"
                    status = "Campaña patrocinada guardada."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("＋ Guardar campaña") }
            Text(status, color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }
    }
    Text("Seguimiento de campañas", fontWeight = FontWeight.Bold, fontSize = 18.sp)
    if (records.isEmpty()) {
        Text("Todavía no hay campañas registradas. Las oportunidades comerciales pueden convertirse en campañas cuando exista un acuerdo confirmado.", color = Color.Gray, fontSize = 13.sp)
    } else {
        records.toList().asReversed().forEach { item ->
            var itemMenu by remember(item.optString("id")) { mutableStateOf(false) }
            Card(shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("brand"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (item.optString("project").isNotBlank()) Text("Proyecto: " + item.optString("project"), fontSize = 12.sp)
                    Text("Entregables: " + item.optString("deliverables"), fontSize = 12.sp)
                    if (item.optString("deliveryDate").isNotBlank()) Text("Entrega: " + item.optString("deliveryDate"), fontSize = 12.sp)
                    if (item.optString("publishDate").isNotBlank()) Text("Publicación: " + item.optString("publishDate"), fontSize = 12.sp)
                    Text("Importe: " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", item.optDouble("amount", 0.0)), fontSize = 12.sp)
                    if (item.optString("notes").isNotBlank()) Text("Notas: " + item.optString("notes"), fontSize = 12.sp)
                    Box {
                        OutlinedButton(onClick = { itemMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: " + item.optString("stage", "Por iniciar")) }
                        DropdownMenu(expanded = itemMenu, onDismissRequest = { itemMenu = false }) {
                            (stages + "Cancelada").forEach { next ->
                                DropdownMenuItem(text = { Text(next) }, onClick = {
                                    val index = records.indexOfFirst { it.optString("id") == item.optString("id") }
                                    if (index >= 0) {
                                        records[index] = JSONObject(records[index].toString()).put("stage", next)
                                        persist()
                                    }
                                    itemMenu = false
                                })
                            }
                        }
                    }
                    TextButton(onClick = {
                        records.removeAll { it.optString("id") == item.optString("id") }
                        persist()
                    }) { Text("Eliminar campaña") }
                }
            }
        }
    }
    Text("Este centro organiza acuerdos y fechas; no envía publicaciones, facturas ni recordatorios externos automáticamente.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionLogisticsScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_logistics_records_v1"
    val types = listOf("Permiso", "Localización", "Transporte", "Equipo técnico", "Seguridad", "Hospedaje", "Alimentación", "Otro")
    val statuses = listOf("Pendiente", "En gestión", "Confirmado", "No requerido", "Cancelado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    var project by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(types.first()) }
    var title by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var responsible by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var cost by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("Todos") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var typeMenu by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Registra permisos, espacios y necesidades logísticas de cada producción.") }

    fun clearForm() {
        project = ""; date = ""; type = types.first(); title = ""; location = ""
        responsible = ""; status = statuses.first(); cost = ""; provider = ""; notes = ""
        editingId = null
    }
    fun editRecord(item: JSONObject) {
        editingId = item.optString("id")
        project = item.optString("project"); date = item.optString("date")
        type = item.optString("type", types.first()); title = item.optString("title")
        location = item.optString("location"); responsible = item.optString("responsible")
        status = item.optString("status", statuses.first()); cost = item.optString("cost", "")
        provider = item.optString("provider"); notes = item.optString("notes")
        showEditor = true
    }
    val visible = records.filter { filter == "Todos" || it.optString("status") == filter }
        .sortedWith(compareBy<JSONObject> { it.optString("date").ifBlank { "9999-99-99" } }.thenBy { it.optString("title") })
    val confirmedCost = records.filter { it.optString("status") == "Confirmado" }.sumOf { it.optDouble("cost", 0.0).coerceAtLeast(0.0) }
    val pendingCount = records.count { it.optString("status") in listOf("Pendiente", "En gestión") }

    ModuleHeader("🧭 Centro de permisos, localizaciones y logística", "Organiza autorizaciones, espacios de grabación, transporte, servicios y responsables por proyecto.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Resumen operativo", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Registros"); Text(records.size.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Pendientes / en gestión"); Text(pendingCount.toString(), fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Costos marcados confirmados"); Text(String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", confirmedCost), fontWeight = FontWeight.Bold) }
            Text("Importes y estados capturados manualmente; no representan pagos verificados.", color = Color.Gray, fontSize = 11.sp)
        }
    }
    Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Agregar necesidad logística") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            OutlinedButton(onClick = { filterMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Filtro: $filter") }
            DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                (listOf("Todos") + statuses).forEach { value ->
                    DropdownMenuItem(text = { Text(value) }, onClick = { filter = value; filterMenu = false })
                }
            }
        }
        OutlinedButton(onClick = { filter = "Todos" }) { Text("Limpiar") }
    }
    if (visible.isEmpty()) Text("No hay registros para este filtro.", color = Color.Gray, fontSize = 13.sp)
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.optString("title"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(item.optString("type") + " · " + item.optString("status"), color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                if (item.optString("project").isNotBlank()) Text("Proyecto: " + item.optString("project"), fontSize = 12.sp)
                if (item.optString("date").isNotBlank()) Text("Fecha: " + item.optString("date"), fontSize = 12.sp)
                if (item.optString("location").isNotBlank()) Text("Lugar / dirección: " + item.optString("location"), fontSize = 12.sp)
                if (item.optString("responsible").isNotBlank()) Text("Responsable: " + item.optString("responsible"), fontSize = 12.sp)
                if (item.optString("provider").isNotBlank()) Text("Proveedor / contacto: " + item.optString("provider"), fontSize = 12.sp)
                if (item.optString("cost").isNotBlank()) Text("Costo estimado o registrado: " + String.format(java.util.Locale("es", "MX"), "$%,.2f MXN", item.optDouble("cost", 0.0)), fontSize = 12.sp)
                if (item.optString("notes").isNotBlank()) Text("Notas: " + item.optString("notes"), fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editRecord(item) }, modifier = Modifier.weight(1f)) { Text("Editar") }
                    TextButton(onClick = {
                        records.removeAll { it.optString("id") == item.optString("id") }
                        persist()
                        message = "Registro eliminado."
                    }, modifier = Modifier.weight(1f)) { Text("Eliminar") }
                }
            }
        }
    }
    Text(message, color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editingId == null) "Nuevo registro logístico" else "Editar registro logístico") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto") }, singleLine = true)
                    OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Concepto / necesidad") }, singleLine = true)
                    Box {
                        OutlinedButton(onClick = { typeMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Tipo: $type") }
                        DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                            types.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { type = value; typeMenu = false }) }
                        }
                    }
                    OutlinedTextField(date, { date = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha (AAAA-MM-DD, opcional)") }, singleLine = true)
                    OutlinedTextField(location, { location = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Lugar / dirección") })
                    OutlinedTextField(responsible, { responsible = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Responsable") }, singleLine = true)
                    Box {
                        OutlinedButton(onClick = { statusMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                        DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                            statuses.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { status = value; statusMenu = false }) }
                        }
                    }
                    OutlinedTextField(cost, { cost = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Costo en MXN (opcional)") }, singleLine = true)
                    OutlinedTextField(provider, { provider = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proveedor / contacto") })
                    OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas y requisitos") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsedCost = if (cost.isBlank()) null else cost.trim().replace(",", ".").toDoubleOrNull()
                    val validDate = date.isBlank() || runCatching { java.time.LocalDate.parse(date.trim()) }.isSuccess
                    if (title.isBlank()) message = "Escribe el concepto o necesidad."
                    else if (!validDate) message = "La fecha debe existir y usar AAAA-MM-DD."
                    else if (cost.isNotBlank() && (parsedCost == null || !parsedCost.isFinite() || parsedCost < 0.0)) message = "El costo debe ser un número válido igual o mayor que cero."
                    else {
                        val id = editingId ?: java.util.UUID.randomUUID().toString()
                        val record = JSONObject().put("id", id).put("project", project.trim()).put("date", date.trim())
                            .put("type", type).put("title", title.trim()).put("location", location.trim())
                            .put("responsible", responsible.trim()).put("status", status)
                            .put("cost", parsedCost ?: JSONObject.NULL).put("provider", provider.trim())
                            .put("notes", notes.trim()).put("updatedAt", System.currentTimeMillis())
                        val index = records.indexOfFirst { it.optString("id") == id }
                        if (index >= 0) records[index] = record else records.add(record)
                        persist()
                        message = if (editingId == null) "Registro logístico guardado en este dispositivo." else "Registro logístico actualizado."
                        clearForm()
                        showEditor = false
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
        )
    }
    Text("Seguimiento interno manual: este módulo no solicita ni valida permisos oficiales, no reserva locaciones, no contrata proveedores ni confirma disponibilidad, transporte, seguridad o servicios.", color = Color(0xFF8A4B00), fontSize = 11.sp)
}


@Composable
private fun ProductionControlDashboardScreen(context: Context, onNavigate: (String) -> Unit) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val sources = listOf(
        "Guiones" to "production_scripts_v1",
        "Storyboard" to "production_storyboard_shots_v1",
        "Dirección" to "production_direction_items_v1",
        "Rodaje" to "production_shooting_days_v1",
        "Llamados" to "production_call_sheets_v1",
        "Equipo" to "production_team_assignments_v1",
        "Logística" to "production_logistics_records_v1",
        "Tareas" to "production_tasks_v1"
    )
    fun readRecords(key: String): List<JSONObject> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]") ?: "[]")
        buildList { for (i in 0 until array.length()) array.optJSONObject(i)?.let { add(JSONObject(it.toString())) } }
    }.getOrDefault(emptyList())
    val moduleRecords = remember {
        sources.associate { (name, key) -> name to readRecords(key) }
    }
    val all = moduleRecords.values.flatten()
    val total = all.size
    val pending = all.count { item ->
        item.optString("status") in listOf("Pendiente", "En gestión", "Planificada", "Borrador", "En preparación", "Por confirmar", "Asignado", "En curso", "Listo para enviar")
    }
    val completed = all.count { item ->
        item.optString("status") in listOf("Completado", "Completada", "Confirmado", "Aprobado", "Aprobada", "Cerrado", "Cerrada")
    }
    val projects = all.map { it.optString("project").trim() }.filter { it.isNotBlank() }.distinct().sorted()
    val projectsSummary = projects.map { project ->
        val entries = all.filter { it.optString("project").trim().equals(project, ignoreCase = true) }
        Triple(project, entries.size, entries.count { it.optString("status") in listOf("Pendiente", "En gestión", "Planificada", "Borrador", "En preparación", "Por confirmar", "Asignado", "En curso", "Listo para enviar") })
    }.sortedByDescending { it.second }
    var refresh by remember { mutableIntStateOf(0) }
    val updated = remember(refresh) {
        sources.associate { (name, key) -> name to readRecords(key) }
    }
    val currentAll = updated.values.flatten()
    val currentProjects = currentAll.map { it.optString("project").trim() }.filter { it.isNotBlank() }.distinct().sorted()
    val currentPending = currentAll.count { it.optString("status") in listOf("Pendiente", "En gestión", "Planificada", "Borrador", "En preparación", "Por confirmar", "Asignado", "En curso", "Listo para enviar") }
    val currentCompleted = currentAll.count { it.optString("status") in listOf("Completado", "Completada", "Confirmado", "Aprobado", "Aprobada", "Cerrado", "Cerrada") }

    ModuleHeader("🎬 Centro de control de producción", "Vista general de guiones, storyboard, tareas, rodaje, equipo y logística. Consulta los registros locales de tus módulos.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Registros", fontSize = 12.sp, color = Color.Gray)
                Text(currentAll.size.toString(), fontWeight = FontWeight.Bold, fontSize = 24.sp)
            }
        }
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Pendientes", fontSize = 12.sp, color = Color.Gray)
                Text(currentPending.toString(), fontWeight = FontWeight.Bold, fontSize = 24.sp, color = Color(0xFF9A5A00))
            }
        }
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Cerrados", fontSize = 12.sp, color = Color.Gray)
                Text(currentCompleted.toString(), fontWeight = FontWeight.Bold, fontSize = 24.sp, color = Purple)
            }
        }
    }
    Card(shape = RoundedCornerShape(15.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Actividad por módulo", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            updated.forEach { (name, items) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(name, fontSize = 13.sp)
                    Text(items.size.toString(), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            Text("Los totales cuentan registros existentes; no equivalen a tareas terminadas ni a avance porcentual certificado.", color = Color.Gray, fontSize = 11.sp)
        }
    }
    Text("Proyectos con actividad", fontWeight = FontWeight.Bold, fontSize = 17.sp)
    if (currentProjects.isEmpty()) Text("Aún no hay registros vinculados a proyectos en estos módulos.", color = Color.Gray, fontSize = 13.sp)
    currentProjects.forEach { project ->
        val entries = currentAll.filter { it.optString("project").trim().equals(project, ignoreCase = true) }
        val open = entries.count { it.optString("status") !in listOf("Completado", "Completada", "Confirmado", "Aprobado", "Aprobada", "Cerrado", "Cerrada", "Cancelado", "Cancelada", "No requerido") }
        Card(shape = RoundedCornerShape(13.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(project, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("${entries.size} registro(s) · ${open} abierto(s)", color = Purple, fontSize = 12.sp)
                val byModule = updated.filter { (_, items) -> items.any { it.optString("project").trim().equals(project, ignoreCase = true) } }.keys
                Text("Módulos: " + byModule.joinToString(", "), fontSize = 11.sp, color = Color.Gray)
            }
        }
    }
    Text("Accesos rápidos", fontWeight = FontWeight.Bold, fontSize = 17.sp)
    listOf("Guiones", "Storyboard", "Dirección", "Rodaje", "Llamados", "Equipo", "Logística", "Tareas").forEach { section ->
        OutlinedButton(onClick = { onNavigate(section) }, modifier = Modifier.fillMaxWidth()) { Text("Abrir $section") }
    }
    OutlinedButton(onClick = { refresh++ }, modifier = Modifier.fillMaxWidth()) { Text("↻ Actualizar resumen") }
    Text("Panel de consulta local: reúne registros guardados en este dispositivo. No calcula un porcentaje real de producción, no sincroniza equipos externos ni confirma permisos, reservas, asistencia o publicaciones.", color = Color(0xFF8A4B00), fontSize = 11.sp)
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionQualityReviewScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_quality_reviews_v1"
    val categories = listOf("Imagen", "Sonido", "Diálogo", "Continuidad", "Actuación", "Edición", "Efectos visuales", "Color", "Formato / exportación", "Otro")
    val priorities = listOf("Baja", "Media", "Alta", "Crítica")
    val statuses = listOf("Pendiente", "En revisión", "Corrección solicitada", "Aprobado", "Descartado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    var project by remember { mutableStateOf("") }
    var episode by remember { mutableStateOf("") }
    var scene by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(categories.first()) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("Media") }
    var status by remember { mutableStateOf("Pendiente") }
    var assignedTo by remember { mutableStateOf("") }
    var dueDate by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("Todos") }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var categoryMenu by remember { mutableStateOf(false) }
    var priorityMenu by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Registra observaciones audiovisuales y controla su resolución antes de aprobar una escena.") }

    fun clearForm() {
        project = ""; episode = ""; scene = ""; category = categories.first()
        title = ""; description = ""; priority = "Media"; status = "Pendiente"
        assignedTo = ""; dueDate = ""; notes = ""; editingId = null
    }
    fun editRecord(item: JSONObject) {
        editingId = item.optString("id")
        project = item.optString("project"); episode = item.optString("episode")
        scene = item.optString("scene"); category = item.optString("category", categories.first())
        title = item.optString("title"); description = item.optString("description")
        priority = item.optString("priority", "Media"); status = item.optString("status", "Pendiente")
        assignedTo = item.optString("assignedTo"); dueDate = item.optString("dueDate")
        notes = item.optString("notes"); showEditor = true
    }
    val visible = records.filter { filter == "Todos" || it.optString("status") == filter }
        .sortedWith(compareBy<JSONObject> { priorities.indexOf(it.optString("priority")).let { index -> if (index < 0) 99 else index } }.thenBy { it.optString("dueDate").ifBlank { "9999-99-99" } })
    val openCount = records.count { it.optString("status") in listOf("Pendiente", "En revisión", "Corrección solicitada") }
    val criticalCount = records.count { it.optString("priority") == "Crítica" && it.optString("status") != "Aprobado" && it.optString("status") != "Descartado" }
    val approvedCount = records.count { it.optString("status") == "Aprobado" }

    ModuleHeader("🎞️ Centro de calidad y revisión audiovisual", "Registra observaciones de imagen, sonido, diálogos, continuidad y edición; asigna correcciones y documenta aprobaciones.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(11.dp)) {
                Text("Abiertas", fontSize = 11.sp, color = Color.Gray)
                Text(openCount.toString(), fontSize = 23.sp, fontWeight = FontWeight.Bold)
            }
        }
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(11.dp)) {
                Text("Críticas", fontSize = 11.sp, color = Color.Gray)
                Text(criticalCount.toString(), fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB3261E))
            }
        }
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(11.dp)) {
                Text("Aprobadas", fontSize = 11.sp, color = Color.Gray)
                Text(approvedCount.toString(), fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Purple)
            }
        }
    }
    Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Registrar observación") }
    Box {
        OutlinedButton(onClick = { filterMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Mostrar: $filter") }
        DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
            (listOf("Todos") + statuses).forEach { value ->
                DropdownMenuItem(text = { Text(value) }, onClick = { filter = value; filterMenu = false })
            }
        }
    }
    if (visible.isEmpty()) Text("No hay observaciones para este filtro.", color = Color.Gray, fontSize = 13.sp)
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.optString("title"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(item.optString("category") + " · Prioridad " + item.optString("priority") + " · " + item.optString("status"), color = Purple, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                if (item.optString("project").isNotBlank()) Text("Proyecto: " + item.optString("project"), fontSize = 12.sp)
                if (item.optString("episode").isNotBlank() || item.optString("scene").isNotBlank()) Text("Episodio: " + item.optString("episode") + " · Escena: " + item.optString("scene"), fontSize = 12.sp)
                if (item.optString("description").isNotBlank()) Text(item.optString("description"), fontSize = 13.sp)
                if (item.optString("assignedTo").isNotBlank()) Text("Responsable: " + item.optString("assignedTo"), fontSize = 12.sp)
                if (item.optString("dueDate").isNotBlank()) Text("Fecha objetivo: " + item.optString("dueDate"), fontSize = 12.sp)
                if (item.optString("notes").isNotBlank()) Text("Notas: " + item.optString("notes"), fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editRecord(item) }, modifier = Modifier.weight(1f)) { Text("Editar") }
                    TextButton(onClick = {
                        records.removeAll { it.optString("id") == item.optString("id") }
                        persist()
                        message = "Observación eliminada."
                    }, modifier = Modifier.weight(1f)) { Text("Eliminar") }
                }
            }
        }
    }
    Text(message, color = Purple, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editingId == null) "Nueva observación" else "Editar observación") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto") }, singleLine = true)
                    OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Título del hallazgo") }, singleLine = true)
                    Box {
                        OutlinedButton(onClick = { categoryMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Área: $category") }
                        DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                            categories.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { category = value; categoryMenu = false }) }
                        }
                    }
                    OutlinedTextField(episode, { episode = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Episodio / capítulo") }, singleLine = true)
                    OutlinedTextField(scene, { scene = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Escena / toma / minuto") }, singleLine = true)
                    OutlinedTextField(description, { description = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Descripción del problema o revisión") }, minLines = 3)
                    Box {
                        OutlinedButton(onClick = { priorityMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Prioridad: $priority") }
                        DropdownMenu(expanded = priorityMenu, onDismissRequest = { priorityMenu = false }) {
                            priorities.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { priority = value; priorityMenu = false }) }
                        }
                    }
                    Box {
                        OutlinedButton(onClick = { statusMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                        DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                            statuses.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { status = value; statusMenu = false }) }
                        }
                    }
                    OutlinedTextField(assignedTo, { assignedTo = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Responsable de revisión / corrección") }, singleLine = true)
                    OutlinedTextField(dueDate, { dueDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha objetivo (AAAA-MM-DD, opcional)") }, singleLine = true)
                    OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas de revisión y aprobación") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val validDate = dueDate.isBlank() || runCatching { java.time.LocalDate.parse(dueDate.trim()) }.isSuccess
                    if (title.isBlank()) message = "Escribe un título para la observación."
                    else if (!validDate) message = "La fecha debe existir y usar el formato AAAA-MM-DD."
                    else {
                        val id = editingId ?: java.util.UUID.randomUUID().toString()
                        val record = JSONObject().put("id", id).put("project", project.trim())
                            .put("episode", episode.trim()).put("scene", scene.trim()).put("category", category)
                            .put("title", title.trim()).put("description", description.trim())
                            .put("priority", priority).put("status", status).put("assignedTo", assignedTo.trim())
                            .put("dueDate", dueDate.trim()).put("notes", notes.trim()).put("updatedAt", System.currentTimeMillis())
                        val index = records.indexOfFirst { it.optString("id") == id }
                        if (index >= 0) records[index] = record else records.add(record)
                        persist()
                        message = if (editingId == null) "Observación guardada en este dispositivo." else "Observación actualizada."
                        clearForm()
                        showEditor = false
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
        )
    }
    Text("Este centro es un registro manual de revisión: no analiza archivos audiovisuales automáticamente, no detecta defectos por IA ni certifica calidad técnica o derechos de publicación.", color = Color(0xFF8A4B00), fontSize = 11.sp)
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionDeliveryCenterScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_delivery_records_v1"
    val platforms = listOf("YouTube", "TikTok", "Instagram", "Facebook", "Streaming / OTT", "Cliente", "Archivo interno", "Otro")
    val formats = listOf("MP4", "MOV", "AVI", "WebM", "WAV", "MP3", "PNG / JPG", "PDF", "Otro")
    val statuses = listOf("Por preparar", "En edición", "En revisión", "Listo para entregar", "Entregado", "Publicado", "Requiere cambios", "Cancelado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    var project by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var episode by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf(platforms.first()) }
    var format by remember { mutableStateOf(formats.first()) }
    var resolution by remember { mutableStateOf("1080p") }
    var aspect by remember { mutableStateOf("16:9") }
    var version by remember { mutableStateOf("v1") }
    var dueDate by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var destination by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var responsible by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("Todos") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var platformMenu by remember { mutableStateOf(false) }
    var formatMenu by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Organiza entregables y registra manualmente su preparación, entrega o publicación.") }

    fun clearForm() {
        project = ""; title = ""; episode = ""; platform = platforms.first()
        format = formats.first(); resolution = "1080p"; aspect = "16:9"; version = "v1"
        dueDate = ""; status = statuses.first(); destination = ""; link = ""
        responsible = ""; notes = ""; editingId = null
    }
    fun editRecord(item: JSONObject) {
        editingId = item.optString("id")
        project = item.optString("project"); title = item.optString("title")
        episode = item.optString("episode"); platform = item.optString("platform", platforms.first())
        format = item.optString("format", formats.first()); resolution = item.optString("resolution", "1080p")
        aspect = item.optString("aspect", "16:9"); version = item.optString("version", "v1")
        dueDate = item.optString("dueDate"); status = item.optString("status", statuses.first())
        destination = item.optString("destination"); link = item.optString("link")
        responsible = item.optString("responsible"); notes = item.optString("notes")
        showEditor = true
    }
    val visible = records.filter { filter == "Todos" || it.optString("status") == filter }
        .sortedBy { it.optString("dueDate").ifBlank { "9999-99-99" } }
    val pending = records.count { it.optString("status") !in listOf("Entregado", "Publicado", "Cancelado") }
    val delivered = records.count { it.optString("status") == "Entregado" }
    val published = records.count { it.optString("status") == "Publicado" }

    ModuleHeader("📦 Centro de distribución y entregas", "Prepara entregables, especifica formatos y destinos, controla versiones y registra la entrega o publicación.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(11.dp)) {
                Text("Pendientes", fontSize = 11.sp, color = Color.Gray)
                Text(pending.toString(), fontSize = 23.sp, fontWeight = FontWeight.Bold)
            }
        }
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(11.dp)) {
                Text("Entregados", fontSize = 11.sp, color = Color.Gray)
                Text(delivered.toString(), fontSize = 23.sp, fontWeight = FontWeight.Bold)
            }
        }
        Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(11.dp)) {
                Text("Publicados", fontSize = 11.sp, color = Color.Gray)
                Text(published.toString(), fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Purple)
            }
        }
    }
    Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Nuevo entregable") }
    Box {
        OutlinedButton(onClick = { filterMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Filtrar: $filter") }
        DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
            (listOf("Todos") + statuses).forEach { value ->
                DropdownMenuItem(text = { Text(value) }, onClick = { filter = value; filterMenu = false })
            }
        }
    }
    if (visible.isEmpty()) Text("Todavía no hay entregables en este filtro.", color = Color.Gray, fontSize = 13.sp)
    visible.forEach { item ->
        Card(shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.optString("title"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(item.optString("platform") + " · " + item.optString("format") + " · " + item.optString("status"), color = Purple, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (item.optString("project").isNotBlank()) Text("Proyecto: " + item.optString("project"), fontSize = 12.sp)
                if (item.optString("episode").isNotBlank()) Text("Episodio / pieza: " + item.optString("episode"), fontSize = 12.sp)
                Text("Versión " + item.optString("version") + " · " + item.optString("resolution") + " · " + item.optString("aspect"), fontSize = 12.sp)
                if (item.optString("dueDate").isNotBlank()) Text("Fecha objetivo: " + item.optString("dueDate"), fontSize = 12.sp)
                if (item.optString("destination").isNotBlank()) Text("Destino: " + item.optString("destination"), fontSize = 12.sp)
                if (item.optString("responsible").isNotBlank()) Text("Responsable: " + item.optString("responsible"), fontSize = 12.sp)
                if (item.optString("link").isNotBlank()) Text("Referencia: " + item.optString("link"), fontSize = 12.sp)
                if (item.optString("notes").isNotBlank()) Text("Notas: " + item.optString("notes"), fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editRecord(item) }, modifier = Modifier.weight(1f)) { Text("Editar") }
                    TextButton(onClick = {
                        records.removeAll { it.optString("id") == item.optString("id") }
                        persist()
                        message = "Entregable eliminado."
                    }, modifier = Modifier.weight(1f)) { Text("Eliminar") }
                }
            }
        }
    }
    Text(message, color = Purple, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editingId == null) "Nuevo entregable" else "Editar entregable") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(project, { project = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Proyecto") }, singleLine = true)
                    OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre del entregable") }, singleLine = true)
                    OutlinedTextField(episode, { episode = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Episodio / pieza / campaña") }, singleLine = true)
                    Box {
                        OutlinedButton(onClick = { platformMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Plataforma: $platform") }
                        DropdownMenu(expanded = platformMenu, onDismissRequest = { platformMenu = false }) {
                            platforms.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { platform = value; platformMenu = false }) }
                        }
                    }
                    Box {
                        OutlinedButton(onClick = { formatMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Formato: $format") }
                        DropdownMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                            formats.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { format = value; formatMenu = false }) }
                        }
                    }
                    OutlinedTextField(resolution, { resolution = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Resolución (ej. 1080p, 4K)") }, singleLine = true)
                    OutlinedTextField(aspect, { aspect = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Relación de aspecto (ej. 16:9, 9:16)") }, singleLine = true)
                    OutlinedTextField(version, { version = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Versión (ej. v1, final)") }, singleLine = true)
                    OutlinedTextField(dueDate, { dueDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Fecha objetivo (AAAA-MM-DD, opcional)") }, singleLine = true)
                    Box {
                        OutlinedButton(onClick = { statusMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                        DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                            statuses.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { status = value; statusMenu = false }) }
                        }
                    }
                    OutlinedTextField(destination, { destination = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Destino / carpeta / canal") }, singleLine = true)
                    OutlinedTextField(link, { link = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Enlace de referencia (opcional)") }, singleLine = true)
                    OutlinedTextField(responsible, { responsible = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Responsable") }, singleLine = true)
                    OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notas y requisitos de entrega") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val validDate = dueDate.isBlank() || runCatching { java.time.LocalDate.parse(dueDate.trim()) }.isSuccess
                    val validLink = link.isBlank() || runCatching {
                        val uri = android.net.Uri.parse(link.trim())
                        uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank()
                    }.getOrDefault(false)
                    if (title.isBlank()) message = "Escribe el nombre del entregable."
                    else if (!validDate) message = "La fecha debe existir y usar el formato AAAA-MM-DD."
                    else if (!validLink) message = "El enlace debe comenzar con http:// o https:// y tener un dominio."
                    else {
                        val id = editingId ?: java.util.UUID.randomUUID().toString()
                        val record = JSONObject().put("id", id).put("project", project.trim())
                            .put("title", title.trim()).put("episode", episode.trim()).put("platform", platform)
                            .put("format", format).put("resolution", resolution.trim()).put("aspect", aspect.trim())
                            .put("version", version.trim()).put("dueDate", dueDate.trim()).put("status", status)
                            .put("destination", destination.trim()).put("link", link.trim())
                            .put("responsible", responsible.trim()).put("notes", notes.trim())
                            .put("updatedAt", System.currentTimeMillis())
                        val index = records.indexOfFirst { it.optString("id") == id }
                        if (index >= 0) records[index] = record else records.add(record)
                        persist()
                        message = if (editingId == null) "Entregable guardado en este dispositivo." else "Entregable actualizado."
                        clearForm()
                        showEditor = false
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
        )
    }
    Text("Seguimiento manual: no sube archivos, no publica automáticamente ni verifica requisitos o aceptación de las plataformas. El enlace es una referencia informativa.", color = Color(0xFF8A4B00), fontSize = 11.sp)
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionAssetLibraryScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_media_assets_v1"
    val types = listOf("Vídeo", "Imagen", "Audio", "Música", "Logotipo", "Miniatura", "Documento", "Proyecto editable", "Otro")
    val statuses = listOf("Disponible", "En uso", "Por revisar", "Archivado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf("Todos") }
    var title by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var assetType by remember { mutableStateOf(types.first()) }
    var format by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var rights by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; title = ""; project = ""; assetType = types.first()
        format = ""; location = ""; rights = ""; status = statuses.first(); notes = ""
    }
    val filtered = records.filter { item ->
        (typeFilter == "Todos" || item.optString("type") == typeFilter) &&
            (query.isBlank() || listOf("title", "project", "format", "location", "rights", "notes")
                .any { item.optString(it).contains(query.trim(), ignoreCase = true) })
    }.sortedByDescending { it.optLong("updatedAt") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Biblioteca multimedia", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text("Inventario local de recursos reutilizables para películas, series, episodios y contenido social.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(12.dp)) { Text("Recursos"); Text(records.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(12.dp)) { Text("Disponibles"); Text(records.count { it.optString("status") == "Disponible" }.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(12.dp)) { Text("Por revisar"); Text(records.count { it.optString("status") == "Por revisar" }.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
        }
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("Agregar recurso") }
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Buscar por nombre, proyecto, formato o ubicación") }, singleLine = true)
        var filterExpanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = filterExpanded, onExpandedChange = { filterExpanded = !filterExpanded }) {
            OutlinedTextField(typeFilter, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Tipo de recurso") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(filterExpanded) })
            ExposedDropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf("Todos") + types).forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { typeFilter = option; filterExpanded = false }) }
            }
        }
        if (filtered.isEmpty()) Text("No hay recursos que coincidan. Agrega el primero o cambia el filtro.", color = Color.Gray)
        filtered.forEach { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("title", "Recurso sin nombre"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("${item.optString("type")} · ${item.optString("format").ifBlank { "Formato no indicado" }}", color = Purple, fontSize = 12.sp)
                    Text("Proyecto: ${item.optString("project").ifBlank { "General" }}", fontSize = 12.sp)
                    if (item.optString("location").isNotBlank()) Text("Ubicación / referencia: ${item.optString("location")}", fontSize = 12.sp)
                    if (item.optString("rights").isNotBlank()) Text("Derechos / licencia: ${item.optString("rights")}", fontSize = 12.sp)
                    Text("Estado: ${item.optString("status")}", fontSize = 12.sp)
                    if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = item.optString("id"); title = item.optString("title")
                            project = item.optString("project"); assetType = item.optString("type").ifBlank { types.first() }
                            format = item.optString("format"); location = item.optString("location")
                            rights = item.optString("rights"); status = item.optString("status").ifBlank { statuses.first() }
                            notes = item.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(item); persist(); message = "Recurso eliminado del inventario local." }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = Purple)
        Text("La biblioteca registra metadatos y referencias. No carga, sincroniza, reproduce ni verifica archivos o licencias automáticamente.", color = Color(0xFF8A4B00), fontSize = 11.sp)
    }
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false; clearForm() },
            title = { Text(if (editingId == null) "Nuevo recurso" else "Editar recurso") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Nombre del recurso *") }, singleLine = true)
                    OutlinedTextField(project, { project = it }, label = { Text("Proyecto") }, singleLine = true)
                    var typeExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = typeExpanded, onExpandedChange = { typeExpanded = !typeExpanded }) {
                        OutlinedTextField(assetType, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Tipo") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(typeExpanded) })
                        ExposedDropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                            types.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { assetType = option; typeExpanded = false }) }
                        }
                    }
                    OutlinedTextField(format, { format = it }, label = { Text("Formato / resolución / duración") })
                    OutlinedTextField(location, { location = it }, label = { Text("Ruta o enlace de referencia") })
                    OutlinedTextField(rights, { rights = it }, label = { Text("Derechos / licencia / autoría") })
                    var statusExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = statusExpanded, onExpandedChange = { statusExpanded = !statusExpanded }) {
                        OutlinedTextField(status, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Estado") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(statusExpanded) })
                        ExposedDropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                            statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                        }
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notas") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isBlank()) message = "Escribe el nombre del recurso."
                    else {
                        val id = editingId ?: java.util.UUID.randomUUID().toString()
                        val record = JSONObject().put("id", id).put("title", title.trim())
                            .put("project", project.trim()).put("type", assetType).put("format", format.trim())
                            .put("location", location.trim()).put("rights", rights.trim()).put("status", status)
                            .put("notes", notes.trim()).put("updatedAt", System.currentTimeMillis())
                        val index = records.indexOfFirst { it.optString("id") == id }
                        if (index >= 0) records[index] = record else records.add(record)
                        persist(); message = if (editingId == null) "Recurso agregado." else "Recurso actualizado."
                        showEditor = false; clearForm()
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
        )
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionDubbingStudioScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_dubbing_lines_v1"
    val lineTypes = listOf("Diálogo", "Narración", "Voz en off", "Anuncio", "Efecto vocal", "Otro")
    val statuses = listOf("Por grabar", "Grabando", "Grabado", "Por revisar", "Aprobado", "Repetir toma")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("Todos") }
    var project by remember { mutableStateOf("") }
    var episode by remember { mutableStateOf("") }
    var scene by remember { mutableStateOf("") }
    var character by remember { mutableStateOf("") }
    var voice by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("Español") }
    var lineType by remember { mutableStateOf(lineTypes.first()) }
    var dialogue by remember { mutableStateOf("") }
    var take by remember { mutableStateOf("1") }
    var timecode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; project = ""; episode = ""; scene = ""; character = ""; voice = ""
        language = "Español"; lineType = lineTypes.first(); dialogue = ""; take = "1"
        timecode = ""; status = statuses.first(); notes = ""
    }
    val filtered = records.filter { item ->
        (statusFilter == "Todos" || item.optString("status") == statusFilter) &&
            (query.isBlank() || listOf("project", "episode", "scene", "character", "voice", "language", "dialogue", "notes")
                .any { item.optString(it).contains(query.trim(), ignoreCase = true) })
    }.sortedWith(compareBy<JSONObject> { it.optString("project") }.thenBy { it.optString("episode") }.thenBy { it.optString("scene") })
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Doblaje, voces y diálogos", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text("Organiza el trabajo de voz por proyecto, episodio, escena y personaje.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Líneas"); Text(records.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Pendientes"); Text(records.count { it.optString("status") == "Por grabar" || it.optString("status") == "Repetir toma" }.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Aprobadas"); Text(records.count { it.optString("status") == "Aprobado" }.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
        }
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("Agregar diálogo o toma") }
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Buscar personaje, escena, voz o diálogo") }, singleLine = true)
        var filterExpanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = filterExpanded, onExpandedChange = { filterExpanded = !filterExpanded }) {
            OutlinedTextField(statusFilter, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Filtrar por estado") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(filterExpanded) })
            ExposedDropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf("Todos") + statuses).forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { statusFilter = option; filterExpanded = false }) }
            }
        }
        if (filtered.isEmpty()) Text("No hay líneas registradas para este filtro.", color = Color.Gray)
        filtered.forEach { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("character").ifBlank { "Voz / personaje sin asignar" }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("${item.optString("project").ifBlank { "Proyecto general" }} · Episodio ${item.optString("episode").ifBlank { "—" }} · Escena ${item.optString("scene").ifBlank { "—" }}", fontSize = 12.sp)
                    Text("${item.optString("lineType")} · ${item.optString("language")} · Voz: ${item.optString("voice").ifBlank { "Por asignar" }}", color = Purple, fontSize = 12.sp)
                    Text(item.optString("dialogue"), fontSize = 14.sp)
                    Text("Toma ${item.optString("take")} · TC ${item.optString("timecode").ifBlank { "No indicado" }} · ${item.optString("status")}", fontSize = 12.sp)
                    if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = item.optString("id"); project = item.optString("project")
                            episode = item.optString("episode"); scene = item.optString("scene")
                            character = item.optString("character"); voice = item.optString("voice")
                            language = item.optString("language").ifBlank { "Español" }
                            lineType = item.optString("lineType").ifBlank { lineTypes.first() }
                            dialogue = item.optString("dialogue"); take = item.optString("take").ifBlank { "1" }
                            timecode = item.optString("timecode"); status = item.optString("status").ifBlank { statuses.first() }
                            notes = item.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(item); persist(); message = "Registro eliminado." }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = Purple)
        Text("Seguimiento manual: no graba audio, genera voces, sincroniza labios ni analiza automáticamente la interpretación o la mezcla.", color = Color(0xFF8A4B00), fontSize = 11.sp)
    }
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false; clearForm() },
            title = { Text(if (editingId == null) "Nueva línea de voz" else "Editar línea de voz") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(project, { project = it }, label = { Text("Proyecto") }, singleLine = true)
                    OutlinedTextField(episode, { episode = it }, label = { Text("Episodio") }, singleLine = true)
                    OutlinedTextField(scene, { scene = it }, label = { Text("Escena") }, singleLine = true)
                    OutlinedTextField(character, { character = it }, label = { Text("Personaje") }, singleLine = true)
                    OutlinedTextField(voice, { voice = it }, label = { Text("Actor / voz asignada") }, singleLine = true)
                    OutlinedTextField(language, { language = it }, label = { Text("Idioma / variante") }, singleLine = true)
                    var lineTypeExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = lineTypeExpanded, onExpandedChange = { lineTypeExpanded = !lineTypeExpanded }) {
                        OutlinedTextField(lineType, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Tipo de línea") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(lineTypeExpanded) })
                        ExposedDropdownMenu(expanded = lineTypeExpanded, onDismissRequest = { lineTypeExpanded = false }) {
                            lineTypes.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { lineType = option; lineTypeExpanded = false }) }
                        }
                    }
                    OutlinedTextField(dialogue, { dialogue = it }, label = { Text("Texto del diálogo / guion de voz *") }, minLines = 3)
                    OutlinedTextField(take, { take = it }, label = { Text("Número de toma") }, singleLine = true)
                    OutlinedTextField(timecode, { timecode = it }, label = { Text("Código de tiempo / referencia") }, singleLine = true)
                    var statusExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = statusExpanded, onExpandedChange = { statusExpanded = !statusExpanded }) {
                        OutlinedTextField(status, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Estado") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(statusExpanded) })
                        ExposedDropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                            statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                        }
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notas de dirección / pronunciación / sincronía") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val takeNumber = take.trim().toIntOrNull()
                    if (dialogue.isBlank()) message = "Escribe el texto del diálogo o la línea de voz."
                    else if (takeNumber == null || takeNumber < 1) message = "El número de toma debe ser un entero mayor que cero."
                    else {
                        val id = editingId ?: java.util.UUID.randomUUID().toString()
                        val record = JSONObject().put("id", id).put("project", project.trim())
                            .put("episode", episode.trim()).put("scene", scene.trim()).put("character", character.trim())
                            .put("voice", voice.trim()).put("language", language.trim()).put("lineType", lineType)
                            .put("dialogue", dialogue.trim()).put("take", takeNumber).put("timecode", timecode.trim())
                            .put("status", status).put("notes", notes.trim()).put("updatedAt", System.currentTimeMillis())
                        val index = records.indexOfFirst { it.optString("id") == id }
                        if (index >= 0) records[index] = record else records.add(record)
                        persist(); message = if (editingId == null) "Línea de voz guardada." else "Línea de voz actualizada."
                        showEditor = false; clearForm()
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
        )
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionDistributionRightsScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_distribution_rights_v1"
    val rightsTypes = listOf("Exhibición", "Streaming", "Televisión", "Cine", "VOD / TVOD", "SVOD", "AVOD", "Redes sociales", "Festival", "Distribución física", "Otro")
    val statuses = listOf("Por negociar", "En negociación", "Licencia propuesta", "Firmada", "Activa", "Por vencer", "Vencida", "Rescindida")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("Todos") }
    var project by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var distributor by remember { mutableStateOf("") }
    var territory by remember { mutableStateOf("") }
    var rightsType by remember { mutableStateOf(rightsTypes.first()) }
    var startDate by remember { mutableStateOf("") }
    var endDate by remember { mutableStateOf("") }
    var exclusivity by remember { mutableStateOf("No exclusiva") }
    var licenseFee by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("MXN") }
    var platform by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var contractLink by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; project = ""; title = ""; distributor = ""; territory = ""
        rightsType = rightsTypes.first(); startDate = ""; endDate = ""; exclusivity = "No exclusiva"
        licenseFee = ""; currency = "MXN"; platform = ""; status = statuses.first()
        contractLink = ""; notes = ""
    }
    val visible = records.filter { item ->
        val haystack = listOf("project", "title", "distributor", "territory", "rightsType", "platform")
            .joinToString(" ") { item.optString(it) }
        (statusFilter == "Todos" || item.optString("status") == statusFilter) &&
            (query.isBlank() || haystack.contains(query, ignoreCase = true))
    }.sortedBy { it.optString("endDate", "9999-99-99") }
    val active = records.count { it.optString("status") == "Activa" }
    val negotiating = records.count { it.optString("status") in listOf("Por negociar", "En negociación", "Licencia propuesta") }
    val expiring = records.count { it.optString("status") == "Por vencer" }
    val expired = records.count { it.optString("status") == "Vencida" }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Distribución y derechos internacionales", style = MaterialTheme.typography.headlineSmall)
        Text("Control manual de territorios, licencias, ventanas y vigencia de derechos.", color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Licencias" to records.size, "Activas" to active, "Negociación" to negotiating, "Por vencer" to expiring).forEach { (label, count) ->
                Card(Modifier.weight(1f)) {
                    Column(Modifier.padding(8.dp)) {
                        Text(count.toString(), style = MaterialTheme.typography.titleLarge)
                        Text(label, fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }
        if (expired > 0) Text("Atención: $expired licencia(s) marcada(s) como vencidas.", color = MaterialTheme.colorScheme.error)
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Registrar derechos o licencia") }
        OutlinedTextField(query, { query = it }, label = { Text("Buscar proyecto, distribuidor, territorio o plataforma") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        var filterExpanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { filterExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $statusFilter") }
            DropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf("Todos") + statuses).forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { statusFilter = option; filterExpanded = false }) }
            }
        }
        if (visible.isEmpty()) Text(if (records.isEmpty()) "Aún no hay licencias registradas." else "No hay licencias con esos filtros.", color = Color.Gray)
        else visible.forEach { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("title", "Sin título"), style = MaterialTheme.typography.titleMedium)
                    Text("${item.optString("project", "Sin proyecto")} · ${item.optString("rightsType")}", color = Color.Gray)
                    Text("Distribuidor: ${item.optString("distributor", "Sin asignar")} · Territorio: ${item.optString("territory", "Sin definir")}")
                    Text("Vigencia: ${item.optString("startDate", "Sin inicio")} – ${item.optString("endDate", "Sin vencimiento")}")
                    Text("Estado: ${item.optString("status")} · ${item.optString("exclusivity")}")
                    if (item.optString("licenseFee").isNotBlank()) Text("Licencia: ${item.optString("licenseFee")} ${item.optString("currency")}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = item.optString("id"); project = item.optString("project"); title = item.optString("title")
                            distributor = item.optString("distributor"); territory = item.optString("territory")
                            rightsType = item.optString("rightsType", rightsTypes.first()); startDate = item.optString("startDate")
                            endDate = item.optString("endDate"); exclusivity = item.optString("exclusivity", "No exclusiva")
                            licenseFee = item.optString("licenseFee"); currency = item.optString("currency", "MXN")
                            platform = item.optString("platform"); status = item.optString("status", statuses.first())
                            contractLink = item.optString("contractLink"); notes = item.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(item); persist(); message = "Registro eliminado." }) {
                            Text("Eliminar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false; clearForm() },
        title = { Text(if (editingId == null) "Registrar licencia / derechos" else "Editar licencia / derechos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(project, { project = it }, label = { Text("Proyecto / producción") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(title, { title = it }, label = { Text("Nombre del acuerdo *") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(distributor, { distributor = it }, label = { Text("Distribuidor / licenciatario") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(territory, { territory = it }, label = { Text("País o territorio *") }, modifier = Modifier.fillMaxWidth())
                var rightsExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { rightsExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Derecho: $rightsType") }
                    DropdownMenu(expanded = rightsExpanded, onDismissRequest = { rightsExpanded = false }) {
                        rightsTypes.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { rightsType = option; rightsExpanded = false }) }
                    }
                }
                OutlinedTextField(platform, { platform = it }, label = { Text("Plataforma / canal") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(startDate, { startDate = it }, label = { Text("Inicio de vigencia (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(endDate, { endDate = it }, label = { Text("Fin de vigencia (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(exclusivity, { exclusivity = it }, label = { Text("Exclusividad") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(licenseFee, { licenseFee = it }, label = { Text("Importe de licencia (opcional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(currency, { currency = it }, label = { Text("Moneda (MXN, USD, EUR...)") }, modifier = Modifier.fillMaxWidth())
                var statusExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { statusExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                    DropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                        statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                    }
                }
                OutlinedTextField(contractLink, { contractLink = it }, label = { Text("Enlace al contrato / documento") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Restricciones y notas") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val validStart = startDate.isBlank() || runCatching { java.time.LocalDate.parse(startDate.trim()); true }.getOrDefault(false)
                val validEnd = endDate.isBlank() || runCatching { java.time.LocalDate.parse(endDate.trim()); true }.getOrDefault(false)
                val ordered = startDate.isBlank() || endDate.isBlank() || runCatching { java.time.LocalDate.parse(endDate.trim()).isAfter(java.time.LocalDate.parse(startDate.trim())) || endDate.trim() == startDate.trim() }.getOrDefault(false)
                val fee = if (licenseFee.isBlank()) 0.0 else licenseFee.trim().replace(",", ".").toDoubleOrNull()
                if (title.isBlank() || territory.isBlank()) message = "Indica el nombre del acuerdo y el territorio."
                else if (!validStart || !validEnd || !ordered) message = "Revisa las fechas: usa AAAA-MM-DD y el fin no puede ser anterior al inicio."
                else if (fee == null || !fee.isFinite() || fee < 0.0) message = "El importe debe ser un número válido no negativo."
                else {
                    val id = editingId ?: java.util.UUID.randomUUID().toString()
                    val record = JSONObject().put("id", id).put("project", project.trim()).put("title", title.trim())
                        .put("distributor", distributor.trim()).put("territory", territory.trim()).put("rightsType", rightsType)
                        .put("platform", platform.trim()).put("startDate", startDate.trim()).put("endDate", endDate.trim())
                        .put("exclusivity", exclusivity.trim()).put("licenseFee", licenseFee.trim()).put("currency", currency.trim())
                        .put("status", status).put("contractLink", contractLink.trim()).put("notes", notes.trim())
                        .put("updatedAt", System.currentTimeMillis())
                    val index = records.indexOfFirst { it.optString("id") == id }
                    if (index >= 0) records[index] = record else records.add(record)
                    persist(); message = if (editingId == null) "Derechos registrados." else "Licencia actualizada."
                    showEditor = false; clearForm()
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
    )
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionReleaseLaunchScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_release_launches_v1"
    val types = listOf("Estreno digital", "Estreno en cine", "Festival", "Premiere", "Lanzamiento en redes", "Entrega a plataforma", "Otro")
    val statuses = listOf("Planeado", "En preparación", "Confirmado", "En lanzamiento", "Publicado", "Finalizado", "Pospuesto", "Cancelado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("Todos") }
    var project by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(types.first()) }
    var platform by remember { mutableStateOf("") }
    var territory by remember { mutableStateOf("") }
    var releaseDate by remember { mutableStateOf("") }
    var releaseTime by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var link by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; project = ""; title = ""; type = types.first(); platform = ""
        territory = ""; releaseDate = ""; releaseTime = ""; owner = ""; status = statuses.first()
        link = ""; notes = ""
    }
    val visible = records.filter { item ->
        val haystack = listOf("project", "title", "type", "platform", "territory", "owner")
            .joinToString(" ") { item.optString(it) }
        (statusFilter == "Todos" || item.optString("status") == statusFilter) &&
            (query.isBlank() || haystack.contains(query, ignoreCase = true))
    }.sortedWith(compareBy<JSONObject> { it.optString("releaseDate", "9999-99-99") }.thenBy { it.optString("releaseTime") })
    val upcoming = records.count { it.optString("status") in listOf("Planeado", "En preparación", "Confirmado") }
    val confirmed = records.count { it.optString("status") == "Confirmado" }
    val completed = records.count { it.optString("status") in listOf("Publicado", "Finalizado") }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Centro de estrenos y lanzamientos", style = MaterialTheme.typography.headlineSmall)
        Text("Planifica premieres, festivales, estrenos digitales y entregas por plataforma.", color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Eventos" to records.size, "Por preparar" to upcoming, "Confirmados" to confirmed, "Concluidos" to completed).forEach { (label, count) ->
                Card(Modifier.weight(1f)) {
                    Column(Modifier.padding(8.dp)) {
                        Text(count.toString(), style = MaterialTheme.typography.titleLarge)
                        Text(label, fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Programar estreno o lanzamiento") }
        OutlinedTextField(query, { query = it }, label = { Text("Buscar proyecto, evento, plataforma o territorio") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        var filterExpanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { filterExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $statusFilter") }
            DropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf("Todos") + statuses).forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { statusFilter = option; filterExpanded = false }) }
            }
        }
        if (visible.isEmpty()) Text(if (records.isEmpty()) "Todavía no hay estrenos registrados." else "No hay eventos con esos filtros.", color = Color.Gray)
        else visible.forEach { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("title", "Sin título"), style = MaterialTheme.typography.titleMedium)
                    Text("${item.optString("type")} · ${item.optString("project", "Sin proyecto")}", color = Color.Gray)
                    Text("${item.optString("releaseDate", "Fecha pendiente")} ${item.optString("releaseTime")}".trim())
                    Text("Plataforma: ${item.optString("platform", "Sin definir")} · Territorio: ${item.optString("territory", "Sin definir")}")
                    Text("Estado: ${item.optString("status")}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = item.optString("id"); project = item.optString("project"); title = item.optString("title")
                            type = item.optString("type", types.first()); platform = item.optString("platform")
                            territory = item.optString("territory"); releaseDate = item.optString("releaseDate")
                            releaseTime = item.optString("releaseTime"); owner = item.optString("owner")
                            status = item.optString("status", statuses.first()); link = item.optString("link")
                            notes = item.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(item); persist(); message = "Evento eliminado." }) {
                            Text("Eliminar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false; clearForm() },
        title = { Text(if (editingId == null) "Nuevo estreno o lanzamiento" else "Editar evento") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(project, { project = it }, label = { Text("Proyecto / producción") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(title, { title = it }, label = { Text("Nombre del evento *") }, modifier = Modifier.fillMaxWidth())
                var typeExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { typeExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Tipo: $type") }
                    DropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                        types.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { type = option; typeExpanded = false }) }
                    }
                }
                OutlinedTextField(platform, { platform = it }, label = { Text("Plataforma / sala / festival") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(territory, { territory = it }, label = { Text("País o territorio") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(releaseDate, { releaseDate = it }, label = { Text("Fecha (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(releaseTime, { releaseTime = it }, label = { Text("Hora local (HH:MM)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(owner, { owner = it }, label = { Text("Responsable") }, modifier = Modifier.fillMaxWidth())
                var statusExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { statusExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                    DropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                        statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                    }
                }
                OutlinedTextField(link, { link = it }, label = { Text("Enlace de evento o publicación") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Notas / requisitos") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val validDate = if (releaseDate.isBlank()) true else runCatching { java.time.LocalDate.parse(releaseDate.trim()); true }.getOrDefault(false)
                val validTime = releaseTime.isBlank() || releaseTime.trim().matches(Regex("^([01]\\d|2[0-3]):[0-5]\\d$"))
                if (title.isBlank()) message = "Escribe el nombre del evento."
                else if (!validDate) message = "La fecha debe ser válida y usar AAAA-MM-DD."
                else if (!validTime) message = "La hora debe usar el formato HH:MM."
                else {
                    val id = editingId ?: java.util.UUID.randomUUID().toString()
                    val record = JSONObject().put("id", id).put("project", project.trim()).put("title", title.trim())
                        .put("type", type).put("platform", platform.trim()).put("territory", territory.trim())
                        .put("releaseDate", releaseDate.trim()).put("releaseTime", releaseTime.trim())
                        .put("owner", owner.trim()).put("status", status).put("link", link.trim())
                        .put("notes", notes.trim()).put("updatedAt", System.currentTimeMillis())
                    val index = records.indexOfFirst { it.optString("id") == id }
                    if (index >= 0) records[index] = record else records.add(record)
                    persist(); message = if (editingId == null) "Estreno programado." else "Evento actualizado."
                    showEditor = false; clearForm()
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
    )
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionPromoCampaignScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_promo_assets_v1"
    val types = listOf("Tráiler", "Teaser", "Clip", "Póster", "Portada", "Key art", "Reel", "Spot", "Otro")
    val statuses = listOf("Idea", "En preparación", "En edición", "En revisión", "Aprobado", "Programado", "Publicado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("Todos") }
    var typeFilter by remember { mutableStateOf("Todos") }
    var project by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(types.first()) }
    var platform by remember { mutableStateOf("") }
    var audience by remember { mutableStateOf("") }
    var format by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf("") }
    var publishDate by remember { mutableStateOf("") }
    var version by remember { mutableStateOf("1") }
    var status by remember { mutableStateOf(statuses.first()) }
    var referenceLink by remember { mutableStateOf("") }
    var copyText by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; project = ""; title = ""; type = types.first(); platform = ""
        audience = ""; format = ""; duration = ""; publishDate = ""; version = "1"
        status = statuses.first(); referenceLink = ""; copyText = ""; notes = ""
    }
    val visible = records.filter { record ->
        val haystack = listOf("project", "title", "targetPlatform", "audience", "copyText")
            .joinToString(" ") { record.optString(it) }
        (statusFilter == "Todos" || record.optString("status") == statusFilter) &&
            (typeFilter == "Todos" || record.optString("type") == typeFilter) &&
            (query.isBlank() || haystack.contains(query, ignoreCase = true))
    }.sortedByDescending { it.optLong("updatedAt") }
    val approved = records.count { it.optString("status") == "Aprobado" }
    val published = records.count { it.optString("status") == "Publicado" }
    val active = records.count { it.optString("status") in listOf("En preparación", "En edición", "En revisión") }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Promoción cinematográfica", style = MaterialTheme.typography.headlineSmall)
        Text("Organiza tráileres, avances y piezas de campaña para cada producción.", color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Piezas" to records.size, "En proceso" to active, "Aprobadas" to approved, "Publicadas" to published).forEach { (label, count) ->
                Card(Modifier.weight(1f)) {
                    Column(Modifier.padding(9.dp)) {
                        Text(count.toString(), style = MaterialTheme.typography.titleLarge)
                        Text(label, fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Nueva pieza promocional") }
        OutlinedTextField(query, { query = it }, label = { Text("Buscar proyecto, título, plataforma o público") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            var statusExpanded by remember { mutableStateOf(false) }
            var typeExpanded by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { statusExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(statusFilter, maxLines = 1) }
                DropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                    (listOf("Todos") + statuses).forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { statusFilter = option; statusExpanded = false }) }
                }
            }
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { typeExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(typeFilter, maxLines = 1) }
                DropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                    (listOf("Todos") + types).forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { typeFilter = option; typeExpanded = false }) }
                }
            }
        }
        if (visible.isEmpty()) Text(if (records.isEmpty()) "Aún no hay piezas promocionales. Crea la primera campaña." else "No hay resultados con esos filtros.", color = Color.Gray)
        else visible.forEach { record ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(record.optString("title", "Sin título"), style = MaterialTheme.typography.titleMedium)
                    Text("${record.optString("type")} · ${record.optString("project", "Sin proyecto")}", color = Color.Gray)
                    Text("Estado: ${record.optString("status")} · Plataforma: ${record.optString("targetPlatform", "Sin definir")}")
                    val date = record.optString("publishDate")
                    if (date.isNotBlank()) Text("Publicación prevista: $date", fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = record.optString("id"); project = record.optString("project"); title = record.optString("title")
                            type = record.optString("type", types.first()); platform = record.optString("targetPlatform")
                            audience = record.optString("audience"); format = record.optString("format")
                            duration = record.optString("duration"); publishDate = record.optString("publishDate")
                            version = record.optString("version", "1"); status = record.optString("status", statuses.first())
                            referenceLink = record.optString("referenceLink"); copyText = record.optString("copyText")
                            notes = record.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(record); persist(); message = "Pieza eliminada." }) {
                            Text("Eliminar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false; clearForm() },
        title = { Text(if (editingId == null) "Nueva pieza promocional" else "Editar pieza promocional") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(project, { project = it }, label = { Text("Proyecto / producción") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(title, { title = it }, label = { Text("Título de la pieza *") }, modifier = Modifier.fillMaxWidth())
                var typeExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { typeExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Tipo: $type") }
                    DropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                        types.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { type = option; typeExpanded = false }) }
                    }
                }
                OutlinedTextField(platform, { platform = it }, label = { Text("Plataforma objetivo") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(audience, { audience = it }, label = { Text("Público objetivo") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(format, { format = it }, label = { Text("Formato / relación de aspecto") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(duration, { duration = it }, label = { Text("Duración (ej. 00:30)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(publishDate, { publishDate = it }, label = { Text("Fecha prevista (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(version, { version = it }, label = { Text("Versión") }, modifier = Modifier.fillMaxWidth())
                var statusExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { statusExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                    DropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                        statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                    }
                }
                OutlinedTextField(referenceLink, { referenceLink = it }, label = { Text("Enlace de referencia (opcional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(copyText, { copyText = it }, label = { Text("Eslogan / texto promocional") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notas de campaña") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsedDate = if (publishDate.isBlank()) true else runCatching { java.time.LocalDate.parse(publishDate.trim()); true }.getOrDefault(false)
                val parsedDuration = duration.isBlank() || duration.trim().matches(Regex("^\\d{1,2}:\\d{2}$"))
                if (title.isBlank()) message = "Escribe el título de la pieza."
                else if (!parsedDate) message = "La fecha debe ser válida y usar AAAA-MM-DD."
                else if (!parsedDuration) message = "Usa una duración como 00:30."
                else {
                    val id = editingId ?: java.util.UUID.randomUUID().toString()
                    val record = JSONObject().put("id", id).put("project", project.trim()).put("title", title.trim())
                        .put("type", type).put("targetPlatform", platform.trim()).put("audience", audience.trim())
                        .put("format", format.trim()).put("duration", duration.trim()).put("publishDate", publishDate.trim())
                        .put("version", version.trim().ifBlank { "1" }).put("status", status)
                        .put("referenceLink", referenceLink.trim()).put("copyText", copyText.trim())
                        .put("notes", notes.trim()).put("updatedAt", System.currentTimeMillis())
                    val index = records.indexOfFirst { it.optString("id") == id }
                    if (index >= 0) records[index] = record else records.add(record)
                    persist(); message = if (editingId == null) "Pieza promocional guardada." else "Pieza promocional actualizada."
                    showEditor = false; clearForm()
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
    )
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionSubtitleLocalizationScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_subtitle_cues_v1"
    val statuses = listOf("Borrador", "En traducción", "En revisión", "Aprobado", "Entregado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("Todos") }
    var project by remember { mutableStateOf("") }
    var episode by remember { mutableStateOf("") }
    var scene by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("Español") }
    var speaker by remember { mutableStateOf("") }
    var startTime by remember { mutableStateOf("00:00:00,000") }
    var endTime by remember { mutableStateOf("00:00:03,000") }
    var subtitleText by remember { mutableStateOf("") }
    var translator by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; project = ""; episode = ""; scene = ""; language = "Español"
        speaker = ""; startTime = "00:00:00,000"; endTime = "00:00:03,000"
        subtitleText = ""; translator = ""; status = statuses.first(); notes = ""
    }
    fun parseTimestamp(value: String): Long? {
        val match = Regex("^(\\d{2}):(\\d{2}):(\\d{2}),(\\d{3})$").matchEntire(value.trim()) ?: return null
        val h = match.groupValues[1].toLong()
        val m = match.groupValues[2].toLong()
        val sec = match.groupValues[3].toLong()
        val ms = match.groupValues[4].toLong()
        if (m > 59 || sec > 59) return null
        return ((h * 3600 + m * 60 + sec) * 1000) + ms
    }
    val filtered = records.filter { item ->
        (statusFilter == "Todos" || item.optString("status") == statusFilter) &&
            (query.isBlank() || listOf("project", "episode", "scene", "language", "speaker", "subtitleText", "translator", "notes")
                .any { item.optString(it).contains(query.trim(), ignoreCase = true) })
    }.sortedWith(compareBy<JSONObject> { it.optString("project") }.thenBy { it.optString("episode") }.thenBy { it.optLong("startMs") })
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Subtítulos y localización", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text("Organiza líneas, idiomas, traducciones y tiempos para cada producción.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Líneas"); Text(records.size.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("En revisión"); Text(records.count { it.optString("status") == "En revisión" }.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
            Card(modifier = Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Aprobadas"); Text(records.count { it.optString("status") == "Aprobado" || it.optString("status") == "Entregado" }.toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
        }
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("Agregar subtítulo") }
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Buscar texto, idioma, proyecto o traductor") }, singleLine = true)
        var filterExpanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = filterExpanded, onExpandedChange = { filterExpanded = !filterExpanded }) {
            OutlinedTextField(statusFilter, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Filtrar por estado") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(filterExpanded) })
            ExposedDropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf("Todos") + statuses).forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { statusFilter = option; filterExpanded = false }) }
            }
        }
        if (filtered.isEmpty()) Text("No hay subtítulos registrados para este filtro.", color = Color.Gray)
        filtered.forEach { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("language").ifBlank { "Idioma sin indicar" }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("${item.optString("project").ifBlank { "Proyecto general" }} · Episodio ${item.optString("episode").ifBlank { "—" }} · Escena ${item.optString("scene").ifBlank { "—" }}", fontSize = 12.sp)
                    Text("${item.optString("startTime")} → ${item.optString("endTime")} · ${item.optString("speaker").ifBlank { "Sin personaje" }}", color = Purple, fontSize = 12.sp)
                    Text(item.optString("subtitleText"), fontSize = 14.sp)
                    Text("Traductor: ${item.optString("translator").ifBlank { "Sin asignar" }} · ${item.optString("status")}", fontSize = 12.sp)
                    if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = item.optString("id"); project = item.optString("project")
                            episode = item.optString("episode"); scene = item.optString("scene")
                            language = item.optString("language"); speaker = item.optString("speaker")
                            startTime = item.optString("startTime"); endTime = item.optString("endTime")
                            subtitleText = item.optString("subtitleText"); translator = item.optString("translator")
                            status = item.optString("status").ifBlank { statuses.first() }
                            notes = item.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(item); persist(); message = "Subtítulo eliminado." }) { Text("Eliminar", color = Color(0xFFB3261E)) }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = Purple)
        Text("Este módulo organiza texto y tiempos manualmente. No transcribe, traduce automáticamente, genera archivos SRT/VTT ni sincroniza con plataformas.", color = Color(0xFF8A4B00), fontSize = 11.sp)
    }
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false; clearForm() },
            title = { Text(if (editingId == null) "Nuevo subtítulo" else "Editar subtítulo") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(project, { project = it }, label = { Text("Proyecto") }, singleLine = true)
                    OutlinedTextField(episode, { episode = it }, label = { Text("Episodio") }, singleLine = true)
                    OutlinedTextField(scene, { scene = it }, label = { Text("Escena") }, singleLine = true)
                    OutlinedTextField(language, { language = it }, label = { Text("Idioma / variante *") }, singleLine = true)
                    OutlinedTextField(speaker, { speaker = it }, label = { Text("Personaje / hablante") }, singleLine = true)
                    OutlinedTextField(startTime, { startTime = it }, label = { Text("Entrada HH:MM:SS,mmm") }, singleLine = true)
                    OutlinedTextField(endTime, { endTime = it }, label = { Text("Salida HH:MM:SS,mmm") }, singleLine = true)
                    OutlinedTextField(subtitleText, { subtitleText = it }, label = { Text("Texto del subtítulo *") }, minLines = 3)
                    OutlinedTextField(translator, { translator = it }, label = { Text("Traductor / responsable") }, singleLine = true)
                    var statusExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = statusExpanded, onExpandedChange = { statusExpanded = !statusExpanded }) {
                        OutlinedTextField(status, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Estado") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(statusExpanded) })
                        ExposedDropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                            statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                        }
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notas de adaptación / revisión") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val startMs = parseTimestamp(startTime)
                    val endMs = parseTimestamp(endTime)
                    if (language.isBlank() || subtitleText.isBlank()) message = "Indica el idioma y el texto del subtítulo."
                    else if (startMs == null || endMs == null) message = "Usa tiempos válidos HH:MM:SS,mmm."
                    else if (endMs <= startMs) message = "La salida debe ser posterior a la entrada."
                    else {
                        val id = editingId ?: java.util.UUID.randomUUID().toString()
                        val record = JSONObject().put("id", id).put("project", project.trim())
                            .put("episode", episode.trim()).put("scene", scene.trim()).put("language", language.trim())
                            .put("speaker", speaker.trim()).put("startTime", startTime.trim()).put("endTime", endTime.trim())
                            .put("startMs", startMs).put("endMs", endMs).put("subtitleText", subtitleText.trim())
                            .put("translator", translator.trim()).put("status", status).put("notes", notes.trim())
                            .put("updatedAt", System.currentTimeMillis())
                        val index = records.indexOfFirst { it.optString("id") == id }
                        if (index >= 0) records[index] = record else records.add(record)
                        persist(); message = if (editingId == null) "Subtítulo guardado." else "Subtítulo actualizado."
                        showEditor = false; clearForm()
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
        )
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionIntellectualPropertyScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_intellectual_property_v1"
    val workTypes = listOf("Guion", "Música", "Letra", "Personaje", "Diseño", "Fotografía", "Video", "Marca / logotipo", "Obra audiovisual", "Otro")
    val ownershipTypes = listOf("Propio", "Coautoría", "Licenciado", "Cesión recibida", "Por determinar")
    val statuses = listOf("Borrador", "Por documentar", "En trámite", "Registrado", "Licencia vigente", "Requiere renovación", "En disputa", "Cerrado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("Todos") }
    var project by remember { mutableStateOf("") }
    var workTitle by remember { mutableStateOf("") }
    var workType by remember { mutableStateOf(workTypes.first()) }
    var authors by remember { mutableStateOf("") }
    var rightsHolder by remember { mutableStateOf("") }
    var ownershipType by remember { mutableStateOf(ownershipTypes.first()) }
    var territory by remember { mutableStateOf("México") }
    var registrationOffice by remember { mutableStateOf("") }
    var registrationNumber by remember { mutableStateOf("") }
    var registrationDate by remember { mutableStateOf("") }
    var licenseStart by remember { mutableStateOf("") }
    var licenseEnd by remember { mutableStateOf("") }
    var permissionNotes by remember { mutableStateOf("") }
    var evidenceLink by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; project = ""; workTitle = ""; workType = workTypes.first()
        authors = ""; rightsHolder = ""; ownershipType = ownershipTypes.first(); territory = "México"
        registrationOffice = ""; registrationNumber = ""; registrationDate = ""
        licenseStart = ""; licenseEnd = ""; permissionNotes = ""; evidenceLink = ""
        status = statuses.first(); notes = ""
    }
    val visible = records.filter { item ->
        val haystack = listOf("project", "workTitle", "workType", "authors", "rightsHolder", "territory", "registrationOffice", "registrationNumber")
            .joinToString(" ") { item.optString(it) }
        (statusFilter == "Todos" || item.optString("status") == statusFilter) &&
            (query.isBlank() || haystack.contains(query.trim(), ignoreCase = true))
    }.sortedBy { it.optString("workTitle") }
    val registered = records.count { it.optString("status") == "Registrado" }
    val inProcess = records.count { it.optString("status") == "En trámite" }
    val renewals = records.count { it.optString("status") == "Requiere renovación" }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Propiedad intelectual y derechos de autor", style = MaterialTheme.typography.headlineSmall)
        Text("Expedientes para organizar autores, titularidad, permisos, registros y evidencias de cada obra.", color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Obras" to records.size, "Registradas" to registered, "En trámite" to inProcess, "Renovar" to renewals).forEach { (label, count) ->
                Card(Modifier.weight(1f)) {
                    Column(Modifier.padding(8.dp)) {
                        Text(count.toString(), style = MaterialTheme.typography.titleLarge)
                        Text(label, fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Añadir obra o expediente") }
        OutlinedTextField(query, { query = it }, label = { Text("Buscar obra, autor, titular, proyecto o registro") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        var filterExpanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { filterExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $statusFilter") }
            DropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf("Todos") + statuses).forEach { option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = { statusFilter = option; filterExpanded = false })
                }
            }
        }
        if (visible.isEmpty()) Text(if (records.isEmpty()) "Aún no hay obras documentadas." else "No hay expedientes con esos filtros.", color = Color.Gray)
        visible.forEach { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("workTitle"), style = MaterialTheme.typography.titleMedium)
                    Text("${item.optString("project").ifBlank { "Proyecto general" }} · ${item.optString("workType")}", color = Color.Gray)
                    Text("Autoría: ${item.optString("authors").ifBlank { "Sin documentar" }}")
                    Text("Titular: ${item.optString("rightsHolder")} · ${item.optString("ownershipType")}")
                    Text("Territorio: ${item.optString("territory")} · Estado: ${item.optString("status")}")
                    if (item.optString("registrationNumber").isNotBlank()) Text("Registro: ${item.optString("registrationOffice")} · ${item.optString("registrationNumber")}")
                    if (item.optString("licenseStart").isNotBlank() || item.optString("licenseEnd").isNotBlank())
                        Text("Licencia: ${item.optString("licenseStart").ifBlank { "Sin inicio" }} – ${item.optString("licenseEnd").ifBlank { "Sin fin" }}")
                    if (item.optString("evidenceLink").isNotBlank()) Text("Evidencia: ${item.optString("evidenceLink")}", color = Purple, fontSize = 12.sp)
                    if (item.optString("notes").isNotBlank()) Text(item.optString("notes"), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = item.optString("id"); project = item.optString("project")
                            workTitle = item.optString("workTitle"); workType = item.optString("workType", workTypes.first())
                            authors = item.optString("authors"); rightsHolder = item.optString("rightsHolder")
                            ownershipType = item.optString("ownershipType", ownershipTypes.first()); territory = item.optString("territory")
                            registrationOffice = item.optString("registrationOffice"); registrationNumber = item.optString("registrationNumber")
                            registrationDate = item.optString("registrationDate"); licenseStart = item.optString("licenseStart")
                            licenseEnd = item.optString("licenseEnd"); permissionNotes = item.optString("permissionNotes")
                            evidenceLink = item.optString("evidenceLink"); status = item.optString("status", statuses.first())
                            notes = item.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(item); persist(); message = "Expediente eliminado." }) {
                            Text("Eliminar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        Text("Este centro solo organiza información y evidencias que tú aportas. No registra obras, certifica titularidad, verifica contratos ni sustituye asesoría legal.", color = Color(0xFF8A4B00), fontSize = 11.sp)
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false; clearForm() },
        title = { Text(if (editingId == null) "Nuevo expediente de derechos" else "Editar expediente") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(project, { project = it }, label = { Text("Proyecto / producción") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(workTitle, { workTitle = it }, label = { Text("Título de la obra *") }, modifier = Modifier.fillMaxWidth())
                var typeExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { typeExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Tipo: $workType") }
                    DropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                        workTypes.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { workType = option; typeExpanded = false }) }
                    }
                }
                OutlinedTextField(authors, { authors = it }, label = { Text("Autor(es) / colaboradores") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(rightsHolder, { rightsHolder = it }, label = { Text("Titular de derechos *") }, modifier = Modifier.fillMaxWidth())
                var ownershipExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { ownershipExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Titularidad: $ownershipType") }
                    DropdownMenu(expanded = ownershipExpanded, onDismissRequest = { ownershipExpanded = false }) {
                        ownershipTypes.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { ownershipType = option; ownershipExpanded = false }) }
                    }
                }
                OutlinedTextField(territory, { territory = it }, label = { Text("País / territorio") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(registrationOffice, { registrationOffice = it }, label = { Text("Oficina / entidad de registro") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(registrationNumber, { registrationNumber = it }, label = { Text("Número / folio de registro") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(registrationDate, { registrationDate = it }, label = { Text("Fecha de registro (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(licenseStart, { licenseStart = it }, label = { Text("Inicio de licencia (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(licenseEnd, { licenseEnd = it }, label = { Text("Fin de licencia (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(permissionNotes, { permissionNotes = it }, label = { Text("Permisos, consentimientos y cesiones") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                OutlinedTextField(evidenceLink, { evidenceLink = it }, label = { Text("Enlace a evidencia / documento") }, modifier = Modifier.fillMaxWidth())
                var statusExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { statusExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                    DropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                        statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                    }
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notas adicionales") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                fun validDate(value: String): Boolean =
                    value.isBlank() || runCatching { java.time.LocalDate.parse(value.trim()); true }.getOrDefault(false)
                val ordered = licenseStart.isBlank() || licenseEnd.isBlank() ||
                    runCatching { !java.time.LocalDate.parse(licenseEnd.trim()).isBefore(java.time.LocalDate.parse(licenseStart.trim())) }.getOrDefault(false)
                if (workTitle.isBlank() || rightsHolder.isBlank()) message = "Indica el título de la obra y el titular de derechos."
                else if (!validDate(registrationDate) || !validDate(licenseStart) || !validDate(licenseEnd) || !ordered)
                    message = "Revisa las fechas: usa AAAA-MM-DD y el fin de licencia no puede ser anterior al inicio."
                else {
                    val id = editingId ?: java.util.UUID.randomUUID().toString()
                    val record = JSONObject().put("id", id).put("project", project.trim())
                        .put("workTitle", workTitle.trim()).put("workType", workType).put("authors", authors.trim())
                        .put("rightsHolder", rightsHolder.trim()).put("ownershipType", ownershipType).put("territory", territory.trim())
                        .put("registrationOffice", registrationOffice.trim()).put("registrationNumber", registrationNumber.trim())
                        .put("registrationDate", registrationDate.trim()).put("licenseStart", licenseStart.trim())
                        .put("licenseEnd", licenseEnd.trim()).put("permissionNotes", permissionNotes.trim())
                        .put("evidenceLink", evidenceLink.trim()).put("status", status).put("notes", notes.trim())
                        .put("updatedAt", System.currentTimeMillis())
                    val index = records.indexOfFirst { it.optString("id") == id }
                    if (index >= 0) records[index] = record else records.add(record)
                    persist(); message = if (editingId == null) "Expediente guardado." else "Expediente actualizado."
                    showEditor = false; clearForm()
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
    )
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionBrandCharacterProtectionScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val storageKey = "production_brand_character_protection_v1"
    val assetTypes = listOf("Marca / nombre comercial", "Logotipo", "Personaje", "Diseño / apariencia", "Lema / frase", "Mascota", "Universo / franquicia", "Otro")
    val useTypes = listOf("Creación propia", "Licencia de tercero", "Cesión recibida", "Uso autorizado", "Por verificar")
    val statuses = listOf("Idea", "Por documentar", "Búsqueda pendiente", "En trámite", "Registrado", "Licencia vigente", "Requiere renovación", "Uso restringido", "En disputa", "Cerrado")
    val records = remember {
        mutableStateListOf<JSONObject>().apply {
            runCatching {
                val saved = JSONArray(prefs.getString(storageKey, "[]") ?: "[]")
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { add(JSONObject(it.toString())) }
            }
        }
    }
    var editingId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("Todos") }
    var project by remember { mutableStateOf("") }
    var assetName by remember { mutableStateOf("") }
    var assetType by remember { mutableStateOf(assetTypes.first()) }
    var description by remember { mutableStateOf("") }
    var creator by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf("") }
    var useType by remember { mutableStateOf(useTypes.first()) }
    var territory by remember { mutableStateOf("México") }
    var registrationOffice by remember { mutableStateOf("") }
    var registrationNumber by remember { mutableStateOf("") }
    var filingDate by remember { mutableStateOf("") }
    var renewalDate by remember { mutableStateOf("") }
    var authorizationDetails by remember { mutableStateOf("") }
    var evidenceLink by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(statuses.first()) }
    var notes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    fun persist() {
        val array = JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(storageKey, array.toString()).apply()
    }
    fun clearForm() {
        editingId = null; project = ""; assetName = ""; assetType = assetTypes.first()
        description = ""; creator = ""; owner = ""; useType = useTypes.first()
        territory = "México"; registrationOffice = ""; registrationNumber = ""
        filingDate = ""; renewalDate = ""; authorizationDetails = ""; evidenceLink = ""
        status = statuses.first(); notes = ""
    }
    val visible = records.filter { item ->
        val haystack = listOf("project", "assetName", "assetType", "description", "creator", "owner", "territory", "registrationNumber")
            .joinToString(" ") { item.optString(it) }
        (statusFilter == "Todos" || item.optString("status") == statusFilter) &&
            (query.isBlank() || haystack.contains(query.trim(), ignoreCase = true))
    }.sortedBy { it.optString("assetName") }
    val registered = records.count { it.optString("status") == "Registrado" }
    val pending = records.count { it.optString("status") in listOf("Por documentar", "Búsqueda pendiente", "En trámite") }
    val restricted = records.count { it.optString("status") in listOf("Uso restringido", "En disputa") }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Protección de marcas y personajes", style = MaterialTheme.typography.headlineSmall)
        Text("Inventario de identidades creativas, nombres, logotipos, personajes y autorizaciones de uso.", color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Activos" to records.size, "Registrados" to registered, "Pendientes" to pending, "Atención" to restricted).forEach { (label, count) ->
                Card(Modifier.weight(1f)) {
                    Column(Modifier.padding(8.dp)) {
                        Text(count.toString(), style = MaterialTheme.typography.titleLarge)
                        Text(label, fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }
        Button(onClick = { clearForm(); showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ Registrar marca o personaje") }
        OutlinedTextField(query, { query = it }, label = { Text("Buscar nombre, tipo, creador, titular o proyecto") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        var filterExpanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { filterExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $statusFilter") }
            DropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf("Todos") + statuses).forEach { option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = { statusFilter = option; filterExpanded = false })
                }
            }
        }
        if (visible.isEmpty()) Text(if (records.isEmpty()) "Aún no hay marcas ni personajes registrados." else "No hay activos con esos filtros.", color = Color.Gray)
        visible.forEach { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.optString("assetName"), style = MaterialTheme.typography.titleMedium)
                    Text("${item.optString("assetType")} · ${item.optString("project").ifBlank { "Proyecto general" }}", color = Color.Gray)
                    if (item.optString("description").isNotBlank()) Text(item.optString("description"))
                    Text("Creador: ${item.optString("creator").ifBlank { "Sin indicar" }} · Titular: ${item.optString("owner").ifBlank { "Sin indicar" }}")
                    Text("Uso: ${item.optString("useType")} · Territorio: ${item.optString("territory")}")
                    Text("Estado: ${item.optString("status")}")
                    if (item.optString("registrationNumber").isNotBlank()) Text("Registro: ${item.optString("registrationOffice")} · ${item.optString("registrationNumber")}")
                    if (item.optString("renewalDate").isNotBlank()) Text("Fecha de renovación / revisión: ${item.optString("renewalDate")}")
                    if (item.optString("authorizationDetails").isNotBlank()) Text("Autorizaciones: ${item.optString("authorizationDetails")}")
                    if (item.optString("evidenceLink").isNotBlank()) Text("Evidencia: ${item.optString("evidenceLink")}", color = Purple, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editingId = item.optString("id"); project = item.optString("project")
                            assetName = item.optString("assetName"); assetType = item.optString("assetType", assetTypes.first())
                            description = item.optString("description"); creator = item.optString("creator")
                            owner = item.optString("owner"); useType = item.optString("useType", useTypes.first())
                            territory = item.optString("territory"); registrationOffice = item.optString("registrationOffice")
                            registrationNumber = item.optString("registrationNumber"); filingDate = item.optString("filingDate")
                            renewalDate = item.optString("renewalDate"); authorizationDetails = item.optString("authorizationDetails")
                            evidenceLink = item.optString("evidenceLink"); status = item.optString("status", statuses.first())
                            notes = item.optString("notes"); showEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = { records.remove(item); persist(); message = "Activo eliminado." }) {
                            Text("Eliminar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        Text("Registro interno de seguimiento: no realiza búsquedas de antecedentes, solicitudes oficiales, renovaciones automáticas ni certifica disponibilidad o titularidad legal de marcas.", color = Color(0xFF8A4B00), fontSize = 11.sp)
    }
    if (showEditor) AlertDialog(
        onDismissRequest = { showEditor = false; clearForm() },
        title = { Text(if (editingId == null) "Nuevo activo creativo" else "Editar activo creativo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(project, { project = it }, label = { Text("Proyecto / franquicia") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(assetName, { assetName = it }, label = { Text("Nombre o denominación *") }, modifier = Modifier.fillMaxWidth())
                var typeExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { typeExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Tipo: $assetType") }
                    DropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                        assetTypes.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { assetType = option; typeExpanded = false }) }
                    }
                }
                OutlinedTextField(description, { description = it }, label = { Text("Descripción / rasgos distintivos") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                OutlinedTextField(creator, { creator = it }, label = { Text("Creador / diseñador") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(owner, { owner = it }, label = { Text("Titular / responsable") }, modifier = Modifier.fillMaxWidth())
                var useExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { useExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Origen / permiso: $useType") }
                    DropdownMenu(expanded = useExpanded, onDismissRequest = { useExpanded = false }) {
                        useTypes.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { useType = option; useExpanded = false }) }
                    }
                }
                OutlinedTextField(territory, { territory = it }, label = { Text("País / territorio") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(registrationOffice, { registrationOffice = it }, label = { Text("Oficina / entidad de registro") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(registrationNumber, { registrationNumber = it }, label = { Text("Número / folio") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(filingDate, { filingDate = it }, label = { Text("Fecha de solicitud (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(renewalDate, { renewalDate = it }, label = { Text("Fecha de renovación / revisión (AAAA-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(authorizationDetails, { authorizationDetails = it }, label = { Text("Permisos, licencias y límites de uso") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                OutlinedTextField(evidenceLink, { evidenceLink = it }, label = { Text("Enlace a evidencia / documento") }, modifier = Modifier.fillMaxWidth())
                var statusExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { statusExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Estado: $status") }
                    DropdownMenu(expanded = statusExpanded, onDismissRequest = { statusExpanded = false }) {
                        statuses.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { status = option; statusExpanded = false }) }
                    }
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notas / incidencias") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                fun validDate(value: String): Boolean =
                    value.isBlank() || runCatching { java.time.LocalDate.parse(value.trim()); true }.getOrDefault(false)
                if (assetName.isBlank()) message = "Indica el nombre o denominación del activo."
                else if (!validDate(filingDate) || !validDate(renewalDate))
                    message = "Las fechas deben usar el formato AAAA-MM-DD."
                else {
                    val id = editingId ?: java.util.UUID.randomUUID().toString()
                    val record = JSONObject().put("id", id).put("project", project.trim())
                        .put("assetName", assetName.trim()).put("assetType", assetType).put("description", description.trim())
                        .put("creator", creator.trim()).put("owner", owner.trim()).put("useType", useType)
                        .put("territory", territory.trim()).put("registrationOffice", registrationOffice.trim())
                        .put("registrationNumber", registrationNumber.trim()).put("filingDate", filingDate.trim())
                        .put("renewalDate", renewalDate.trim()).put("authorizationDetails", authorizationDetails.trim())
                        .put("evidenceLink", evidenceLink.trim()).put("status", status).put("notes", notes.trim())
                        .put("updatedAt", System.currentTimeMillis())
                    val index = records.indexOfFirst { it.optString("id") == id }
                    if (index >= 0) records[index] = record else records.add(record)
                    persist(); message = if (editingId == null) "Activo guardado." else "Activo actualizado."
                    showEditor = false; clearForm()
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = { showEditor = false; clearForm() }) { Text("Cancelar") } }
    )
}
