package com.creadoria360.app

import android.content.Context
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

private data class CharacterProfile(
    val name: String, val role: String, val appearance: String,
    val personality: String, val voice: String, val background: String,
    val imagePrompt: String
)
private const val CHARACTERS_KEY = "character_profiles_v1"
private fun readCharacterProfiles(context: Context): List<CharacterProfile> {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(CHARACTERS_KEY, "[]") ?: "[]"
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(CharacterProfile(item.optString("name"), item.optString("role"), item.optString("appearance"),
                    item.optString("personality"), item.optString("voice"), item.optString("background"), item.optString("imagePrompt")))
            }
        }
    }.getOrDefault(emptyList())
}
private fun writeCharacterProfiles(context: Context, profiles: List<CharacterProfile>) {
    val array = JSONArray()
    profiles.forEach { profile -> array.put(JSONObject().apply {
        put("name", profile.name); put("role", profile.role); put("appearance", profile.appearance)
        put("personality", profile.personality); put("voice", profile.voice)
        put("background", profile.background); put("imagePrompt", profile.imagePrompt)
    }) }
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(CHARACTERS_KEY, array.toString()).apply()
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

private fun writeProjects(context: Context, projects: List<CreatorProject>) {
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
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putString(PROJECTS_KEY, array.toString()).apply()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                    listOf("Crear", "Gerencia IA", "Cine IA", "Personajes", "Video IA", "Radar", "Publicar", "Equipo IA", "Ajustes").forEach { item ->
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
                        val voiceSetting = if (voice) "Español mexicano (pendiente de sintetizar)" else "Sin voz"
                        script = listOf(
                            "TÍTULO: $projectName",
                            "IDEA: $prompt",
                            "PERSONAJES: Mario La Mireya, Mamá Luchó y el Tijuanado",
                            "ESTILO VISUAL: $style",
                            "DURACIÓN OBJETIVO: $duration",
                            "VOZ: $voiceSetting",
                            "",
                            "ESCENA 1 — PRESENTACIÓN",
                            "Los tres traileros recorren una carretera de México. Se presenta el viaje y su amistad.",
                            "",
                            "ESCENA 2 — COMEDIA",
                            "Mario La Mireya y Mamá Luchó discuten por quién eligió la ruta. El Tijuanado hace un comentario que los hace reír.",
                            "",
                            "ESCENA 3 — PROBLEMA",
                            "Ven una señal de advertencia y deben detenerse para revisar qué sucede más adelante.",
                            "",
                            "ESCENA 4 — FINAL",
                            "Los tres resuelven el problema trabajando en equipo. Cierran con una broma y anuncian la próxima aventura.",
                            "",
                            "DIÁLOGOS:",
                            "Mario La Mireya: ¡Yo les dije que esta carretera tenía sorpresas!",
                            "Mamá Luchó: ¡Pues la próxima vez yo voy manejando!",
                            "El Tijuanado: ¡Primero lleguemos, que todavía falta mucho camino!"
                        ).joinToString("\n")
                        status = "Guion preparado. Guarda el proyecto para conservar una copia en Mis proyectos."
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)
                ) { Text("✨ Preparar guion y escenas", fontSize = 16.sp) }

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
                            Text("Los proyectos se guardan localmente. Esta versión todavía no genera clips, voces reales ni archivos MP4.", color = Color(0xFF8A4B00), fontSize = 12.sp)
                        }
                    }
                }
                Text("Versión 1.7.0· Creador IA 360 · Módulos en desarrollo", color = Color.Gray, fontSize = 11.sp)
                } else {
                    when (selectedSection) {
                        "Gerencia IA" -> ProductionManagerScreen(context)
                        "Cine IA" -> CineStudioScreen()
                        "Personajes" -> CharacterStudioScreen(context)
                        "Video IA" -> VideoStudioScreen(context)
                        "Radar" -> RadarScreen()
                        "Publicar" -> PublishScreen(context)
                        "Equipo IA" -> AiTeamScreen(context)
                        "Ajustes" -> SettingsScreen(context)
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
    var result by remember { mutableStateOf(prefs.getString("cine_outline", "") ?: "") }
    var ideas by remember { mutableStateOf(prefs.getString("cine_ideas", "") ?: "") }
    val backendUrl = prefs.getString("gemini_backend_url", "") ?: ""
    val backendToken = prefs.getString("gemini_backend_token", "") ?: ""
    var generatingWithAi by remember { mutableStateOf(false) }
    var aiStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun persist() {
        prefs.edit().putString("cine_title", title).putString("cine_format", format)
            .putString("cine_genre", genre).putString("cine_episodes", episodes)
            .putString("cine_premise", premise).putString("cine_characters", characters)
            .putString("cine_outline", result).putString("cine_ideas", ideas).apply()
    }
    ModuleHeader("🎬 Cine IA Studio", "Crea películas, miniseries y universos de historias. Conserva personajes y continuidad entre episodios.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Desarrollo con Gemini", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Genera una propuesta narrativa completa usando el backend configurado en Equipo IA. No publica ni contrata servicios.", fontSize = 12.sp, color = Color.Gray)
            Button(
                enabled = !generatingWithAi && backendUrl.startsWith("https://"),
                onClick = {
                    generatingWithAi = true
                    aiStatus = "Gemini está desarrollando la producción…"
                    scope.launch {
                        try {
                            val brief = buildString {
                                append("Desarrolla esta producción audiovisual con detalle profesional. ")
                                append("Entrega título, logline, sinopsis, tono, personajes con objetivos y conflictos, ")
                                append("arco narrativo y una estructura detallada por episodios o actos. ")
                                append("Incluye escenas clave, diálogos de muestra y un gancho final. ")
                                append("Mantén exactamente los nombres y rasgos indicados; no inventes que se generaron videos, voces o imágenes.\n\n")
                                append("TÍTULO: $title\nFORMATO: $format\nGÉNERO: $genre\nEXTENSIÓN: $episodes\n")
                                append("SINOPSIS/IDEA: $premise\nPERSONAJES Y CONTINUIDAD: $characters")
                            }
                            val generated = AiOrchestrator.execute(
                                AiEngine.GEMINI,
                                backendUrl,
                                AiTask.SERIES,
                                brief,
                                accessToken = backendToken
                            )
                            result = generated.result.text
                            aiStatus = "Desarrollo generado con ${generated.result.engine.label}."
                            persist()
                        } catch (error: Exception) {
                            aiStatus = error.message ?: "No se pudo generar la producción con Gemini."
                        } finally {
                            generatingWithAi = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (generatingWithAi) "Desarrollando producción…" else "✨ Desarrollar producción con Gemini") }
            if (!backendUrl.startsWith("https://")) {
                Text("Primero configura la dirección HTTPS y el token del backend en Equipo IA.", color = Color(0xFF8A4B00), fontSize = 12.sp)
            }
            if (aiStatus.isNotBlank()) {
                Text(aiStatus, color = if (aiStatus.startsWith("Desarrollo generado")) Purple else Color(0xFF8A4B00), fontSize = 12.sp)
            }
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
            Button(onClick = {
                val structure = if (format == "Miniserie") {
                    val count = episodes.substringBefore(' ').toIntOrNull() ?: 6
                    (1..count).joinToString("\n\n") { n -> "EPISODIO $n — [Título del episodio $n]\nObjetivo: desarrollar un paso de la historia y mantener la continuidad.\nConflicto: un problema nuevo pone a prueba a los personajes.\nCierre: una resolución o gancho conecta con el siguiente episodio." }
                } else {
                    "ACTO I — PRESENTACIÓN\nPresenta protagonistas, mundo, objetivo y detonante.\n\nACTO II — CONFLICTO\nEscala los obstáculos, revela información y lleva a los personajes a una decisión difícil.\n\nACTO III — RESOLUCIÓN\nClímax, consecuencias y cierre emocional."
                }
                result = "TÍTULO: $title\nFORMATO: $format\nGÉNERO: $genre\nSINOPSIS: $premise\nPERSONAJES: $characters\n\nESTRUCTURA DE PRODUCCIÓN\n$structure\n\nNOTA: Este es un esquema inicial editable; la generación audiovisual con IA requiere conectar proveedores de video, imagen y voz."
                persist()
            }, modifier = Modifier.fillMaxWidth()) { Text("✨ Crear estructura de producción") }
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
    if (ideas.isNotBlank()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("Laboratorio de ideas", fontWeight = FontWeight.Bold)
                Text(ideas, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
    Text("Las herramientas de generación de películas y episodios completos se habilitarán al conectar servicios compatibles. Los proyectos y borradores de este módulo se guardan localmente.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}


@Composable
private fun CharacterStudioScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val backendUrl = prefs.getString("gemini_backend_url", "") ?: ""
    val backendToken = prefs.getString("gemini_backend_token", "") ?: ""
    val profiles = remember { mutableStateListOf<CharacterProfile>().apply { addAll(readCharacterProfiles(context)) } }
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("Protagonista") }
    var appearance by remember { mutableStateOf("") }
    var personality by remember { mutableStateOf("") }
    var voice by remember { mutableStateOf("Español mexicano; tono natural y distintivo") }
    var background by remember { mutableStateOf("") }
    var imagePrompt by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Crea fichas de personajes y conserva su continuidad entre producciones.") }
    val scope = rememberCoroutineScope()
    ModuleHeader("🎭 Taller de personajes IA", "Diseña personajes originales, personalidad, apariencia, voz y pasado. Guarda sus fichas para reutilizarlas.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Ficha del personaje", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre del personaje") }, singleLine = true)
            OutlinedTextField(role, { role = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Papel en la historia") }, singleLine = true)
            OutlinedTextField(appearance, { appearance = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Apariencia física y vestuario") })
            OutlinedTextField(personality, { personality = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Personalidad, virtudes y defectos") })
            OutlinedTextField(voice, { voice = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Estilo de voz y forma de hablar") })
            OutlinedTextField(background, { background = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Historia, motivaciones y relaciones") })
            Button(enabled = !generating && name.isNotBlank() && backendUrl.startsWith("https://"), onClick = {
                generating = true
                status = "Gemini está diseñando el personaje…"
                scope.launch {
                    try {
                        val brief = """
                            Diseña una ficha profesional de personaje audiovisual en español mexicano.
                            Conserva el nombre exacto. Amplía apariencia, vestuario, personalidad, defectos,
                            motivaciones, pasado, relaciones, evolución y voz. Añade una sección titulada
                            PROMPT VISUAL para crear una imagen consistente del personaje: cuerpo completo,
                            rasgos, ropa, iluminación, estilo visual y fondo neutro. Evita contradicciones.
                            No afirmes que ya se generó una imagen.
                            Nombre: $name
                            Papel: $role
                            Apariencia inicial: $appearance
                            Personalidad inicial: $personality
                            Voz: $voice
                            Historia: $background
                        """.trimIndent()
                        val generated = AiOrchestrator.execute(AiEngine.GEMINI, backendUrl, AiTask.CHARACTER, brief, accessToken = backendToken).result.text
                        personality = generated
                        imagePrompt = generated.substringAfter("PROMPT VISUAL", "").trim().ifBlank {
                            "Retrato de cuerpo completo de $name. $appearance. Vestuario y rasgos consistentes. Fondo neutro."
                        }
                        status = "Ficha ampliada por Gemini. Revísala y guárdala."
                    } catch (error: Exception) {
                        status = error.message ?: "No se pudo crear el personaje con Gemini."
                    } finally { generating = false }
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (generating) "Diseñando personaje…" else "✨ Crear personaje con Gemini")
            }
            if (!backendUrl.startsWith("https://")) Text("Configura primero el backend HTTPS en Equipo IA para utilizar Gemini.", color = Color(0xFF8A4B00), fontSize = 12.sp)
            OutlinedButton(enabled = name.isNotBlank(), onClick = {
                val profile = CharacterProfile(name.trim(), role.trim(), appearance.trim(), personality.trim(), voice.trim(), background.trim(), imagePrompt)
                val index = profiles.indexOfFirst { it.name.equals(profile.name, ignoreCase = true) }
                if (index >= 0) profiles[index] = profile else profiles.add(profile)
                writeCharacterProfiles(context, profiles)
                status = "Personaje '" + profile.name + "' guardado en este dispositivo."
            }, modifier = Modifier.fillMaxWidth()) { Text("💾 Guardar ficha del personaje") }
            if (imagePrompt.isNotBlank()) {
                Text("Prompt visual preparado", fontWeight = FontWeight.SemiBold)
                Text(imagePrompt, fontSize = 12.sp)
            }
            Text(status, color = Purple, fontSize = 12.sp)
        }
    }
    if (profiles.isNotEmpty()) Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Personajes guardados (" + profiles.size + ")", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            profiles.forEach { profile ->
                Divider(color = Color(0xFFE7E2F0))
                Text(profile.name, fontWeight = FontWeight.SemiBold)
                Text(profile.role, color = Purple, fontSize = 12.sp)
                Text(profile.personality.take(240), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        name = profile.name; role = profile.role; appearance = profile.appearance
                        personality = profile.personality; voice = profile.voice
                        background = profile.background; imagePrompt = profile.imagePrompt
                        status = "Ficha de " + profile.name + " cargada para editar."
                    }) { Text("Editar") }
                    TextButton(onClick = {
                        profiles.remove(profile); writeCharacterProfiles(context, profiles)
                        status = "Personaje eliminado de la biblioteca local."
                    }) { Text("Eliminar") }
                }
            }
        }
    }
    Text("Las fichas y prompts visuales se guardan. Generar imágenes requiere conectar un proveedor de imágenes; todavía no produce archivos de imagen.", color = Color(0xFF8A4B00), fontSize = 12.sp)
}

@Composable
private fun VideoStudioScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var idea by remember { mutableStateOf(prefs.getString("video_idea", "") ?: "") }
    var style by remember { mutableStateOf(prefs.getString("video_style", "Cine realista") ?: "Cine realista") }
    var duration by remember { mutableStateOf(prefs.getString("video_duration", "5 segundos") ?: "5 segundos") }
    var format by remember { mutableStateOf(prefs.getString("video_format", "Vertical 9:16") ?: "Vertical 9:16") }
    var prompt by remember { mutableStateOf(prefs.getString("video_prompt", "") ?: "") }
    val backendUrl = prefs.getString("gemini_backend_url", "") ?: ""
    val backendToken = prefs.getString("gemini_backend_token", "") ?: ""
    var generating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Prepara instrucciones de producción para un generador de video compatible.") }
    val scope = rememberCoroutineScope()
    ModuleHeader("🎞️ Estudio de video IA", "Prepara clips con dirección visual, movimientos de cámara, continuidad y formato para redes o cine.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            OutlinedTextField(idea, { idea = it; prefs.edit().putString("video_idea", it).apply() }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Describe el video o la escena") })
            Text("Estilo visual", fontWeight = FontWeight.SemiBold)
            listOf("Cine realista", "Animación 3D", "Dibujos animados", "Documental", "Acción cinematográfica").forEach { option ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(option)
                    RadioButton(selected = style == option, onClick = { style = option; prefs.edit().putString("video_style", option).apply() })
                }
            }
            Text("Duración del clip")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("5 segundos", "10 segundos", "15 segundos").forEach { option ->
                    FilterChip(selected = duration == option, onClick = { duration = option; prefs.edit().putString("video_duration", option).apply() }, label = { Text(option) })
                }
            }
            Text("Formato")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Vertical 9:16", "Horizontal 16:9", "Cuadrado 1:1").forEach { option ->
                    FilterChip(selected = format == option, onClick = { format = option; prefs.edit().putString("video_format", option).apply() }, label = { Text(option) })
                }
            }
            Button(enabled = !generating && idea.isNotBlank() && backendUrl.startsWith("https://"), onClick = {
                generating = true
                status = "Gemini está preparando el prompt de producción…"
                scope.launch {
                    try {
                        val request = """
                            Actúa como directora de fotografía y especialista en prompts de video IA.
                            Convierte la idea en un prompt técnico listo para un proveedor de generación de video.
                            Incluye sujeto, acción, entorno, cámara, lente, iluminación, movimiento, composición,
                            continuidad, audio sugerido y negativos. Devuelve también una lista breve de tomas.
                            No afirmes que el video fue generado.
                            Idea: $idea
                            Estilo: $style
                            Duración: $duration
                            Formato: $format
                        """.trimIndent()
                        prompt = AiOrchestrator.execute(AiEngine.GEMINI, backendUrl, AiTask.SCRIPT, request, accessToken = backendToken).result.text
                        prefs.edit().putString("video_prompt", prompt).apply()
                        status = "Prompt de video preparado por Gemini. Aún falta conectar un motor de video."
                    } catch (error: Exception) {
                        status = error.message ?: "No se pudo preparar el prompt."
                    } finally { generating = false }
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (generating) "Preparando…" else "✨ Preparar video con Gemini")
            }
            if (prompt.isNotBlank()) {
                Text("Guion técnico y prompt", fontWeight = FontWeight.Bold)
                Text(prompt, fontSize = 12.sp, lineHeight = 18.sp)
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, prompt) }
                    context.startActivity(Intent.createChooser(send, "Compartir prompt de video"))
                }, modifier = Modifier.fillMaxWidth()) { Text("Compartir prompt") }
            }
            Text(status, color = Purple, fontSize = 12.sp)
        }
    }
    Text("Este módulo prepara prompts y tomas con IA, pero todavía no renderiza ni exporta MP4. La generación real requiere un proveedor de video con API y puede tener costo por segundo; no se activará ningún cobro sin autorización.", color = Color(0xFF8A4B00), fontSize = 12.sp)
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

@Composable
private fun PublishScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var autoPublish by remember { mutableStateOf(prefs.getBoolean("auto_publish", false)) }
    var requireApproval by remember { mutableStateOf(prefs.getBoolean("require_approval", true)) }
    val networks = listOf("YouTube", "Facebook", "Instagram", "TikTok", "X")
    val enabled = remember { mutableStateMapOf<String, Boolean>().apply { networks.forEach { put(it, prefs.getBoolean("network_$it", false)) } } }
    ModuleHeader("🚀 Centro de publicaciones", "Conecta tus cuentas mediante los permisos oficiales de cada plataforma. La publicación automática se habilitará red por red cuando la integración esté lista.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) { Text("Publicación automática", fontWeight = FontWeight.SemiBold); Text("Guardar tu preferencia", fontSize = 12.sp, color = Color.Gray) }
                Switch(checked = autoPublish, onCheckedChange = { autoPublish = it; prefs.edit().putBoolean("auto_publish", it).apply() })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) { Text("Solicitar autorización", fontWeight = FontWeight.SemiBold); Text("Recomendado para evitar publicaciones no deseadas", fontSize = 12.sp, color = Color.Gray) }
                Switch(checked = requireApproval, onCheckedChange = { requireApproval = it; prefs.edit().putBoolean("require_approval", it).apply() })
            }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Redes que quieres utilizar", fontWeight = FontWeight.Bold)
            networks.forEach { network ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(network)
                    Switch(checked = enabled[network] == true, onCheckedChange = { value -> enabled[network] = value; prefs.edit().putBoolean("network_$network", value).apply() })
                }
            }
            Text("Estas opciones guardan tus preferencias; todavía no conectan cuentas ni publican contenido.", color = Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiTeamScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var backendUrl by remember { mutableStateOf(prefs.getString("gemini_backend_url", "") ?: "") }
    var backendToken by remember { mutableStateOf(prefs.getString("gemini_backend_token", "") ?: "") }
    var engineName by remember { mutableStateOf(prefs.getString("ai_engine", "AUTO") ?: "AUTO") }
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
            Text("Automático: intenta Gemini y después OpenAI; si ambos fallan, usa ayuda local. Cada API requiere su secreto y puede generar costos. Local: sin Internet.", fontSize = 12.sp, color = Color.Gray)
            Text("Dirección HTTPS del backend IA", fontWeight = FontWeight.SemiBold)
            OutlinedTextField(value = backendUrl, onValueChange = {
                backendUrl = it
                prefs.edit().putString("gemini_backend_url", it).apply()
            }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("https://tu-servidor.example.com") },
                supportingText = { Text("No pegues aquí claves API. Las claves de Gemini y OpenAI permanecen en el servidor.") })
            OutlinedTextField(value = backendToken, onValueChange = {
                backendToken = it.trim()
                prefs.edit().putString("gemini_backend_token", backendToken).apply()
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
                        val contextText = if (useMemory) history.takeLast(4).joinToString("\n\n") { turn ->
                            "USUARIO (${turn.task}): ${turn.question.take(500)}\nASISTENTE (${turn.engine}): ${turn.answer.take(900)}"
                        } else ""
                        val orchestrated = AiOrchestrator.execute(engine, backendUrl, task, request, contextText, backendToken)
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
            Text("• ChatGPT/OpenAI: ruta /api/openai disponible al configurar OPENAI_API_KEY como secreto del Worker. El uso de API puede tener costo.", fontSize = 13.sp)
            Text("• Automático intenta Gemini, luego OpenAI y finalmente ayuda local básica.", fontSize = 13.sp)
            Text("No se activan servicios de pago ni se publican contenidos automáticamente.", color = Color(0xFF8A4B00), fontSize = 12.sp)
        }
    }
}

@Composable
private fun SettingsScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var notifications by remember { mutableStateOf(prefs.getBoolean("notifications", true)) }
    var backups by remember { mutableStateOf(prefs.getBoolean("local_backups", true)) }
    var diagnostics by remember { mutableStateOf(prefs.getBoolean("diagnostics", true)) }
    ModuleHeader("⚙️ Ajustes y mantenimiento", "Controla las preferencias locales y revisa el estado de los módulos.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingSwitch("Notificaciones de fallas", notifications) { notifications = it; prefs.edit().putBoolean("notifications", it).apply() }
            SettingSwitch("Respaldo local de borradores", backups) { backups = it; prefs.edit().putBoolean("local_backups", it).apply() }
            SettingSwitch("Diagnóstico al abrir la app", diagnostics) { diagnostics = it; prefs.edit().putBoolean("diagnostics", it).apply() }
        }
    }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Estado del proyecto", fontWeight = FontWeight.Bold)
            Text("✓ Proyectos y borradores locales", fontSize = 13.sp)
            Text("✓ Preferencias guardadas en el dispositivo", fontSize = 13.sp)
            Text("Pendiente: radar en vivo, API de IA, publicación oficial y diagnóstico avanzado", fontSize = 12.sp, color = Color(0xFF8A4B00))
            Text("La aplicación no puede actualizarse a sí misma silenciosamente. Las nuevas versiones se revisarán y se instalarán con tu autorización.", fontSize = 12.sp, color = Color.Gray)
        }
    }
}

@Composable
private fun SettingSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductionManagerScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var title by remember { mutableStateOf(prefs.getString("manager_title", "Mi nueva producción") ?: "Mi nueva producción") }
    var idea by remember { mutableStateOf(prefs.getString("manager_idea", "") ?: "") }
    var format by remember { mutableStateOf(prefs.getString("manager_format", "Miniserie") ?: "Miniserie") }
    var genre by remember { mutableStateOf(prefs.getString("manager_genre", "Comedia, acción y drama") ?: "Comedia, acción y drama") }
    var length by remember { mutableStateOf(prefs.getString("manager_length", "3 episodios") ?: "3 episodios") }
    var packageText by remember { mutableStateOf(prefs.getString("manager_package", "") ?: "") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("La gerencia IA organizará el proyecto y guardará el expediente en este teléfono.") }
    var formatMenu by remember { mutableStateOf(false) }
    var lengthMenu by remember { mutableStateOf(false) }
    val backendUrl = prefs.getString("gemini_backend_url", "") ?: ""
    val backendToken = prefs.getString("gemini_backend_token", "") ?: ""
    val engine = AiEngine.values().firstOrNull { it.name == (prefs.getString("ai_engine", "AUTO") ?: "AUTO") } ?: AiEngine.AUTO
    val scope = rememberCoroutineScope()
    fun persist() {
        prefs.edit().putString("manager_title", title).putString("manager_idea", idea)
            .putString("manager_format", format).putString("manager_genre", genre)
            .putString("manager_length", length).putString("manager_package", packageText).apply()
    }
    ModuleHeader("🧠 Gerencia IA 360", "Directora creativa y productora ejecutiva para desarrollar tu proyecto desde cero.")
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(title, { title = it; persist() }, modifier = Modifier.fillMaxWidth(), label = { Text("Nombre del proyecto") }, singleLine = true)
            OutlinedTextField(idea, { idea = it; persist() }, modifier = Modifier.fillMaxWidth(), minLines = 4,
                label = { Text("Cuéntale tu idea a la IA") }, placeholder = { Text("Historia, personajes, lugares y lo que quieres producir…") })
            ExposedDropdownMenuBox(expanded = formatMenu, onExpandedChange = { formatMenu = !formatMenu }) {
                OutlinedTextField(format, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(),
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(formatMenu) })
                ExposedDropdownMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                    listOf("Miniserie", "Película", "Cortometraje", "Video para redes", "Documental").forEach {
                        DropdownMenuItem(text = { Text(it) }, onClick = { format = it; formatMenu = false; persist() })
                    }
                }
            }
            OutlinedTextField(genre, { genre = it; persist() }, modifier = Modifier.fillMaxWidth(), label = { Text("Género y tono") })
            ExposedDropdownMenuBox(expanded = lengthMenu, onExpandedChange = { lengthMenu = !lengthMenu }) {
                OutlinedTextField(length, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(),
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(lengthMenu) })
                ExposedDropdownMenu(expanded = lengthMenu, onDismissRequest = { lengthMenu = false }) {
                    listOf("3 episodios", "6 episodios", "8 episodios", "10 episodios", "90 minutos", "120 minutos").forEach {
                        DropdownMenuItem(text = { Text(it) }, onClick = { length = it; lengthMenu = false; persist() })
                    }
                }
            }
            Button(enabled = !busy && idea.isNotBlank() && backendUrl.startsWith("https://") && backendToken.isNotBlank(), onClick = {
                busy = true
                status = "Gerencia IA está desarrollando el expediente maestro…"
                scope.launch {
                    try {
                        val brief = """
Eres GERENCIA IA 360: showrunner, guionista, directora creativa, productora ejecutiva y supervisora de continuidad.
Crea un expediente maestro completo, coherente y utilizable. No respondas con consejos genéricos.
PROYECTO: $title
FORMATO: $format
GÉNERO Y TONO: $genre
EXTENSIÓN: $length
IDEA ORIGINAL:
$idea

Entrega en español:
1. Identidad, logline, premisa, público y propuesta diferencial.
2. Sinopsis corta y completa.
3. Biblia del universo: época, lugares, reglas, atmósfera y continuidad.
4. Biblia de personajes: protagonistas, secundarios y antagonistas; apariencia, vestuario, personalidad, voz, pasado, objetivos, conflictos, evolución y relaciones.
5. Estructura completa de episodios o actos con títulos, conflictos, giros y cierres.
6. Guion de producción: escenas numeradas, interior/exterior, localización, momento del día, acción, diálogo y transición.
7. Dirección visual: estilo, iluminación, cámara, encuadres y continuidad.
8. Prompts visuales individuales para personajes, escenarios, póster y storyboard, repitiendo rasgos de continuidad.
9. Plan de producción: elenco, locaciones, utilería, vestuario, sonido y desglose de escenas.
10. Plan de audio: voces, narración, ambientes, música sugerida y efectos.
11. Control de calidad: contradicciones a evitar y lista de revisión.
12. Tareas priorizadas y entregables pendientes.
Respeta exactamente los nombres aportados. Si faltan datos, toma decisiones creativas y márcalas como propuesta. No afirmes que generaste imágenes, voces o videos si solo preparaste prompts.
                        """.trimIndent()
                        val result = AiOrchestrator.execute(engine, backendUrl, AiTask.PRODUCTION, brief, accessToken = backendToken)
                        packageText = result.result.text
                        status = "Expediente creado con ${result.result.engine.label}. Revísalo y guarda los cambios."
                        persist()
                    } catch (error: Exception) {
                        status = error.message ?: "No se pudo crear el expediente. Revisa el backend y sus claves."
                    } finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (busy) "Gerencia IA trabajando…" else "✨ Crear proyecto completo con IA")
            }
            if (!backendUrl.startsWith("https://") || backendToken.isBlank()) {
                Text("Configura el backend HTTPS y el token en Equipo IA para activar la generación.", color = Color(0xFF8A4B00), fontSize = 12.sp)
            }
            Text(status, color = Purple, fontSize = 12.sp)
        }
    }
    if (packageText.isNotBlank()) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Expediente maestro", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(packageText, fontSize = 13.sp, lineHeight = 19.sp)
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Expediente - $title")
                        putExtra(Intent.EXTRA_TEXT, packageText)
                    }
                    context.startActivity(Intent.createChooser(send, "Compartir expediente"))
                }, modifier = Modifier.fillMaxWidth()) { Text("Compartir expediente") }
                OutlinedButton(onClick = { persist(); status = "Expediente guardado en este dispositivo." }, modifier = Modifier.fillMaxWidth()) {
                    Text("Guardar expediente")
                }
            }
        }
    }
}
