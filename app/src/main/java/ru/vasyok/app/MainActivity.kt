package ru.vasyok.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
    private var localModel: LlamaModel? = null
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
        if (modelFile.exists() && modelFile.length() > 300_000_000L) {
            loadLocalModel()
        } else if (isWifiConnected()) {
            downloadAndLoadModel()
        } else {
            setStatus("Подключи Wi‑Fi — при первом запуске нужно скачать модель (~398 МБ).")
        }
    }

    override fun onInit(result: Int) {
        if (result == TextToSpeech.SUCCESS) {
            val language = tts.setLanguage(Locale("ru", "RU"))
            ttsReady = language != TextToSpeech.LANG_MISSING_DATA && language != TextToSpeech.LANG_NOT_SUPPORTED
            tts.setSpeechRate(0.94f)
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
        brand.addView(label("личный ИИ • работает на телефоне", 11f, secondaryText))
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
        send = Button(this).apply {
            text = "➤"
            textSize = 19f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(48, 112, 184))
            setOnClickListener { sendMessage() }
        }
        bottom.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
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

    private fun speakText(text: String) {
        if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "absolute_reply")
        else Toast.makeText(this, "На телефоне не найден русский голос TTS.", Toast.LENGTH_LONG).show()
    }

    private fun setStatus(text: String) {
        if (::status.isInitialized) status.text = text
    }

    private fun isWifiConnected(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun downloadAndLoadModel() {
        if (!isWifiConnected()) {
            setStatus("Подключи Wi‑Fi для загрузки модели (~398 МБ).")
            return
        }
        send.isEnabled = false
        scope.launch {
            try {
                setStatus("Загружаю нейросеть: 0%")
                withContext(Dispatchers.IO) {
                    modelFile.parentFile?.mkdirs()
                    val temp = File(modelFile.parentFile, modelFile.name + ".part")
                    val conn = (URL(modelUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 30000
                        readTimeout = 60000
                        instanceFollowRedirects = true
                    }
                    try {
                        conn.connect()
                        if (conn.responseCode !in 200..299) error("Сервер модели вернул HTTP ${conn.responseCode}")
                        val total = conn.contentLengthLong
                        conn.inputStream.use { input ->
                            FileOutputStream(temp).use { output ->
                                val buffer = ByteArray(1024 * 512)
                                var count: Int
                                var done = 0L
                                var lastPercent = -1
                                while (input.read(buffer).also { count = it } >= 0) {
                                    if (count == 0) continue
                                    output.write(buffer, 0, count)
                                    done += count
                                    val percent = if (total > 0) (done * 100 / total).toInt() else -1
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        withContext(Dispatchers.Main) { setStatus("Загружаю нейросеть: ${if (percent >= 0) "$percent%" else "${done / 1_000_000} МБ"}") }
                                    }
                                }
                                output.fd.sync()
                            }
                        }
                    } finally { conn.disconnect() }
                    val digest = MessageDigest.getInstance("SHA-256")
                    temp.inputStream().use { stream ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            digest.update(buffer, 0, n)
                        }
                    }
                    val hash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (hash != modelSha256) {
                        temp.delete()
                        error("Проверка целостности модели не пройдена. Повтори загрузку.")
                    }
                    if (modelFile.exists()) modelFile.delete()
                    if (!temp.renameTo(modelFile)) error("Не удалось сохранить файл модели.")
                }
                loadLocalModel()
            } catch (e: Exception) {
                setStatus("Не удалось загрузить модель: ${e.message ?: "ошибка"}")
                send.isEnabled = true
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
                        config = LlamaConfig(contextSize = 2048, threads = 4, maxTokens = 256)
                    )
                }
                setStatus("Нейросеть готова • можно общаться без интернета")
            } catch (e: OutOfMemoryError) {
                setStatus("Телефону не хватило свободной памяти для запуска модели.")
            } catch (e: Exception) {
                setStatus("Ошибка запуска модели: ${e.message ?: "неизвестно"}")
            } finally {
                send.isEnabled = true
            }
        }
    }

    private fun sendMessage() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        if (localModel == null) {
            addMessage("Ты", prompt)
            input.setText("")
            if (modelFile.exists()) loadLocalModel() else downloadAndLoadModel()
            addMessage("Абсолют", "Сначала подготовлю локальную нейросеть. После этого отвечу на твоё сообщение — отправь его ещё раз.")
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
        android.app.AlertDialog.Builder(this)
            .setTitle("Абсолют • локальная версия")
            .setMessage("Нейросеть Qwen 0.5B запускается на самом телефоне. Первый файл модели — около 398 МБ, скачивается по Wi‑Fi один раз. После загрузки чат работает без интернета. Ответы могут быть медленнее и проще, чем у облачных ИИ. История чата сохраняется на устройстве.")
            .setPositiveButton("Понятно", null)
            .show()
    }

    override fun onDestroy() {
        scope.cancel()
        localModel?.let { model -> CoroutineScope(Dispatchers.IO).launch { Llama.releaseModel(model) } }
        if (::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
        super.onDestroy()
    }
}
