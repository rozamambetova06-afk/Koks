package ru.vasyok.app

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.*
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private val prefs by lazy { getSharedPreferences("absolute_local", MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var send: Button
    private lateinit var status: TextView
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    private val speechRequestCode = 731
    private var pendingMicPermission = false
    private var localModel: LlamaModel? = null
    private var downloadReceiverRegistered = false
    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val id = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
            if (id == prefs.getLong("model_download_id", -2L)) handleDownloadResult(id)
        }
    }
    private val downloadedModelFile: File by lazy {
        File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, modelFile.name)
    }
    private val history = JSONArray()
    private val bg = Color.rgb(13, 18, 29)
    private val panel = Color.rgb(24, 32, 47)
    private val botBubble = Color.rgb(31, 42, 59)
    private val userBubble = Color.rgb(34, 76, 112)
    private val accent = Color.rgb(115, 177, 255)
    private val primaryText = Color.rgb(239, 244, 252)
    private val secondaryText = Color.rgb(157, 174, 197)

    private val modelFile: File by lazy {
        File(File(filesDir, "models"), "qwen2.5-0.5b-instruct-q4_k_m.gguf")
    }
    private val modelUrl = "https://huggingface.co/bartowski/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q4_K_M.gguf"
    private val modelSha256 = "6eb923e7d26e9cea28811e1a8e852009b21242fb157b26149d3b188f3a8c8653"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        showChat()
        restoreHistory()
        registerDownloadReceiver()
        when {
            SecureApiKeyStore.read(this).isNotBlank() -> setStatus("Облачный мозг Pemius подключён • можно общаться")
            modelFile.exists() && modelFile.length() > 300_000_000L -> loadLocalModel()
            downloadedModelFile.exists() && downloadedModelFile.length() > 300_000_000L -> verifyAndInstallDownloadedModel()
            prefs.contains("model_download_id") -> refreshDownloadStatus()
            else -> setStatus("Подключи Pemius API в настройках или используй локальную модель.")
        }
    }

    override fun onInit(result: Int) {
        if (result == TextToSpeech.SUCCESS) {
            val language = tts.setLanguage(Locale("ru", "RU"))
            ttsReady = language != TextToSpeech.LANG_MISSING_DATA && language != TextToSpeech.LANG_NOT_SUPPORTED
            tts.setSpeechRate(0.91f)
            prefs.edit().putBoolean("auto_speak", true).apply()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun showChat() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(label("Абсолют", 23f, primaryText, true))
        brand.addView(label("личный ИИ • голосовой режим", 11f, secondaryText))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        val settings = Button(this).apply {
            text = "⚙"
            isAllCaps = false
            setOnClickListener { showInfo() }
        }
        header.addView(settings)
        root.addView(header)
        status = label("Подготовка локальной нейросети…", 12f, accent)
        status.setPadding(dp(5), dp(5), dp(5), dp(8))
        root.addView(status)
        val scroll = ScrollView(this)
        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(8))
        }
        scroll.addView(messages)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), dp(5), dp(5), dp(5))
            setBackgroundColor(panel)
        }
        input = EditText(this).apply {
            hint = "Напиши Абсолюту…"
            textSize = 15f
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            minLines = 1
            maxLines = 4
            background = null
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        val mic = Button(this).apply {
            text = "🎙"
            textSize = 19f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(65, 83, 112))
            contentDescription = "Говорить с Абсолютом"
            setOnClickListener { startVoiceInput() }
        }
        send = Button(this).apply {
            text = "➤"
            textSize = 19f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(48, 112, 184))
            setOnClickListener { sendMessage() }
        }
        bottom.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(mic, LinearLayout.LayoutParams(dp(52), dp(46)))
        bottom.addView(send, LinearLayout.LayoutParams(dp(52), dp(46)))
        root.addView(bottom)
        setContentView(root)
        addMessage("Абсолют", "Я — локальная версия Абсолюта. Моя модель работает прямо на телефоне; после загрузки файла интернет для ответов не нужен.")
    }

    private fun addMessage(who: String, body: String): TextView {
        val isUser = who == "Ты"
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(8))
            setBackgroundColor(if (isUser) userBubble else botBubble)
        }
        wrap.addView(label(who, 11f, if (isUser) Color.rgb(190, 222, 255) else accent, true))
        val content = TextView(this).apply {
            text = body
            textSize = 15.5f
            setTextColor(primaryText)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(3), 0, 0)
            setTextIsSelectable(true)
        }
        wrap.addView(content)
        if (!isUser) {
            val speak = label("▶  Озвучить", 12f, accent)
            speak.setPadding(0, dp(7), 0, 0)
            speak.setOnClickListener { speakText(body) }
            wrap.addView(speak)
        }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, dp(4), 0, dp(4))
        messages.addView(wrap, lp)
        return content
    }

    private fun startVoiceInput() {
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingMicPermission = true
            androidx.core.app.ActivityCompat.requestPermissions(
                this, arrayOf(android.Manifest.permission.RECORD_AUDIO), speechRequestCode
            )
            return
        }
        launchSpeechRecognizer()
    }

    private fun launchSpeechRecognizer() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите с Абсолютом")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            startActivityForResult(intent, speechRequestCode)
        } catch (_: Exception) {
            Toast.makeText(this, "Не найден сервис распознавания речи. Проверьте голосовой ввод Google.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == speechRequestCode) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted && pendingMicPermission) launchSpeechRecognizer()
            else Toast.makeText(this, "Для голосового общения нужен доступ к микрофону.", Toast.LENGTH_LONG).show()
            pendingMicPermission = false
        }
    }

    @Deprecated("Deprecated in Android, retained for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == speechRequestCode && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrBlank()) {
                input.setText(spoken)
                sendMessage()
            }
        }
    }

    private fun speakText(text: String) {
        if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "absolute_reply")
        else Toast.makeText(this, "На телефоне не найден русский голос TTS.", Toast.LENGTH_LONG).show()
    }

    private fun setStatus(text: String) {
        if (::status.isInitialized) status.text = text
    }

    private fun registerDownloadReceiver() {
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(downloadReceiver, filter)
        }
        downloadReceiverRegistered = true
    }

    private fun downloadAndLoadModel() {
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val existingId = prefs.getLong("model_download_id", -1L)
        if (existingId != -1L) {
            manager.query(DownloadManager.Query().setFilterById(existingId))?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    if (state == DownloadManager.STATUS_PENDING || state == DownloadManager.STATUS_RUNNING || state == DownloadManager.STATUS_PAUSED) {
                        setStatus("Загрузка модели уже идёт в фоне. Можно свернуть Абсолют.")
                        return
                    }
                }
            }
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Скачать нейросеть?")
            .setMessage("Размер около 398 МБ. Разрешить загрузку через мобильный интернет? Android продолжит её в фоне, даже если свернуть приложение. Возможен расход мобильного трафика.")
            .setNegativeButton("Позже", null)
            .setPositiveButton("Скачать") { _, _ ->
                try {
                    if (downloadedModelFile.exists()) downloadedModelFile.delete()
                    val request = DownloadManager.Request(Uri.parse(modelUrl))
                        .setTitle("Абсолют — загрузка нейросети")
                        .setDescription("Загружается модель Qwen (~398 МБ). Загрузка продолжится в фоне.")
                        .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE)
                        .setAllowedOverMetered(true)
                        .setAllowedOverRoaming(false)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, modelFile.name)
                    val id = manager.enqueue(request)
                    prefs.edit().putLong("model_download_id", id).apply()
                    setStatus("Загрузка началась. Можно свернуть приложение — Android продолжит её в фоне.")
                    send.isEnabled = true
                } catch (e: Exception) {
                    setStatus("Не удалось начать загрузку: ${e.message ?: "ошибка"}")
                }
            }
            .show()
    }

    private fun refreshDownloadStatus() {
        val id = prefs.getLong("model_download_id", -1L)
        if (id == -1L) {
            setStatus("Нажми отправить сообщение, чтобы скачать модель (~398 МБ).")
            return
        }
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) {
                prefs.edit().remove("model_download_id").apply()
                setStatus("Загрузка не найдена. Нажми отправить сообщение, чтобы начать заново.")
                return
            }
            when (cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_SUCCESSFUL -> verifyAndInstallDownloadedModel()
                DownloadManager.STATUS_FAILED -> {
                    val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    prefs.edit().remove("model_download_id").apply()
                    setStatus("Загрузка не удалась (код $reason). Нажми отправить сообщение для повтора.")
                }
                DownloadManager.STATUS_PAUSED -> setStatus("Загрузка приостановлена Android. Она продолжится, когда сеть станет доступна.")
                else -> setStatus("Нейросеть загружается в фоне. Следи за уведомлением Android.")
            }
        }
    }

    private fun handleDownloadResult(id: Long) {
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return
            when (cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_SUCCESSFUL -> verifyAndInstallDownloadedModel()
                DownloadManager.STATUS_FAILED -> {
                    val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    prefs.edit().remove("model_download_id").apply()
                    setStatus("Загрузка не удалась (код $reason). Нажми отправить сообщение для повтора.")
                }
            }
        }
    }

    private fun verifyAndInstallDownloadedModel() {
        send.isEnabled = false
        setStatus("Проверяю загруженную нейросеть…")
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val digest = MessageDigest.getInstance("SHA-256")
                    downloadedModelFile.inputStream().use { stream ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            digest.update(buffer, 0, n)
                        }
                    }
                    val hash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (hash != modelSha256) error("Проверка целостности не пройдена. Повтори загрузку.")
                    modelFile.parentFile?.mkdirs()
                    downloadedModelFile.copyTo(modelFile, overwrite = true)
                }
                prefs.edit().remove("model_download_id").apply()
                loadLocalModel()
            } catch (e: Exception) {
                send.isEnabled = true
                setStatus("Ошибка проверки модели: ${e.message ?: "неизвестно"}. Попробуй скачать заново.")
            }
        }
    }

    private fun loadLocalModel() {
        if (localModel != null) {
            setStatus("Нейросеть готова • офлайн")
            send.isEnabled = true
            return
        }
        send.isEnabled = false
        setStatus("Запускаю нейросеть на телефоне…")
        scope.launch {
            try {
                localModel = withContext(Dispatchers.IO) {
                    Llama.loadModel(
                        modelPath = modelFile.absolutePath,
                        config = LlamaConfig(contextSize = 2048, threads = 4)
                    )
                }
                setStatus("Нейросеть готова • можно общаться без интернета")
                if (input.text.toString().isNotBlank()) sendMessage()
            } catch (e: OutOfMemoryError) {
                setStatus("Телефону не хватило свободной памяти для запуска модели.")
            } catch (e: Exception) {
                setStatus("Ошибка запуска модели: ${e.message ?: "неизвестно"}")
            } finally {
                send.isEnabled = true
            }
        }
    }

    private fun sendCloudMessage(prompt: String, apiKey: String) {
        addMessage("Ты", prompt)
        history.put(JSONObject().put("role", "user").put("content", prompt))
        persistHistory()
        input.setText("")
        send.isEnabled = false
        val waiting = addMessage("Абсолют", "Подключаюсь к облачной нейросети…")
        val historySnapshot = JSONArray(history.toString())
        val model = prefs.getString("pemius_model", PemiusClient.DEFAULT_MODEL) ?: PemiusClient.DEFAULT_MODEL
        scope.launch {
            try {
                val answer = withContext(Dispatchers.IO) {
                    PemiusClient.complete(apiKey, model, historySnapshot)
                }
                messages.removeView(waiting.parent as View)
                addMessage("Абсолют", answer)
                history.put(JSONObject().put("role", "assistant").put("content", answer))
                persistHistory()
                if (prefs.getBoolean("auto_speak", false)) speakText(answer)
                setStatus("Pemius • $model")
            } catch (e: Exception) {
                messages.removeView(waiting.parent as View)
                addMessage("Абсолют", "Не удалось получить ответ от Pemius: ${e.message ?: "проверь API-ключ и баланс"}.")
                setStatus("Ошибка облачного подключения • проверь интернет и настройки API")
            } finally {
                send.isEnabled = true
            }
        }
    }

    private fun sendMessage() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        val cloudKey = SecureApiKeyStore.read(this)
        if (cloudKey.isNotBlank()) {
            sendCloudMessage(prompt, cloudKey)
            return
        }
        if (localModel == null) {
            setStatus("Подготавливаю нейросеть. Сообщение отправится автоматически после запуска.")
            if (modelFile.exists()) loadLocalModel() else downloadAndLoadModel()
            return
        }
        addMessage("Ты", prompt)
        history.put(JSONObject().put("role", "user").put("content", prompt))
        persistHistory()
        input.setText("")
        send.isEnabled = false
        val waiting = addMessage("Абсолют", "Думаю…")
        scope.launch {
            try {
                val recent = StringBuilder()
                val start = (history.length() - 8).coerceAtLeast(0)
                for (i in start until history.length()) {
                    val item = history.getJSONObject(i)
                    recent.append(if (item.optString("role") == "user") "Пользователь: " else "Абсолют: ")
                    recent.append(item.optString("content")).append("\n")
                }
                val result = withContext(Dispatchers.IO) {
                    Llama.complete(
                        localModel!!,
                        prompt = recent.toString() + "Абсолют:",
                        systemPrompt = "Тебя зовут Абсолют. Ты личный помощник. Отвечай по-русски, естественно, доброжелательно, честно и по делу. Не выдумывай факты. Если не знаешь — скажи. Учитывай предыдущие сообщения диалога.",
                        maxTokens = 256
                    )
                }
                val answer = result.text.trim().ifBlank { "Не получилось сформировать ответ. Попробуй спросить иначе." }
                messages.removeView(waiting.parent as View)
                addMessage("Абсолют", answer)
                history.put(JSONObject().put("role", "assistant").put("content", answer))
                persistHistory()
                if (prefs.getBoolean("auto_speak", false)) speakText(answer)
            } catch (e: OutOfMemoryError) {
                messages.removeView(waiting.parent as View)
                addMessage("Абсолют", "Не хватило оперативной памяти. Закрой другие приложения и попробуй снова.")
            } catch (e: Exception) {
                messages.removeView(waiting.parent as View)
                addMessage("Абсолют", "Ошибка локальной модели: ${e.message ?: "неизвестно"}")
            } finally { send.isEnabled = true }
        }
    }

    private fun restoreHistory() {
        val saved = prefs.getString("history", "[]") ?: "[]"
        try {
            val data = JSONArray(saved)
            for (i in 0 until data.length()) {
                val item = data.getJSONObject(i)
                history.put(item)
                addMessage(if (item.optString("role") == "user") "Ты" else "Абсолют", item.optString("content"))
            }
        } catch (_: Exception) { }
    }

    private fun persistHistory() {
        prefs.edit().putString("history", history.toString()).apply()
    }

    private fun showInfo() {
        val keyInput = EditText(this).apply {
            hint = "Вставь API-ключ Pemius"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val modelInput = EditText(this).apply {
            hint = "ID модели, например gpt-6-luna"
            setSingleLine(true)
            setText(prefs.getString("pemius_model", PemiusClient.DEFAULT_MODEL))
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(label("API-ключ хранится на телефоне в зашифрованном виде через Android Keystore.", 12f, secondaryText))
            addView(keyInput)
            addView(label("Модель Pemius", 12f, secondaryText).apply { setPadding(0, dp(12), 0, 0) })
            addView(modelInput)
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Абсолют • подключение Pemius")
            .setView(fields)
            .setPositiveButton("Сохранить и подключить", null)
            .setNegativeButton("Закрыть", null)
            .setNeutralButton("Удалить API-ключ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val key = keyInput.text.toString().trim()
                val model = modelInput.text.toString().trim().ifBlank { PemiusClient.DEFAULT_MODEL }
                if (key.isNotBlank()) SecureApiKeyStore.save(this, key)
                prefs.edit().putString("pemius_model", model).apply()
                if (SecureApiKeyStore.read(this).isNotBlank()) {
                    setStatus("Pemius подключён • отправь сообщение")
                    Toast.makeText(this, "Настройки облачного ИИ сохранены.", Toast.LENGTH_SHORT).show()
                } else {
                    setStatus("API-ключ не задан • локальная модель доступна отдельно")
                }
                dialog.dismiss()
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                SecureApiKeyStore.clear(this)
                setStatus("API-ключ удалён • облачный режим отключён")
                Toast.makeText(this, "Ключ удалён с устройства.", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    override fun onDestroy() {
        if (downloadReceiverRegistered) {
            try { unregisterReceiver(downloadReceiver) } catch (_: Exception) { }
        }
        scope.cancel()
        localModel?.let { model -> CoroutineScope(Dispatchers.IO).launch { Llama.releaseModel(model) } }
        if (::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
        super.onDestroy()
    }
}
