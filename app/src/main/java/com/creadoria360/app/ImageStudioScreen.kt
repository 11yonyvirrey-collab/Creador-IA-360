package com.creadoria360.app

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun ImageStudioScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences("creador_ia_360_project", Context.MODE_PRIVATE) }
    val backendUrl = prefs.getString("gemini_backend_url", "") ?: ""
    val backendToken = prefs.getString("gemini_backend_token", "") ?: ""
    val images = remember {
        mutableStateListOf<File>().apply {
            addAll(File(context.filesDir, "generated_images").listFiles()?.filter { it.isFile && it.extension == "png" }?.sortedByDescending { it.lastModified() } ?: emptyList())
        }
    }
    var prompt by remember { mutableStateOf("") }
    var aspect by remember { mutableStateOf("16:9") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Puedes generar personajes, escenarios, pósteres y storyboards. Cada generación puede consumir cuota o generar cargos según tu cuenta de Google.") }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("🎨 Estudio visual IA", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Generación de imágenes reales con Gemini. Las imágenes se guardan en el almacenamiento privado de esta aplicación.", fontSize = 13.sp)
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(prompt, { prompt = it }, modifier = Modifier.fillMaxWidth(), minLines = 4,
                    label = { Text("Describe la imagen que quieres crear") },
                    placeholder = { Text("Ejemplo: retrato de cuerpo completo de Mario La Mireya, camionero mexicano, rasgos y ropa consistentes…") })
                Text("Formato", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("1:1", "16:9", "9:16").forEach { value ->
                        FilterChip(selected = aspect == value, onClick = { aspect = value }, label = { Text(value) })
                    }
                }
                Button(enabled = !busy && prompt.isNotBlank() && backendUrl.startsWith("https://") && backendToken.isNotBlank(),
                    onClick = {
                        busy = true
                        status = "Gemini está generando la imagen…"
                        scope.launch {
                            try {
                                val file = GeminiImageClient.generate(context, backendUrl, backendToken, prompt, aspect)
                                images.add(0, file)
                                status = "Imagen generada y guardada: ${file.name}"
                            } catch (error: Exception) {
                                status = error.message ?: "No se pudo generar la imagen. Revisa la configuración de Gemini."
                            } finally { busy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busy) "Generando imagen…" else "✨ Generar imagen real")
                }
                if (!backendUrl.startsWith("https://") || backendToken.isBlank()) {
                    Text("Configura primero el backend HTTPS y el token en Equipo IA.", color = Color(0xFF8A4B00), fontSize = 12.sp)
                }
                Text(status, fontSize = 12.sp)
            }
        }
        Text("Galería de imágenes generadas (${images.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        images.forEach { file ->
            val bitmap = remember(file.absolutePath) { BitmapFactory.decodeFile(file.absolutePath) }
            if (bitmap != null) {
                Card(shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Image(bitmap.asImageBitmap(), contentDescription = "Imagen generada por IA", modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp))
                        Text(file.name, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
