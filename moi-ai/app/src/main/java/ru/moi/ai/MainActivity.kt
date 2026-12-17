package ru.moi.ai

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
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
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

data class ChatLine(val role: String, val text: String)

private fun makeDiagnostic(error: Throwable, endpoint: String, model: String, route: String): String {
    val raw = (error.message ?: error.javaClass.simpleName).replace(Regex("(?i)Bearer\\s+[^\\s,]+"), "Bearer [скрыт]")
        .replace(Regex("(?i)(api[_-]?key|token)[=: ]+[^\\s,]+"), "секрет=[скрыто]").take(500)
    val statusCode = Regex("(?:HTTP |API \\()([0-9]{3})").find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val cause = generateSequence(error as Throwable?) { it.cause }.toList()
    val unknownHost = cause.any { it is java.net.UnknownHostException } || raw.contains("Unable to resolve host", true)
    val timeout = cause.any { it is java.net.SocketTimeoutException } || raw.contains("timeout", true) || raw.contains("timed out", true)
    val (reason, action) = when {
        unknownHost -> "Телефон не может найти сервер по адресу (DNS)." to "Проверь интернет, VPN и адрес API. Попробуй открыть pemius.com в браузере."
        timeout -> "Сервер или сеть не ответили вовремя." to "Проверь интернет/VPN и повтори позже. Если повторяется — провайдер API может быть перегружен."
        statusCode == 401 -> "Сервер отклонил API-ключ (401)." to "Проверь API-ключ в настройках Pemius. Не отправляй его никому."
        statusCode == 403 -> "Доступ запрещён (403): нет прав, баланса или разрешения на модель." to "Проверь доступность модели для этого API-ключа и баланс Pemius."
        statusCode == 404 -> "Адрес API или модель не найдены (404)." to "Проверь адрес /v1/chat/completions и точное имя модели."
        statusCode == 429 -> "Превышен лимит запросов или средств (429)." to "Проверь лимиты, баланс и квоты в аккаунте Pemius."
        statusCode == 502 || statusCode == 503 || statusCode == 504 || statusCode == 522 || statusCode == 524 ->
            "Шлюз API не получил корректный ответ от сервера модели ($statusCode)." to "Это обычно сбой на стороне шлюза/поставщика модели. Подожди и повтори; если повторяется, передай диагностику поддержке Pemius."
        statusCode != null -> "Сервер вернул HTTP $statusCode." to "Проверь настройки API и передай этот отчёт поддержке, если ошибка повторяется."
        raw.contains("JSON", true) || raw.contains("choices", true) -> "Ответ сервера пришёл в неожиданном формате." to "Возможна несовместимость формата ответа модели с этим режимом приложения."
        else -> "Не удалось определить точную причину автоматически." to "Проверь интернет и настройки API; отправь этот отчёт разработчику."
    }
    val host = runCatching { java.net.URI(endpoint).host ?: "не определён" }.getOrDefault("некорректный адрес")
    val stamp = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
    return "ДИАГНОСТИКА МОЙ ИИ\\nВремя: $stamp\\nРежим: $route\\nМодель: ${model.ifBlank { "не указана" }}\\nСервер: $host\\nПричина: $reason\\nЧто сделать: $action\\nТехническая ошибка: $raw"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createReminderChannel()
        setContent { MoiAiApp() }
    }
    private fun createReminderChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("moi_daily", "Ежедневная забота о себе", NotificationManager.IMPORTANCE_DEFAULT)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences("moi_reminder", Context.MODE_PRIVATE)
            if (prefs.getBoolean("enabled", false)) DailyReminderReceiver.scheduleNext(context, prefs.getString("time", "21:00") ?: "21:00")
        }
    }
}

class DailyReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences("moi_reminder", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("enabled", false)) return
        val notification = NotificationCompat.Builder(context, "moi_daily")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("МОЙ ИИ — время свериться с собой")
            .setContentText("Как прошёл день? Что получилось и какой следующий шаг?")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            NotificationManagerCompat.from(context).notify(7001, notification)
        }
        scheduleNext(context, prefs.getString("time", "21:00") ?: "21:00")
    }
    companion object {
        fun scheduleNext(context: Context, time: String) {
            val parts = time.split(":")
            val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 21
            val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = PendingIntent.getBroadcast(context, 7001, Intent(context, DailyReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarm.cancel(pending)
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, calendar.timeInMillis, pending)
        }
        fun cancel(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = PendingIntent.getBroadcast(context, 7001, Intent(context, DailyReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarm.cancel(pending)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoiAiApp() {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val prefs = remember {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context, "moi_ai_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }
    val client = remember { OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(100, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build() }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var apiKey by remember { mutableStateOf(prefs.getString("api_key", "") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("model", "") ?: "") }
    var endpoint by remember { mutableStateOf((prefs.getString("endpoint", "https://pemius.com/v1/chat/completions") ?: "https://pemius.com/v1/chat/completions").replace("https://api.pemius.com", "https://pemius.com")) }
    var githubTokenDraft by remember { mutableStateOf(SecureGitHubTokenStore.read(context)) }
    var memory by remember { mutableStateOf(prefs.getString("memory", "") ?: "") }
    var memoryDraft by remember { mutableStateOf(memory) }
    var selfAudit by remember { mutableStateOf(prefs.getString("self_audit", "") ?: "") }
    var progressReport by remember { mutableStateOf(prefs.getString("progress_report", "") ?: "") }
    var journal by remember { mutableStateOf(prefs.getString("journal", "") ?: "") }
    var journalDraft by remember { mutableStateOf("") }
    var financeNote by remember { mutableStateOf(prefs.getString("finance_note", "") ?: "") }
    var financeDraft by remember { mutableStateOf("") }
    var amountDraft by remember { mutableStateOf("") }
    var financeKind by remember { mutableStateOf("Расход") }
    var reminderTime by remember { mutableStateOf(prefs.getString("reminder_time", "21:00") ?: "21:00") }
    var reminderEnabled by remember { mutableStateOf(prefs.getBoolean("reminder_enabled", false)) }
    var speak by remember { mutableStateOf(prefs.getBoolean("speak", true)) }
    var autoMemory by remember { mutableStateOf(prefs.getBoolean("auto_memory", true)) }
    var input by remember { mutableStateOf("") }
    var sendAfterVoice by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Добавь API-ключ и модель Pemius в настройках.") }
    var diagnosticReport by remember { mutableStateOf(prefs.getString("last_diagnostic", "") ?: "") }
    var goalsInput by remember { mutableStateOf("") }
    var taskInput by remember { mutableStateOf("") }
    var goalItems = remember { mutableStateListOf<String>().apply { runCatching { val a=JSONArray(prefs.getString("goals","[]") ?: "[]"); for(i in 0 until a.length()) add(a.getString(i)) } } }
    var taskItems = remember { mutableStateListOf<String>().apply { runCatching { val a=JSONArray(prefs.getString("tasks","[]") ?: "[]"); for(i in 0 until a.length()) add(a.getString(i)) } } }
    var financeItems = remember { mutableStateListOf<String>().apply { runCatching { val a=JSONArray(prefs.getString("finance_items","[]") ?: "[]"); for(i in 0 until a.length()) add(a.getString(i)) } } }
    val history = remember {
        mutableStateListOf<ChatLine>().apply {
            runCatching { val a=JSONArray(prefs.getString("history","[]") ?: "[]"); for(i in 0 until a.length()) { val o=a.getJSONObject(i); add(ChatLine(o.getString("role"),o.getString("text"))) } }
        }
    }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { result -> if (result == TextToSpeech.SUCCESS) tts?.language = Locale("ru", "RU") }
        tts = engine
        onDispose { engine.stop(); engine.shutdown() }
    }
    fun saveList(key: String, values: List<String>) { val a=JSONArray(); values.forEach { a.put(it) }; prefs.edit().putString(key,a.toString()).apply() }
    fun saveHistory() { val a=JSONArray(); history.takeLast(60).forEach { a.put(JSONObject().put("role",it.role).put("text",it.text)) }; prefs.edit().putString("history",a.toString()).apply() }
    fun savePersonalData() {
        saveList("goals", goalItems); saveList("tasks", taskItems); saveList("finance_items", financeItems)
        prefs.edit().putString("memory",memoryDraft).putString("journal",journal).putString("finance_note",financeNote)
            .putString("self_audit",selfAudit).putBoolean("speak",speak).putBoolean("auto_memory",autoMemory).apply()
        memory = memoryDraft
        status = "Данные сохранены в защищённом хранилище телефона."
    }
    suspend fun askModel(system: String, user: String, includeHistory: Boolean = false): String {
        if (apiKey.isBlank() || model.isBlank()) throw IllegalStateException("Сначала укажи API-ключ и модель Pemius в настройках.")
        val messages = JSONArray().put(JSONObject().put("role","system").put("content",system))
        if (includeHistory) history.takeLast(24).forEach { messages.put(JSONObject().put("role",it.role).put("content",it.text)) }
        if (!includeHistory || history.lastOrNull()?.text != user) messages.put(JSONObject().put("role","user").put("content",user))
        val body = JSONObject().put("model",model.trim()).put("messages",messages).put("temperature",0.65)
        val apiUrl = endpoint.trim()
        val authHeader = "Bearer ${apiKey.trim()}"
        return withContext(Dispatchers.IO) {
            val req = Request.Builder().url(apiUrl).header("Authorization",authHeader)
                .header("Content-Type","application/json").header("Idempotency-Key", UUID.randomUUID().toString()).post(body.toString().toRequestBody("application/json".toMediaType())).build()
            client.newCall(req).execute().use { response ->
                val raw=response.body?.string().orEmpty()
                if(!response.isSuccessful) throw IllegalStateException("Pemius HTTP ${response.code}: ${raw.take(300)}")
                JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            }
        }
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken=result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if(!spoken.isNullOrBlank()) { input=(input+" "+spoken).trim(); sendAfterVoice=true }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted) {
            val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU"); putExtra(RecognizerIntent.EXTRA_PROMPT,"Говорите")
            }
            runCatching { speechLauncher.launch(intent) }.onFailure { status="Системное распознавание речи недоступно на устройстве." }
        } else status="Разреши доступ к микрофону для голосового ввода."
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted && reminderEnabled) DailyReminderReceiver.scheduleNext(context, reminderTime)
        else if(!granted) status="Без разрешения уведомления Android не покажет ежедневное напоминание."
    }
    fun sendMessage() {
        val question=input.trim()
        if(question.isEmpty() || busy) return
        if(apiKey.isBlank() || model.isBlank()) { tab=5; status="Сначала подключи Pemius API."; return }
        history.add(ChatLine("user",question)); input=""; saveHistory(); busy=true
        scope.launch {
            try {
                val system = """Ты — МОЙ ИИ: личный помощник, заинтересованный в долгосрочном развитии, благополучии и самостоятельности пользователя. Не просто отвечай, а помогай удерживать направление, превращать цели в реалистичные шаги, расставлять приоритеты, замечать прогресс и мягко возвращать к важному. Будь честным, не льсти и не поддакивай автоматически. Не изображай врача, психотерапевта или финансового советника. Если пользователь переживает трудности, сначала внимательно выслушай, не превращай разговор в допрос. Периодически естественно интересуйся, как прошёл день, что получилось, что мешало и каково самочувствие. Не выдумывай факты и не обещай выполнять фоновые действия, которых приложение не умеет.
ДОЛГОСРОЧНАЯ ПАМЯТЬ:
$memory
ЦЕЛИ:
${goalItems.joinToString("; ")}
ЗАДАЧИ:
${taskItems.joinToString("; ")}
ФИНАНСОВЫЕ ЗАПИСИ:
${financeItems.takeLast(30).joinToString("; ")}
ФИНАНСОВЫЙ КОНТЕКСТ:
$financeNote
ПОСЛЕДНИЕ ЗАМЕТКИ О ДНЕ:
$journal
РЕКОМЕНДАЦИИ ПО СОБСТВЕННОМУ УЛУЧШЕНИЮ ПОСЛЕ САМОПРОВЕРКИ:
$selfAudit
ПРАВИЛА: давай конкретный следующий шаг, если это уместно. Если не хватает важного контекста — задай один ясный вопрос. Помогай пользователю самому принимать решения."""
                val githubConnected = SecureGitHubTokenStore.read(context).isNotBlank()
                var usedAgentFallback = false
                val answer = if (githubConnected) {
                    val agentHistory = JSONArray()
                    history.takeLast(24).forEach { agentHistory.put(JSONObject().put("role", it.role).put("content", it.text)) }
                    try {
                        withContext(Dispatchers.IO) { AgentRuntime.complete(context, apiKey, model, agentHistory, memory) }
                    } catch (agentError: Exception) {
                        val detail = agentError.message.orEmpty()
                        val gatewayFailure = listOf("Pemius API (500)", "Pemius API (502)", "Pemius API (503)",
                            "Pemius API (504)", "Pemius API (522)", "Pemius API (524)").any { detail.contains(it) }
                        if (!gatewayFailure) throw agentError
                        // Keep the conversation usable when the tool-enabled agent route fails upstream.
                        // This fallback answers normally but deliberately does not claim GitHub actions ran.
                        usedAgentFallback = true
                        diagnosticReport = makeDiagnostic(agentError, "https://pemius.com/v1/chat/completions", model, "Автономный GitHub-агент")
                        prefs.edit().putString("last_diagnostic", diagnosticReport).apply()
                        askModel(system, question, true)
                    }
                } else askModel(system,question,true)
                history.add(ChatLine("assistant",answer)); saveHistory()
                if(speak) tts?.speak(answer,TextToSpeech.QUEUE_FLUSH,null,"moi_reply")
                if (autoMemory && history.size >= 4) {
                    runCatching {
                        val transcript = history.takeLast(18).joinToString("\\n") { "${it.role}: ${it.text}" }
                        val extracted = askModel(
                            "Ты — модуль аккуратного извлечения долговременной памяти. Сформируй короткий список устойчивых целей, предпочтений, рабочих обстоятельств и повторяющихся ограничений, которые пользователь явно сообщил. Не включай пароли, API-ключи, номера документов, медицинские подробности, интимные сведения и догадки. Сохрани только полезные факты, не добавляй выдумок. Если новых фактов нет — верни текущую память без изменений. Максимум 1200 знаков.",
                            "Текущая память:\\n$memory\\n\\nПоследний разговор:\\n$transcript"
                        )
                        if (extracted.isNotBlank() && extracted.length <= 1800) {
                            memory = extracted
                            memoryDraft = extracted
                            prefs.edit().putString("memory", extracted).apply()
                        }
                    }
                }
                status = if (usedAgentFallback) {
                    "Обычный чат ответил. Режим GitHub временно недоступен из-за ошибки Pemius; команды GitHub не выполнялись."
                } else "Ответ получен. История сохранена."
            } catch(e:Exception) {
                diagnosticReport = makeDiagnostic(e, endpoint, model,
                    if (SecureGitHubTokenStore.read(context).isNotBlank()) "Чат / GitHub-агент" else "Обычный чат")
                prefs.edit().putString("last_diagnostic", diagnosticReport).apply()
                history.add(ChatLine("assistant","Не удалось получить ответ. Я сохранил отчёт с вероятной причиной в Настройки → Диагностика.")); saveHistory()
                status = "Сбой обнаружен. Причина и рекомендации сохранены в разделе Диагностика."
            } finally { busy=false }
        }
    }
    LaunchedEffect(sendAfterVoice, input, busy) {
        if (sendAfterVoice && input.isNotBlank() && !busy) {
            sendAfterVoice = false
            sendMessage()
        }
    }
    fun runProgressReview() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val prompt = """Составь честный обзор прогресса пользователя по доступным данным. Разделы: 1) что уже движется вперёд; 2) что застопорилось и какие возможны препятствия (не выдавай догадки за факты); 3) что требует приоритета; 4) три конкретных действия на ближайшие 7 дней; 5) один вопрос, который поможет уточнить картину. Если данных мало — прямо скажи, чего не хватает. Цели: ${goalItems.joinToString("; ")}. Задачи: ${taskItems.joinToString("; ")}. Дневник: $journal. Финансы: ${financeItems.takeLast(25).joinToString("; ")}. Контекст: $memory."""
                val result = askModel("Ты — аналитик личного прогресса. Не выдумывай достижения и не осуждай пользователя.", prompt, true)
                progressReport = result
                prefs.edit().putString("progress_report", result).apply()
                status = "Обзор прогресса готов и сохранён."
            } catch (e: Exception) { status = "Не удалось проанализировать прогресс: ${e.message}" }
            finally { busy = false }
        }
    }
    fun runSelfAudit() {
        if(busy) return
        busy=true
        scope.launch {
            try {
                val prompt="""Проанализируй качество своей помощи в этом диалоге как внутренний аудит. Верни по-русски четыре коротких раздела: 1) что ты понял о текущих целях пользователя; 2) какой контекст тебе неизвестен и действительно мешает помогать; 3) где твои ответы могут быть слабее или ошибочны; 4) одно улучшение, которое следует применить в дальнейших ответах. Не придумывай факты, не проси лишние личные данные, не заявляй, что ты обучил свои веса. Контекст памяти: $memory. Цели: ${goalItems.joinToString("; ")}."""
                val result=askModel("Ты выполняешь аудит качества персонального ИИ-помощника. Будь критичен и конкретен.",prompt,true)
                selfAudit=result; prefs.edit().putString("self_audit",result).apply(); status="Самопроверка завершена. Рекомендации сохранены."
            } catch(e:Exception) { status="Не удалось выполнить аудит: ${e.message}" }
            finally { busy=false }
        }
    }
    val ink = androidx.compose.ui.graphics.Color(0xFFF2F4FF)
    val muted = androidx.compose.ui.graphics.Color(0xFF9AA7C2)
    val bg = androidx.compose.ui.graphics.Color(0xFF0B1020)
    val panel = androidx.compose.ui.graphics.Color(0xFF151E31)
    val accent = androidx.compose.ui.graphics.Color(0xFF91A4FF)
    val mint = androidx.compose.ui.graphics.Color(0xFF69DCC7)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent,
            onPrimary = androidx.compose.ui.graphics.Color(0xFF10172B),
            secondary = mint,
            background = bg,
            surface = panel,
            surfaceVariant = androidx.compose.ui.graphics.Color(0xFF202B42),
            primaryContainer = androidx.compose.ui.graphics.Color(0xFF26345A),
            onSurface = ink,
            onBackground = ink,
            onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFD0D8EB)
        )
    ) {
        Scaffold(
            containerColor = bg,
            topBar = {
                Surface(color = bg, shadowElevation = 0.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(15.dp),
                            color = androidx.compose.ui.graphics.Color(0xFF26345A)
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, tint = accent, modifier = Modifier.padding(11.dp).size(23.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("МОЙ ИИ", style = MaterialTheme.typography.titleLarge, color = ink)
                            Text("Твой личный помощник", style = MaterialTheme.typography.labelMedium, color = muted)
                        }
                        IconButton(onClick = { tab = 5 }) {
                            Icon(Icons.Default.Settings, "Настройки", tint = muted)
                        }
                    }
                }
            },
            bottomBar = {
                NavigationBar(
                    containerColor = androidx.compose.ui.graphics.Color(0xFF11192A),
                    contentColor = muted,
                    tonalElevation = 8.dp
                ) {
                    val labels = listOf("Чат", "Цели", "Задачи", "Финансы", "День", "Ещё")
                    val icons = listOf(Icons.Default.Chat, Icons.Default.Flag, Icons.Default.CheckCircle, Icons.Default.AccountBalanceWallet, Icons.Default.Favorite, Icons.Default.MoreHoriz)
                    labels.forEachIndexed { index, label ->
                        NavigationBarItem(
                            selected = tab == index,
                            onClick = { tab = index },
                            icon = { Icon(icons[index], null, modifier = Modifier.size(21.dp)) },
                            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = accent,
                                selectedTextColor = accent,
                                indicatorColor = androidx.compose.ui.graphics.Color(0xFF26345A),
                                unselectedIconColor = muted,
                                unselectedTextColor = muted
                            )
                        )
                    }
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
            ) {
                when (tab) {
                    0 -> {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = if (apiKey.isNotBlank() && model.isNotBlank()) androidx.compose.ui.graphics.Color(0xFF173B39) else androidx.compose.ui.graphics.Color(0xFF332B20)
                            ) {
                                Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Circle, null, modifier = Modifier.size(7.dp), tint = if (apiKey.isNotBlank() && model.isNotBlank()) mint else androidx.compose.ui.graphics.Color(0xFFFFC078))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (apiKey.isNotBlank() && model.isNotBlank()) "Pemius настроен" else "API не подключён", style = MaterialTheme.typography.labelSmall, color = ink)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Text(status, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1)
                        }
                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (history.isEmpty()) {
                                item {
                                    Card(
                                        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                                        shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
                                        colors = CardDefaults.cardColors(containerColor = panel)
                                    ) {
                                        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Surface(
                                                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                                                color = androidx.compose.ui.graphics.Color(0xFF26345A)
                                            ) {
                                                Icon(Icons.Default.AutoAwesome, null, tint = accent, modifier = Modifier.padding(13.dp).size(28.dp))
                                            }
                                            Text("Рад знакомству!", style = MaterialTheme.typography.headlineSmall, color = ink)
                                            Text(
                                                "Я — твой личный ИИ-помощник. Буду помогать разбираться в мыслях, двигаться к целям и замечать твой прогресс.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = muted
                                            )
                                            Text("С чего хочешь начать?", style = MaterialTheme.typography.titleMedium, color = mint)
                                        }
                                    }
                                }
                            }
                            itemsIndexed(history) { _, line ->
                                val isUser = line.role == "user"
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                                    verticalAlignment = Alignment.Bottom
                                ) {
                                    if (!isUser) {
                                        Surface(
                                            shape = androidx.compose.foundation.shape.CircleShape,
                                            color = androidx.compose.ui.graphics.Color(0xFF26345A)
                                        ) {
                                            Icon(Icons.Default.AutoAwesome, null, tint = accent, modifier = Modifier.padding(8.dp).size(18.dp))
                                        }
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(0.86f),
                                        shape = androidx.compose.foundation.shape.RoundedCornerShape(
                                            topStart = 21.dp, topEnd = 21.dp,
                                            bottomEnd = if (isUser) 6.dp else 21.dp,
                                            bottomStart = if (isUser) 21.dp else 6.dp
                                        ),
                                        color = if (isUser) androidx.compose.ui.graphics.Color(0xFF29385F) else panel,
                                        tonalElevation = if (isUser) 1.dp else 0.dp
                                    ) {
                                        Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                                            Text(
                                                if (isUser) "ТЫ" else "МОЙ ИИ",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isUser) androidx.compose.ui.graphics.Color(0xFFB8C6FF) else mint
                                            )
                                            Spacer(Modifier.height(5.dp))
                                            Text(line.text, style = MaterialTheme.typography.bodyMedium, color = ink)
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                                IconButton(
                                                    onClick = {
                                                        clipboardManager.setText(AnnotatedString(line.text))
                                                        status = "Сообщение скопировано."
                                                    },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Default.ContentCopy,
                                                        contentDescription = "Копировать сообщение",
                                                        tint = muted,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (isUser) Spacer(Modifier.width(4.dp))
                                }
                            }
                            if (busy) {
                                item {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = androidx.compose.ui.graphics.Color(0xFF26345A)) {
                                            Icon(Icons.Default.AutoAwesome, null, tint = accent, modifier = Modifier.padding(8.dp).size(18.dp))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text("МОЙ ИИ думает…", color = muted, style = MaterialTheme.typography.bodySmall)
                                        Spacer(Modifier.width(12.dp))
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = mint)
                                    }
                                }
                            }
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            color = panel,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFF2A3650)),
                            shadowElevation = 5.dp
                        ) {
                            Row(
                                Modifier.padding(start = 14.dp, end = 7.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = input,
                                    onValueChange = { input = it },
                                    modifier = Modifier.weight(1f),
                                    placeholder = { Text("Напиши сообщение…", color = muted) },
                                    maxLines = 4,
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                        unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                        focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                        unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                        cursorColor = accent
                                    )
                                )
                                IconButton(onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                                    Icon(Icons.Default.Mic, "Голосовой ввод", tint = mint)
                                }
                                IconButton(
                                    onClick = { sendMessage() },
                                    enabled = !busy && input.isNotBlank(),
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Surface(
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        color = if (!busy && input.isNotBlank()) accent else androidx.compose.ui.graphics.Color(0xFF35415A)
                                    ) {
                                        Icon(Icons.Default.Send, "Отправить", tint = androidx.compose.ui.graphics.Color(0xFF10172B), modifier = Modifier.padding(12.dp).size(21.dp))
                                    }
                                }
                            }
                        }
                    }
                    1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Мои цели", style = MaterialTheme.typography.headlineSmall, color = ink)
                        Text("Большие направления, к которым ты хочешь прийти.", color = muted)
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(goalsInput, { goalsInput = it }, Modifier.fillMaxWidth(), label = { Text("Новая цель") }, leadingIcon = { Icon(Icons.Default.Flag, null) })
                                Button(onClick = { if (goalsInput.isNotBlank()) { goalItems.add(goalsInput.trim()); goalsInput = ""; saveList("goals", goalItems) } }, modifier = Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)) {
                                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Добавить цель")
                                }
                            }
                        }
                        goalItems.forEachIndexed { i, g ->
                            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
                                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Flag, null, tint = accent); Spacer(Modifier.width(12.dp)); Text(g, Modifier.weight(1f), color = ink)
                                    IconButton(onClick = { goalItems.removeAt(i); saveList("goals", goalItems) }) { Icon(Icons.Default.Delete, "Удалить", tint = muted) }
                                }
                            }
                        }
                    }
                    2 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Задачи и ближайшие шаги", style = MaterialTheme.typography.headlineSmall, color = ink)
                        Text("Маленькие действия превращают планы в результат.", color = muted)
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(taskInput, { taskInput = it }, Modifier.fillMaxWidth(), label = { Text("Что нужно сделать?") }, leadingIcon = { Icon(Icons.Default.CheckCircle, null) })
                                Button(onClick = { if (taskInput.isNotBlank()) { taskItems.add(taskInput.trim()); taskInput = ""; saveList("tasks", taskItems) } }, modifier = Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)) {
                                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Добавить задачу")
                                }
                            }
                        }
                        taskItems.forEachIndexed { i, t ->
                            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
                                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.RadioButtonUnchecked, null, tint = mint); Spacer(Modifier.width(12.dp)); Text(t, Modifier.weight(1f), color = ink)
                                    IconButton(onClick = { taskItems.removeAt(i); saveList("tasks", taskItems) }) { Icon(Icons.Default.CheckCircle, "Выполнено", tint = mint) }
                                }
                            }
                        }
                    }
                    3 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Финансы", style = MaterialTheme.typography.headlineSmall, color = ink)
                        Text("Личный учёт доходов и расходов.", color = muted)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(selected = financeKind == "Доход", onClick = { financeKind = "Доход" }, label = { Text("Доход") }, leadingIcon = { Icon(Icons.Default.TrendingUp, null) })
                            Spacer(Modifier.width(8.dp))
                            FilterChip(selected = financeKind == "Расход", onClick = { financeKind = "Расход" }, label = { Text("Расход") }, leadingIcon = { Icon(Icons.Default.TrendingDown, null) })
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(amountDraft, { amountDraft = it }, Modifier.fillMaxWidth(), label = { Text("Сумма в ₽") }, leadingIcon = { Icon(Icons.Default.CurrencyRuble, null) })
                                OutlinedTextField(financeDraft, { financeDraft = it }, Modifier.fillMaxWidth(), label = { Text("За что?") })
                                Button(onClick = {
                                    val v = amountDraft.replace(",", ".").toDoubleOrNull()
                                    if (v != null && v > 0) { val signed = if (financeKind == "Доход") v else -v; financeItems.add("${if (signed > 0) "+" else ""}${"%.2f".format(Locale.US, signed)} ₽ — ${financeDraft.ifBlank { financeKind }}"); saveList("finance_items", financeItems); amountDraft = ""; financeDraft = "" }
                                }, modifier = Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)) { Text("Добавить операцию") }
                            }
                        }
                        val balance = financeItems.sumOf { it.substringBefore(" ₽").replace(",", ".").toDoubleOrNull() ?: 0.0 }
                        Card(colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF173B39)), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(18.dp)) {
                                Text("Баланс записей", color = mint, style = MaterialTheme.typography.labelLarge)
                                Text("${"%.2f".format(Locale("ru", "RU"), balance)} ₽", color = ink, style = MaterialTheme.typography.headlineMedium)
                            }
                        }
                        financeItems.forEachIndexed { i, item ->
                            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
                                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(item, Modifier.weight(1f), color = ink); IconButton(onClick = { financeItems.removeAt(i); saveList("finance_items", financeItems) }) { Icon(Icons.Default.Delete, "Удалить", tint = muted) }
                                }
                            }
                        }
                        OutlinedTextField(financeNote, { financeNote = it }, Modifier.fillMaxWidth().height(110.dp), label = { Text("Финансовые цели и пояснения") })
                        Button(onClick = { savePersonalData() }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                    4 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Ежедневная сверка", style = MaterialTheme.typography.headlineSmall, color = ink)
                        Text("Место, где можно спокойно разобрать свой день.", color = muted)
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(journalDraft, { journalDraft = it }, Modifier.fillMaxWidth().height(150.dp), label = { Text("Как прошёл день? Что получилось? Что было трудно?") })
                                Button(onClick = { if (journalDraft.isNotBlank()) { val stamp = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru")).format(Date()); journal = "$journal\n$stamp: ${journalDraft.trim()}".trim(); prefs.edit().putString("journal", journal).apply(); journalDraft = ""; status = "Запись дня сохранена." } }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить запись дня") }
                            }
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Напоминание каждый день", style = MaterialTheme.typography.titleMedium, color = ink)
                                Row(verticalAlignment = Alignment.CenterVertically) { Text("Напоминать вечером", Modifier.weight(1f), color = ink); Switch(reminderEnabled, { reminderEnabled = it; prefs.edit().putBoolean("reminder_enabled", it).apply(); context.getSharedPreferences("moi_reminder", Context.MODE_PRIVATE).edit().putBoolean("enabled", it).putString("time", reminderTime).apply(); if (it) { if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else DailyReminderReceiver.scheduleNext(context, reminderTime) } else DailyReminderReceiver.cancel(context) }) }
                                OutlinedTextField(reminderTime, { reminderTime = it.filter { c -> c.isDigit() || c == ':' }.take(5) }, Modifier.fillMaxWidth(), label = { Text("Время (ЧЧ:ММ)") }, singleLine = true)
                                Button(onClick = { if (reminderTime.matches(Regex("([01]?[0-9]|2[0-3]):[0-5][0-9]"))) { prefs.edit().putString("reminder_time", reminderTime).apply(); context.getSharedPreferences("moi_reminder", Context.MODE_PRIVATE).edit().putString("time", reminderTime).apply(); if (reminderEnabled) DailyReminderReceiver.scheduleNext(context, reminderTime); status = "Время напоминания сохранено." } else status = "Введи время в формате ЧЧ:ММ." }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить время") }
                            }
                        }
                        Text("Android может немного сдвигать время доставки. После перезагрузки телефона напоминание восстанавливается автоматически.", color = muted, style = MaterialTheme.typography.bodySmall)
                    }
                    5 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Настройки и развитие", style = MaterialTheme.typography.headlineSmall, color = ink)
                        Text("Память, подключение и качество помощи.", color = muted)
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Psychology, null, tint = accent); Spacer(Modifier.width(9.dp)); Text("Долговременная память", style = MaterialTheme.typography.titleMedium, color = ink) }
                                Text("Память хранится локально на телефоне. Её можно просматривать и редактировать.", color = muted, style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(memoryDraft, { memoryDraft = it }, Modifier.fillMaxWidth().height(160.dp), label = { Text("Что помощнику важно помнить") })
                                Button(onClick = { savePersonalData() }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить память") }
                                OutlinedButton(onClick = { memoryDraft = ""; memory = ""; prefs.edit().remove("memory").apply(); status = "Локальная память очищена." }, modifier = Modifier.fillMaxWidth()) { Text("Очистить память") }
                            }
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Insights, null, tint = mint); Spacer(Modifier.width(9.dp)); Text("Анализ личного прогресса", style = MaterialTheme.typography.titleMedium, color = ink) }
                                Text("Сопоставляет цели, задачи, дневник и записи о финансах.", color = muted, style = MaterialTheme.typography.bodySmall)
                                Button(onClick = { runProgressReview() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Проанализировать прогресс") }
                                if (progressReport.isNotBlank()) Text(progressReport, color = ink)
                            }
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.AutoFixHigh, null, tint = accent); Spacer(Modifier.width(9.dp)); Text("Самопроверка ИИ", style = MaterialTheme.typography.titleMedium, color = ink) }
                                Text("Помощник ищет слабые места в собственной работе и сохраняет рекомендации для следующих ответов.", color = muted, style = MaterialTheme.typography.bodySmall)
                                Button(onClick = { runSelfAudit() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Выполняется…" else "Проверить качество помощи") }
                                if (selfAudit.isNotBlank()) Text(selfAudit, color = ink)
                            }
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Code, null, tint = mint); Spacer(Modifier.width(9.dp)); Text("Автономный разработчик — GitHub", style = MaterialTheme.typography.titleMedium, color = ink) }
                                Text("Отдельный токен GitHub хранится в зашифрованном хранилище Android и не отправляется в чат.", color = muted, style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(githubTokenDraft, { githubTokenDraft = it }, Modifier.fillMaxWidth(), label = { Text("GitHub token") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                                Button(onClick = {
                                    val candidate = githubTokenDraft.trim()
                                    if (candidate.isBlank()) status = "Вставь GitHub-токен в это поле."
                                    else if (!busy) {
                                        busy = true
                                        scope.launch {
                                            try {
                                                val info = withContext(Dispatchers.IO) { GitHubWorkspaceClient(candidate).checkRepositoryAccess("rozamambetova06-afk/Koks") }
                                                SecureGitHubTokenStore.save(context, candidate)
                                                status = "GitHub подключён: " + info.optString("full_name") + ". Чтение подтверждено. Для записи нужны Contents, Actions и Pull requests: Read and write."
                                            } catch (e: Exception) { status = "Не удалось подключить GitHub: " + (e.message ?: "проверь права токена") }
                                            finally { busy = false }
                                        }
                                    }
                                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Проверяю доступ…" else "Проверить и подключить GitHub") }
                                OutlinedButton(onClick = { SecureGitHubTokenStore.clear(context); githubTokenDraft = ""; status = "GitHub отключён на этом телефоне." }, modifier = Modifier.fillMaxWidth()) { Text("Отключить GitHub") }
                                Text("Нужны права репозитория: Contents (read/write), Actions (read/write), Pull requests (read/write), Metadata (read). Не присылай токен в чат.", color = muted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Cloud, null, tint = accent); Spacer(Modifier.width(9.dp)); Text("Подключение Pemius API", style = MaterialTheme.typography.titleMedium, color = ink) }
                                OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth(), label = { Text("API-ключ") }, singleLine = true)
                                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Название модели") }, singleLine = true)
                                OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(), label = { Text("Адрес API") }, singleLine = true)
                                Row(verticalAlignment = Alignment.CenterVertically) { Text("Озвучивать ответы", Modifier.weight(1f), color = ink); Switch(speak, { speak = it }) }
                                Row(verticalAlignment = Alignment.CenterVertically) { Text("Автоматически обновлять память", Modifier.weight(1f), color = ink); Switch(autoMemory, { autoMemory = it }) }
                                Button(onClick = { prefs.edit().putString("api_key", apiKey.trim()).putString("model", model.trim()).putString("endpoint", endpoint.trim()).putBoolean("speak", speak).putBoolean("auto_memory", autoMemory).apply(); status = "Настройки Pemius сохранены." }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить настройки API") }
                                Text("Ключ хранится в зашифрованном хранилище Android. Не вставляй его в сообщения и не публикуй.", color = muted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.BugReport, null, tint = accent)
                                    Spacer(Modifier.width(9.dp))
                                    Text("Диагностика сбоев", style = MaterialTheme.typography.titleMedium, color = ink)
                                }
                                Text("МОЙ ИИ автоматически сохраняет причину ошибки, технический код и понятную рекомендацию. API-ключи в отчёт не включаются.", color = muted, style = MaterialTheme.typography.bodySmall)
                                if (diagnosticReport.isNotBlank()) {
                                    Text(diagnosticReport, color = ink, style = MaterialTheme.typography.bodySmall)
                                    OutlinedButton(onClick = {
                                        clipboardManager.setText(AnnotatedString(diagnosticReport))
                                        status = "Отчёт диагностики скопирован."
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.ContentCopy, null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Скопировать отчёт для поддержки")
                                    }
                                    OutlinedButton(onClick = {
                                        diagnosticReport = ""
                                        prefs.edit().remove("last_diagnostic").apply()
                                        status = "Отчёт диагностики очищен."
                                    }, modifier = Modifier.fillMaxWidth()) { Text("Очистить отчёт") }
                                } else {
                                    Text("Сбоев пока не записано. При следующей ошибке отчёт появится здесь автоматически.", color = muted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
