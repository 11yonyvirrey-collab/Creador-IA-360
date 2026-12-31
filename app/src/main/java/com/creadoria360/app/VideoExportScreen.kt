package com.creadoria360.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun VideoExportScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE) }
    val title = prefs.getString("draft_name", "Mi video") ?: "Mi video"
    val script = prefs.getString("script", "") ?: ""
    val durationText = prefs.getString("duration", "30 segundos") ?: "30 segundos"
    val seconds = when {
        durationText.startsWith("15") -> 15
        durationText.startsWith("60") -> 60
        else -> 30
    }
    val scope = rememberCoroutineScope()
    var progress by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Prepara un guion en Crear y después vuelve aquí para exportarlo.") }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri: Uri? ->
        if (uri != null && script.isNotBlank()) {
            scope.launch {
                working = true
                progress = 0
                status = "Preparando video en este dispositivo…"
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val temp = File(context.cacheDir, "creador360-render-${System.currentTimeMillis()}.mp4")
                        try {
                            LocalVideoRenderer.render(temp, title, script, seconds) { value ->
                                scope.launch(Dispatchers.Main.immediate) { progress = value }
                            }
                            context.contentResolver.openOutputStream(uri)?.use { output ->
                                temp.inputStream().use { input -> input.copyTo(output) }
                            } ?: error("No se pudo abrir el archivo de destino.")
                            "MP4 exportado correctamente."
                        } finally {
                            temp.delete()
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
                Text("Primera versión del motor")
                Text("Incluye tarjetas animadas con el título y los nombres de las escenas. Todavía no genera imágenes cinematográficas, clips IA, voces ni música.")
                Text(if (script.isBlank()) "No hay guion guardado. Ve a Crear y pulsa «Preparar guion y escenas»." else "Guion listo: ${title.ifBlank { "Mi video" }}")
            }
        }
        if (working) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Text("Renderizando: $progress%")
        }
        Button(
            onClick = { exportLauncher.launch("${title.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "creador360" }}.mp4") },
            enabled = script.isNotBlank() && !working,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (working) "Renderizando…" else "🎬 Exportar video MP4") }
        OutlinedButton(
            onClick = { status = "El exportador trabaja sin conexión. La generación de imágenes, voces y clips IA será una etapa posterior." },
            enabled = !working,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Detalles de esta versión") }
        Text(status, color = MaterialTheme.colorScheme.primary)
    }
}
