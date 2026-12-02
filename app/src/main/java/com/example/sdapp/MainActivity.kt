package com.example.sdapp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val CFG_MIN = 3f
const val CFG_MAX = 4f

/** Stable Diffusion vía API de Stability AI. Los filtros del proveedor siguen activos. */
object SdApi {
    fun generate(key: String, prompt: String, cfg: Float, w: Int, h: Int): Bitmap {
        val conn = URL("https://api.stability.ai/v1/generation/stable-diffusion-v1-6/text-to-image")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Authorization", "Bearer $key")
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "application/json")
        conn.connectTimeout = 30_000
        conn.readTimeout = 120_000
        conn.doOutput = true
        val body = JSONObject()
            .put("text_prompts", JSONArray().put(JSONObject().put("text", prompt)))
            .put("cfg_scale", cfg.coerceIn(CFG_MIN, CFG_MAX).toDouble())
            .put("width", w).put("height", h)
            .put("steps", 30).put("samples", 1)
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val json = JSONObject(stream.bufferedReader().use { it.readText() })
        if (json.has("message")) error(json.getString("message"))
        val b64 = json.getJSONArray("artifacts").getJSONObject(0).getString("base64")
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}

class GenViewModel : ViewModel() {
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val history = mutableStateListOf<Bitmap>()

    fun generate(key: String, prompt: String, cfg: Float, w: Int, h: Int) {
        if (key.isBlank() || prompt.isBlank()) { error = "Falta la API key o el prompt"; return }
        loading = true; error = null
        viewModelScope.launch {
            try {
                history.add(0, withContext(Dispatchers.IO) { SdApi.generate(key.trim(), prompt, cfg, w, h) })
            } catch (e: Exception) {
                error = e.message ?: "Error desconocido"
            } finally { loading = false }
        }
    }
}

fun saveToGallery(ctx: Context, bmp: Bitmap) {
    val v = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "sdapp_${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SDApp")
    }
    ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)?.let {
        ctx.contentResolver.openOutputStream(it)?.use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) }
    }
    Toast.makeText(ctx, "Guardada en Galería", Toast.LENGTH_SHORT).show()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }
}

@Composable
fun Screen(vm: GenViewModel = viewModel()) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("sd", Context.MODE_PRIVATE) }
    var key by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var prompt by remember { mutableStateOf("") }
    var cfg by remember { mutableFloatStateOf(3.5f) }
    var size by remember { mutableStateOf(512 to 512) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("SD Bot", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(key, { key = it; prefs.edit().putString("key", it).apply() },
            label = { Text("API key de Stability AI") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(prompt, { prompt = it }, label = { Text("Describe tu imagen") },
            modifier = Modifier.fillMaxWidth(), minLines = 3)
        Text("CFG Scale: %.1f".format(cfg))
        Slider(cfg, { cfg = (Math.round(it * 10) / 10f) }, valueRange = CFG_MIN..CFG_MAX, steps = 9)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf((512 to 512) to "Cuadrada", (768 to 512) to "Horizontal", (512 to 768) to "Vertical").forEach { (s, l) ->
                FilterChip(selected = size == s, onClick = { size = s }, label = { Text(l) })
            }
        }
        Button(onClick = { vm.generate(key, prompt, cfg, size.first, size.second) },
            enabled = !vm.loading, modifier = Modifier.fillMaxWidth()) {
            Text(if (vm.loading) "Generando…" else "Generar")
        }
        if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        vm.history.forEach { bmp ->
            Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth())
            OutlinedButton(onClick = { saveToGallery(ctx, bmp) }) { Text("Guardar en galería") }
        }
    }
}
