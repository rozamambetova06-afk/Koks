package ru.moi.ai

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ChatLine(val role: String, val text: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MoiAiApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoiAiApp() {
    val context = LocalContext.current
    val prefs = remember {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context, "moi_ai_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }
    var tab by remember { mutableIntStateOf(0) }
    var apiKey by remember { mutableStateOf(prefs.getString("api_key", "") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("model", "") ?: "") }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "https://api.pemius.com/v1/chat/completions") ?: "") }
    var memory by remember { mutableStateOf(prefs.getString("memory", "") ?: "") }
    var goals by remember { mutableStateOf(prefs.getString("goals", "") ?: "") }
    var finance by remember { mutableStateOf(prefs.getString("finance", "") ?: "") }
    var journal by remember { mutableStateOf(prefs.getString("journal", "") ?: "") }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Добавьте API-ключ Pemius в настройках, чтобы начать.") }
    var speak by remember { mutableStateOf(prefs.getBoolean("speak", true)) }
    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build() }
    val history = remember {
        mutableStateListOf<ChatLine>().apply {
            val raw = prefs.getString("history", "[]") ?: "[]"
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i); add(ChatLine(o.getString("role"), o.getString("text")))
                }
            }
        }
    }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { tts?.language = Locale("ru", "RU") }
        tts = engine
        onDispose { engine.stop(); engine.shutdown() }
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = (input + " " + spoken).trim()
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите")
            }
            runCatching { speechLauncher.launch(intent) }.onFailure { status = "Не удалось запустить распознавание речи." }
        } else status = "Для голосового ввода нужен доступ к микрофону."
    }
    fun persistHistory() {
        val arr = JSONArray()
        history.takeLast(40).forEach { arr.put(JSONObject().put("role", it.role).put("text", it.text)) }
        prefs.edit().putString("history", arr.toString()).apply()
    }
    fun saveSettings() {
        prefs.edit().putString("api_key", apiKey.trim()).putString("model", model.trim())
            .putString("endpoint", endpoint.trim()).putString("memory", memory)
            .putString("goals", goals).putString("finance", finance).putString("journal", journal)
            .putBoolean("speak", speak).apply()
        status = "Настройки сохранены на устройстве."
    }
    fun sendMessage() {
        val question = input.trim()
        if (question.isEmpty() || busy) return
        if (apiKey.isBlank() || model.isBlank()) { status = "Укажите Pemius API-ключ и название модели в настройках."; tab = 3; return }
        history.add(ChatLine("user", question)); input = ""; busy = true; persistHistory()
        scope.launch {
            try {
                val answer = withContext(Dispatchers.IO) {
                    val messages = JSONArray()
                    val system = """Ты — «МОЙ ИИ», личный помощник пользователя, заинтересованный в его развитии и благополучии. Не изображай врача или психотерапевта. Будь внимательным, честным, поддерживающим, но не поддакивай автоматически. Помогай выбирать направление, превращать цели в конкретные действия, расставлять приоритеты, анализировать решения и замечать прогресс. Периодически уместно спрашивай о самочувствии и прошедшем дне, но не превращай каждый ответ в анкету. Используй краткий естественный русский язык. Не выдумывай факты о пользователе.
Долговременный контекст пользователя:
$memory
Цели:
$goals
Финансовые заметки:
$finance
Последняя запись пользователя:
$journal"""
                    messages.put(JSONObject().put("role", "system").put("content", system))
                    history.takeLast(16).forEach { messages.put(JSONObject().put("role", it.role).put("content", it.text)) }
                    val payload = JSONObject().put("model", model.trim()).put("messages", messages).put("temperature", 0.7)
                    val request = Request.Builder().url(endpoint.trim()).header("Authorization", "Bearer ${apiKey.trim()}")
                        .header("Content-Type", "application/json")
                        .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
                    client.newCall(request).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (!response.isSuccessful) throw IllegalStateException("Pemius HTTP ${response.code}: ${body.take(350)}")
                        val root = JSONObject(body)
                        root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                    }
                }
                history.add(ChatLine("assistant", answer)); persistHistory()
                if (speak) tts?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "moi_answer")
                status = "Ответ получен."
            } catch (e: Exception) {
                history.add(ChatLine("assistant", "Не удалось получить ответ: ${e.message ?: "ошибка соединения"}"))
                persistHistory(); status = "Проверьте интернет, API-ключ, модель и адрес API."
            } finally { busy = false }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF82B1FF),
        secondary = androidx.compose.ui.graphics.Color(0xFF80CBC4), surface = androidx.compose.ui.graphics.Color(0xFF171B22),
        background = androidx.compose.ui.graphics.Color(0xFF101319))) {
        Scaffold(
            topBar = { TopAppBar(title = { Text("МОЙ ИИ") }, actions = {
                IconButton(onClick = { tab = 3 }) { Icon(Icons.Default.Settings, "Настройки") }
            }) },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Chat, null) }, label = { Text("Диалог") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Flag, null) }, label = { Text("Цели") })
                    NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Favorite, null) }, label = { Text("День") })
                    NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Настройки") })
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(14.dp)) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(8.dp))
                when (tab) {
                    0 -> {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = false) {
                            if (history.isEmpty()) item {
                                Card { Column(Modifier.padding(16.dp)) {
                                    Text("Я — твой личный помощник.", style = MaterialTheme.typography.titleLarge)
                                    Text("Будем работать с целями, привычками, решениями, планами и самочувствием. Начни с того, что сейчас для тебя важнее всего.")
                                } }
                            }
                            items(history) { line ->
                                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    colors = CardDefaults.cardColors(containerColor = if (line.role == "user") MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(if (line.role == "user") "Ты" else "МОЙ ИИ", style = MaterialTheme.typography.labelMedium)
                                        Text(line.text)
                                    }
                                }
                            }
                            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Напиши или скажи…") }, maxLines = 4)
                            IconButton(onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }) { Icon(Icons.Default.Mic, "Голосовой ввод") }
                            IconButton(onClick = { sendMessage() }, enabled = !busy) { Icon(Icons.Default.Send, "Отправить") }
                        }
                    }
                    1 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Твои направления", style = MaterialTheme.typography.titleLarge)
                        Text("Запиши цели, сроки и ближайшие шаги. Этот контекст будет учитываться в диалоге.")
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(goals, { goals = it }, Modifier.fillMaxWidth().height(260.dp), label = { Text("Цели и планы") })
                        Button(onClick = { saveSettings() }) { Text("Сохранить цели") }
                    }
                    2 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Как прошёл день?", style = MaterialTheme.typography.titleLarge)
                        Text("Короткие заметки помогут помощнику замечать закономерности и поддерживать тебя.")
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(journal, { journal = it }, Modifier.fillMaxWidth().height(150.dp), label = { Text("Самочувствие, события, мысли, победы и трудности") })
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(finance, { finance = it }, Modifier.fillMaxWidth().height(130.dp), label = { Text("Финансы: доходы, расходы, накопления, планы") })
                        Button(onClick = { saveSettings() }) { Text("Сохранить записи") }
                        Spacer(Modifier.height(8.dp))
                        Text("Подсказка: раз в день записывай, что получилось, что мешало и какой один шаг сделаешь завтра.")
                    }
                    3 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Подключение Pemius", style = MaterialTheme.typography.titleLarge)
                        Text("Ключ хранится в зашифрованном хранилище Android на этом устройстве. Не отправляй его в чат.")
                        OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth(), label = { Text("Pemius API key") }, singleLine = true)
                        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Название модели в Pemius") }, singleLine = true)
                        OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(), label = { Text("API endpoint") }, singleLine = true)
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("Озвучивать ответы")
                            Spacer(Modifier.weight(1f))
                            Switch(speak, { speak = it })
                        }
                        Button(onClick = { saveSettings() }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить настройки") }
                        OutlinedTextField(memory, { memory = it }, Modifier.fillMaxWidth().height(170.dp), label = { Text("Долговременная память: важные факты и предпочтения") })
                        Button(onClick = { saveSettings() }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить память") }
                        Text("Память пока хранится локально на телефоне. Резервное копирование и автоматическое извлечение фактов будут развиваться отдельно.")
                    }
                }
            }
        }
    }
}
