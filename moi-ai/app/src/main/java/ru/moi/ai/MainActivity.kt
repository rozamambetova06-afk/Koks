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
import androidx.compose.ui.unit.dp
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
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "https://api.pemius.com/v1/chat/completions") ?: "") }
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
                .header("Content-Type","application/json").post(body.toString().toRequestBody("application/json".toMediaType())).build()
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
                val answer=askModel(system,question,true)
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
                status="Ответ получен. История сохранена."
            } catch(e:Exception) {
                history.add(ChatLine("assistant","Не удалось получить ответ: ${e.message ?: "ошибка соединения"}")); saveHistory()
                status="Проверь Pemius, интернет, название модели и адрес API."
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
    MaterialTheme(colorScheme=darkColorScheme(primary=androidx.compose.ui.graphics.Color(0xFF82B1FF),secondary=androidx.compose.ui.graphics.Color(0xFF80CBC4),surface=androidx.compose.ui.graphics.Color(0xFF171B22),background=androidx.compose.ui.graphics.Color(0xFF101319))) {
        Scaffold(
            topBar={ TopAppBar(title={ Text("МОЙ ИИ") }, actions={ IconButton(onClick={tab=5}) { Icon(Icons.Default.Settings,"Настройки") } }) },
            bottomBar={
                NavigationBar {
                    val labels=listOf("Чат","Цели","Задачи","Финансы","День","Ещё")
                    val icons=listOf(Icons.Default.Chat,Icons.Default.Flag,Icons.Default.CheckCircle,Icons.Default.AccountBalanceWallet,Icons.Default.Favorite,Icons.Default.MoreHoriz)
                    labels.forEachIndexed { index,label -> NavigationBarItem(selected=tab==index,onClick={tab=index},icon={Icon(icons[index],null)},label={Text(label)}) }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(12.dp)) {
                Text(status,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(6.dp))
                when(tab) {
                    0 -> {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            if(history.isEmpty()) item { Card { Column(Modifier.padding(16.dp)) { Text("Я — твой личный помощник.",style=MaterialTheme.typography.titleLarge); Text("Начнём с главного: что ты хочешь изменить или улучшить в своей жизни?") } } }
                            itemsIndexed(history) { _,line -> Card(Modifier.fillMaxWidth().padding(vertical=4.dp),colors=CardDefaults.cardColors(containerColor=if(line.role=="user") MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) { Column(Modifier.padding(12.dp)) { Text(if(line.role=="user") "Ты" else "МОЙ ИИ",style=MaterialTheme.typography.labelMedium); Text(line.text) } } }
                            if(busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            OutlinedTextField(input,{input=it},Modifier.weight(1f),placeholder={Text("Напиши или скажи…")},maxLines=4)
                            IconButton(onClick={permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)}) { Icon(Icons.Default.Mic,"Голосовой ввод") }
                            IconButton(onClick={sendMessage()},enabled=!busy) { Icon(Icons.Default.Send,"Отправить") }
                        }
                    }
                    1 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Мои цели",style=MaterialTheme.typography.titleLarge)
                        Text("Добавляй направления, к которым хочешь прийти. Помощник будет учитывать их в беседах.")
                        OutlinedTextField(goalsInput,{goalsInput=it},Modifier.fillMaxWidth(),label={Text("Новая цель")})
                        Button(onClick={if(goalsInput.isNotBlank()){goalItems.add(goalsInput.trim());goalsInput="";saveList("goals",goalItems)}}) { Text("Добавить цель") }
                        goalItems.forEachIndexed { i,g -> Row(verticalAlignment=Alignment.CenterVertically) { Text(g,Modifier.weight(1f)); IconButton(onClick={goalItems.removeAt(i);saveList("goals",goalItems)}) { Icon(Icons.Default.Delete,"Удалить") } } }
                    }
                    2 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Задачи и ближайшие шаги",style=MaterialTheme.typography.titleLarge)
                        OutlinedTextField(taskInput,{taskInput=it},Modifier.fillMaxWidth(),label={Text("Что нужно сделать?")})
                        Button(onClick={if(taskInput.isNotBlank()){taskItems.add(taskInput.trim());taskInput="";saveList("tasks",taskItems)}}) { Text("Добавить задачу") }
                        taskItems.forEachIndexed { i,t -> Row(verticalAlignment=Alignment.CenterVertically) { Text(t,Modifier.weight(1f)); IconButton(onClick={taskItems.removeAt(i);saveList("tasks",taskItems)}) { Icon(Icons.Default.Check,"Выполнено / удалить") } } }
                        Text("Отмечай выполненное нажатием на галочку. Удалённые задачи исчезают из списка.",style=MaterialTheme.typography.bodySmall)
                    }
                    3 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Финансы",style=MaterialTheme.typography.titleLarge)
                        Text("Вводи доходы положительной суммой, расходы — отрицательной. Это личный учёт, не банковское подключение.")
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            FilterChip(selected=financeKind=="Доход",onClick={financeKind="Доход"},label={Text("Доход")})
                            Spacer(Modifier.width(8.dp))
                            FilterChip(selected=financeKind=="Расход",onClick={financeKind="Расход"},label={Text("Расход")})
                        }
                        OutlinedTextField(amountDraft,{amountDraft=it},Modifier.fillMaxWidth(),label={Text("Сумма в ₽")})
                        OutlinedTextField(financeDraft,{financeDraft=it},Modifier.fillMaxWidth(),label={Text("За что?")})
                        Button(onClick={
                            val v=amountDraft.replace(",",".").toDoubleOrNull()
                            if(v!=null && v>0) { val signed=if(financeKind=="Доход") v else -v; financeItems.add("${if(signed>0) "+" else ""}${"%.2f".format(Locale.US,signed)} ₽ — ${financeDraft.ifBlank { financeKind }}");saveList("finance_items",financeItems);amountDraft="";financeDraft="" }
                        }) { Text("Добавить операцию") }
                        val balance=financeItems.sumOf { it.substringBefore(" ₽").replace(",",".").toDoubleOrNull() ?: 0.0 }
                        Text("Баланс записей: ${"%.2f".format(Locale("ru","RU"),balance)} ₽",style=MaterialTheme.typography.titleMedium)
                        financeItems.forEachIndexed { i,item -> Row(verticalAlignment=Alignment.CenterVertically) { Text(item,Modifier.weight(1f)); IconButton(onClick={financeItems.removeAt(i);saveList("finance_items",financeItems)}) { Icon(Icons.Default.Delete,"Удалить запись") } } }
                        OutlinedTextField(financeNote,{financeNote=it},Modifier.fillMaxWidth().height(100.dp),label={Text("Финансовые цели и пояснения")})
                        Button(onClick={savePersonalData()}) { Text("Сохранить финансовый контекст") }
                    }
                    4 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Ежедневная сверка",style=MaterialTheme.typography.titleLarge)
                        Text("Не нужно писать красиво. Просто отметь, что произошло и как ты себя чувствуешь.")
                        OutlinedTextField(journalDraft,{journalDraft=it},Modifier.fillMaxWidth().height(150.dp),label={Text("Как прошёл день? Что получилось? Что было трудно?")})
                        Button(onClick={if(journalDraft.isNotBlank()){val stamp=SimpleDateFormat("dd.MM.yyyy HH:mm",Locale("ru")).format(Date());journal="$journal\n$stamp: ${journalDraft.trim()}".trim();prefs.edit().putString("journal",journal).apply();journalDraft="";status="Запись дня сохранена."}}) { Text("Сохранить запись дня") }
                        Spacer(Modifier.height(12.dp))
                        Text("Напоминание каждый день",style=MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment=Alignment.CenterVertically) { Text("Напоминать вечером",Modifier.weight(1f)); Switch(reminderEnabled,{reminderEnabled=it;prefs.edit().putBoolean("reminder_enabled",it).apply();context.getSharedPreferences("moi_reminder",Context.MODE_PRIVATE).edit().putBoolean("enabled",it).putString("time",reminderTime).apply();if(it){if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else DailyReminderReceiver.scheduleNext(context,reminderTime)}else DailyReminderReceiver.cancel(context)}) }
                        OutlinedTextField(reminderTime,{reminderTime=it.filter { c -> c.isDigit() || c==':' }.take(5)},Modifier.fillMaxWidth(),label={Text("Время (ЧЧ:ММ), например 21:00")},singleLine=true)
                        Button(onClick={if(reminderTime.matches(Regex("([01]?[0-9]|2[0-3]):[0-5][0-9]"))){prefs.edit().putString("reminder_time",reminderTime).apply();context.getSharedPreferences("moi_reminder",Context.MODE_PRIVATE).edit().putString("time",reminderTime).apply();if(reminderEnabled)DailyReminderReceiver.scheduleNext(context,reminderTime);status="Время напоминания сохранено."}else status="Введи время в формате ЧЧ:ММ."}) { Text("Сохранить время") }
                        Text("Android может немного сдвигать время доставки для экономии батареи. После перезагрузки телефона напоминание восстанавливается автоматически.",style=MaterialTheme.typography.bodySmall)
                    }
                    5 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Память и развитие помощника",style=MaterialTheme.typography.titleLarge)
                        Text("Память хранится локально на телефоне. Ты можешь просматривать, редактировать и удалять её.")
                        OutlinedTextField(memoryDraft,{memoryDraft=it},Modifier.fillMaxWidth().height(180.dp),label={Text("Долговременная память")})
                        Button(onClick={savePersonalData()},modifier=Modifier.fillMaxWidth()) { Text("Сохранить память") }
                        OutlinedButton(onClick={memoryDraft="";memory="";prefs.edit().remove("memory").apply();status="Локальная память очищена."},modifier=Modifier.fillMaxWidth()) { Text("Очистить память") }
                        Spacer(Modifier.height(14.dp))
                        Text("Анализ личного прогресса",style=MaterialTheme.typography.titleMedium)
                        Text("Сопоставляет цели, задачи, дневник и записи о финансах, чтобы предложить приоритеты.")
                        Button(onClick={runProgressReview()},enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text("Проанализировать мой прогресс") }
                        if(progressReport.isNotBlank()) Card(Modifier.fillMaxWidth().padding(top=8.dp)) { Text(progressReport,Modifier.padding(12.dp)) }
                        Spacer(Modifier.height(16.dp))
                        Text("Самопроверка ИИ",style=MaterialTheme.typography.titleMedium)
                        Text("Помощник анализирует качество своей помощи, выявляет пробелы контекста и предлагает, что улучшить. Это анализ, а не автоматическое переобучение модели.")
                        Button(onClick={runSelfAudit()},enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text(if(busy) "Выполняется…" else "Проверить качество моей помощи") }
                        if(selfAudit.isNotBlank()) Card(Modifier.fillMaxWidth().padding(top=8.dp)) { Text(selfAudit,Modifier.padding(12.dp)) }
                        Spacer(Modifier.height(12.dp))
                        Text("Подключение Pemius API",style=MaterialTheme.typography.titleMedium)
                        OutlinedTextField(apiKey,{apiKey=it},Modifier.fillMaxWidth(),label={Text("API-ключ")},singleLine=true)
                        OutlinedTextField(model,{model=it},Modifier.fillMaxWidth(),label={Text("Название модели")},singleLine=true)
                        OutlinedTextField(endpoint,{endpoint=it},Modifier.fillMaxWidth(),label={Text("Адрес API")},singleLine=true)
                        Row(verticalAlignment=Alignment.CenterVertically) { Text("Озвучивать ответы",Modifier.weight(1f)); Switch(speak,{speak=it}) }
                        Row(verticalAlignment=Alignment.CenterVertically) { Text("Автоматически обновлять память",Modifier.weight(1f)); Switch(autoMemory,{autoMemory=it}) }
                        Button(onClick={prefs.edit().putString("api_key",apiKey.trim()).putString("model",model.trim()).putString("endpoint",endpoint.trim()).putBoolean("speak",speak).putBoolean("auto_memory",autoMemory).apply();status="Настройки Pemius сохранены."},modifier=Modifier.fillMaxWidth()) { Text("Сохранить настройки API") }
                        Text("Ключ хранится в зашифрованном хранилище Android. Не вставляй его в сообщения и не публикуй.",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
