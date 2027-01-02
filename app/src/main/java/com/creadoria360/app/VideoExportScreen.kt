package com.creadoria360.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

@Composable
internal fun VideoExportScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE) }
    val title = prefs.getString("draft_name", "Mi video") ?: "Mi video"
    val script = prefs.getString("script", "") ?: ""
    val durationText = prefs.getString("duration", "30 segundos") ?: "30 segundos"
    val seconds = when { durationText.startsWith("15") -> 15; durationText.startsWith("60") -> 60; else -> 30 }
    val savedUris = remember {
        runCatching {
            val array = JSONArray(prefs.getString("storyboard_image_uris_v1", "[]") ?: "[]")
            buildList { for (i in 0 until array.length()) add(Uri.parse(array.getString(i))) }
        }.getOrDefault(emptyList())
    }
    var imageUris by remember { mutableStateOf(savedUris) }
    var narrationEnabled by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Prepara un guion en Crear y después vuelve aquí para exportarlo.") }
    var musicUri by remember { mutableStateOf<Uri?>(null) }
    var musicVolume by remember { mutableFloatStateOf(0.35f) }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected: Uri? ->
        if (selected != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(selected, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            musicUri = selected
            status = "Música seleccionada. Se comprobará el formato al exportar."
        }
    }
    val scope = rememberCoroutineScope()
    var progress by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected: List<Uri> ->
        if (selected.isNotEmpty()) {
            val accepted = selected.take(12)
            accepted.forEach { uri ->
                runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            imageUris = accepted
            prefs.edit().putString("storyboard_image_uris_v1", JSONArray().apply { accepted.forEach { put(it.toString()) } }.toString()).apply()
            status = "Se guardaron ${accepted.size} imagen(es) para las escenas. Se asignan en orden."
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri: Uri? ->
        if (uri != null && script.isNotBlank()) {
            scope.launch {
                working = true
                progress = 0
                status = if (narrationEnabled) {
                    "Preparando imágenes, video y narración en español…"
                } else {
                    "Preparando imágenes y video en este dispositivo…"
                }
                val includeNarration = narrationEnabled
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        // Keep one slot per selected URI so an unreadable image never shifts later scenes.
                        val sceneBitmaps: List<android.graphics.Bitmap?> = imageUris.map { imageUri ->
                            runCatching {
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                context.contentResolver.openInputStream(imageUri)?.use {
                                    BitmapFactory.decodeStream(it, null, bounds)
                                }
                                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                                    null
                                } else {
                                    val sample = maxOf(1, maxOf(bounds.outWidth / 720, bounds.outHeight / 900))
                                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                                    context.contentResolver.openInputStream(imageUri)?.use {
                                        BitmapFactory.decodeStream(it, null, options)
                                    }
                                }
                            }.getOrNull()
                        }
                        val temp = File(context.cacheDir, "creador360-render-${System.currentTimeMillis()}.mp4")
                        val wav = File(context.cacheDir, "creador360-narration-${System.currentTimeMillis()}.wav")
                        val dialogue = File(context.cacheDir, "creador360-dialogue-${System.currentTimeMillis()}.wav")
                        val music = File(context.cacheDir, "creador360-music-${System.currentTimeMillis()}.wav")
                        val mixed = File(context.cacheDir, "creador360-mix-${System.currentTimeMillis()}.wav")
                        val narrated = File(context.cacheDir, "creador360-audio-video-${System.currentTimeMillis()}.mp4")
                        var neuralSession: SupertonicVoiceSession? = null
                        try {
                            LocalVideoRenderer.render(temp, title, script, seconds, sceneImages = sceneBitmaps) { value ->
                                scope.launch(Dispatchers.Main.immediate) { progress = value }
                            }
                            val dialogueLines = CharacterDialogueParser.parse(script)
                            val spokenNarration = CharacterDialogueAudio.narrationText(script)
                            val hasNarration = includeNarration && spokenNarration.isNotBlank()
                            val hasSeparateNarration = hasNarration && dialogueLines.isEmpty()
                            if ((hasNarration || dialogueLines.isNotEmpty()) && SupertonicModelManager.isInstalled(context)) {
                                neuralSession = runCatching {
                                    SupertonicVoiceSession(SupertonicModelManager.modelDirectory(context))
                                }.getOrNull()
                            }
                            if (hasSeparateNarration) {
                                NarrationAudio.createNarration(
                                    context = context,
                                    text = spokenNarration,
                                    wavFile = wav,
                                    neuralSession = neuralSession,
                                    neuralVoiceId = 0
                                )
                            }
                            if (dialogueLines.isNotEmpty()) {
                                CharacterDialogueAudio.createDialogueTrack(
                                    context = context,
                                    script = script,
                                    output = dialogue,
                                    durationSeconds = seconds,
                                    neuralSession = neuralSession,
                                    includeNarration = hasNarration
                                )
                            }
                            val selectedMusic = musicUri
                            val automaticMood = if (selectedMusic == null) {
                                AutomaticBackgroundMusic.generate(music, seconds, title + "\\n" + script)
                            } else {
                                context.contentResolver.openInputStream(selectedMusic)?.use { input ->
                                    music.outputStream().use { output -> input.copyTo(output) }
                                } ?: error("No se pudo leer el archivo de música.")
                                null
                            }
                            val audioToMux = BackgroundMusicMixer.mixToWav(
                                narrationWav = if (hasSeparateNarration && wav.isFile) wav else null,
                                musicWav = music,
                                outputWav = mixed,
                                musicVolume = musicVolume,
                                durationSeconds = seconds,
                                dialogueWav = if (dialogue.isFile) dialogue else null
                            )
                            NarrationAudio.muxVideoWithNarration(temp, audioToMux, narrated, seconds)
                            val finalVideo = narrated
                            context.contentResolver.openOutputStream(uri)?.use { output ->
                                finalVideo.inputStream().use { it.copyTo(output) }
                            } ?: error("No se pudo abrir el archivo de destino.")
                            when {
                                automaticMood != null && hasNarration && dialogueLines.isNotEmpty() -> "MP4 exportado con música automática ${automaticMood.name.lowercase()}, narración y diálogos."
                                automaticMood != null && dialogueLines.isNotEmpty() -> "MP4 exportado con música automática ${automaticMood.name.lowercase()} y diálogos."
                                automaticMood != null && hasNarration -> "MP4 exportado con música automática ${automaticMood.name.lowercase()} y narración."
                                automaticMood != null -> "MP4 exportado con música automática ${automaticMood.name.lowercase()}."
                                hasNarration && dialogueLines.isNotEmpty() -> "MP4 exportado con narración y diálogos de personajes."
                                dialogueLines.isNotEmpty() -> "MP4 exportado con diálogos de personajes y música elegida."
                                hasNarration -> "MP4 exportado con narración y música elegida."
                                else -> "MP4 exportado con música elegida y ${sceneBitmaps.count { it != null }} imagen(es) de escena."
                            }
                        } finally {
                            neuralSession?.close()
                            temp.delete()
                            wav.delete()
                            dialogue.delete()
                            music.delete()
                            mixed.delete()
                            narrated.delete()
                            sceneBitmaps.filterNotNull().forEach { bitmap -> if (!bitmap.isRecycled) bitmap.recycle() }
                        }
                    }
                }
                working = false
                status = result.getOrElse { "No se pudo exportar: ${it.message ?: "error de video"}" }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().padding(4.dp)) {
        Text("Exportación de video", style = MaterialTheme.typography.headlineSmall)
        Text("Convierte el guion guardado en un MP4 vertical de ${seconds} segundos, procesado localmente y sin claves de API.")
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Storyboard con imágenes")
                Text("Elige hasta 12 imágenes de tu dispositivo. Se asignan en orden a las escenas y se integran en el MP4. Los archivos originales no se modifican.")
                Text("Imágenes seleccionadas: ${imageUris.size}")
                OutlinedButton(onClick = { imagePicker.launch(arrayOf("image/*")) }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("🖼️ Elegir imágenes para escenas") }
                if (imageUris.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        imageUris = emptyList()
                        prefs.edit().remove("storyboard_image_uris_v1").apply()
                        status = "Se quitaron las imágenes asignadas. Los archivos originales no se borraron."
                    }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("Quitar imágenes asignadas") }
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Narración local en español")
                Text("Genera voces locales en español. Cuando hay diálogos, la narración y los personajes se ordenan en una sola pista para que no hablen simultáneamente. No necesita micrófono ni conexión a una API.")
                Row {
                    Checkbox(checked = narrationEnabled, onCheckedChange = { narrationEnabled = it }, enabled = !working && script.isNotBlank())
                    Text("Añadir narración del guion al MP4", modifier = Modifier.padding(top = 12.dp))
                }
                if (script.isBlank()) {
                    Text("Primero prepara y guarda un guion en Crear.")
                } else if (narrationEnabled) {
                    Text("La narración y los diálogos detectados se sintetizan en el orden del guion, sin superponer intervenciones. Cada personaje conserva su asignación de voz durante la exportación.")
                } else {
                    Text("La exportación se realizará sin voz.")
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Música de fondo")
                Text("La música instrumental se genera automáticamente según el ambiente del guion (tranquilo, alegre, suspenso o épico) y se mezcla a volumen bajo para no tapar los diálogos. Si eliges una pista propia, esta reemplaza la música automática. Todo se procesa en el dispositivo.")
                OutlinedButton(
                    onClick = { musicPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/*")) },
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (musicUri == null) "🎵 Elegir otra música (opcional)" else "Cambiar música elegida") }
                if (musicUri == null) {
                    Text("🎼 Música automática activada. Se adapta al tema del video.")
                } else {
                    Text("Se usará tu pista seleccionada en lugar de la música automática.")
                }
                Text("Volumen de música: ${(musicVolume * 100).toInt()}%")
                Slider(
                    value = musicVolume,
                    onValueChange = { musicVolume = it },
                    valueRange = 0f..1f,
                    enabled = !working
                )
                if (musicUri != null) {
                    OutlinedButton(
                        onClick = { musicUri = null; status = "Se activó nuevamente la música automática." },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Volver a música automática") }
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Motor local de video")
                Text("Genera tarjetas animadas con título y escenas. Con imágenes seleccionadas, muestra una imagen por escena. Los clips de video IA todavía requieren una integración externa.")
                Text(if (script.isBlank()) "No hay guion guardado. Ve a Crear y pulsa «Preparar guion y escenas»." else "Guion listo: ${title.ifBlank { "Mi video" }}")
            }
        }
        if (working) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Text("Renderizando: $progress%")
        }
        Button(onClick = { exportLauncher.launch("${title.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "creador360" }}.mp4") },
            enabled = script.isNotBlank() && !working, modifier = Modifier.fillMaxWidth()) {
            Text(if (working) "Renderizando…" else "🎬 Exportar video MP4")
        }
        Text(status, color = MaterialTheme.colorScheme.primary)
    }
}
