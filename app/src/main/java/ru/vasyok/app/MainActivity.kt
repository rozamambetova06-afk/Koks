package ru.vasyok.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private val prefs by lazy { getSharedPreferences("vasyok_settings", MODE_PRIVATE) }
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var send: Button
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    private val history = JSONArray()
    private val tokenLock = Any()
    @Volatile private var cachedToken: String = ""
    @Volatile private var tokenExpiresAt: Long = 0L

    private val bg = Color.rgb(13, 18, 29)
    private val panel = Color.rgb(24, 32, 47)
    private val botBubble = Color.rgb(31, 42, 59)
    private val userBubble = Color.rgb(34, 76, 112)
    private val accent = Color.rgb(115, 177, 255)
    private val primaryText = Color.rgb(239, 244, 252)
    private val secondaryText = Color.rgb(157, 174, 197)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        showChat()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale("ru", "RU"))
            ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED
            applyVoiceSettings()
            if (!ttsReady) runOnUiThread {
                Toast.makeText(this, "Установи русский голос в настройках синтеза речи Android", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun applyVoiceSettings() {
        if (!ttsReady) return
        tts.setSpeechRate(prefs.getFloat("speech_rate", 0.94f))
        tts.setPitch(prefs.getFloat("speech_pitch", 1.0f))
        val selected = prefs.getString("speech_voice", "") ?: ""
        if (selected.isNotBlank()) {
            tts.voices?.firstOrNull { it.name == selected }?.let { tts.voice = it }
        } else {
            val russian = tts.voices?.filter { it.locale.language == "ru" }
                ?.sortedByDescending { it.quality }?.firstOrNull()
            if (russian != null) tts.voice = russian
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
            setPadding(dp(4), dp(2), dp(4), dp(8))
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(label("Абсолют", 23f, primaryText, true))
        brand.addView(label("персональный ИИ-помощник", 11f, secondaryText))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        val settings = Button(this).apply {
            text = "⚙"
            textSize = 18f
            isAllCaps = false
            setOnClickListener { showSettings() }
        }
        header.addView(settings)
        root.addView(header)

        val scroll = ScrollView(this).apply { clipToPadding = false }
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
            hint = "Сообщение Абсолюту…"
            textSize = 15f
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            setSingleLine(false)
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
        addMessage("Абсолют", "Привет! Я на связи. Подключён к GigaChat. Настрой голос в ⚙.")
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
            setLineSpacing(dp(2).toFloat(), 1.0f)
            setPadding(0, dp(3), 0, 0)
            setTextIsSelectable(true)
        }
        wrap.addView(content)
        if (!isUser && body != "Подключаюсь к GigaChat…") {
            val speak = TextView(this).apply {
                text = "▶  Озвучить"
                textSize = 12f
                setTextColor(accent)
                setPadding(0, dp(7), 0, 0)
                setOnClickListener { speakText(body) }
            }
            wrap.addView(speak)
        }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, dp(4), 0, dp(4))
        messages.addView(wrap, lp)
        return content
    }

    private fun speakText(text: String) {
        if (!ttsReady) {
            Toast.makeText(this, "Русский голос не установлен. Проверь настройки синтеза речи Android.", Toast.LENGTH_LONG).show()
            return
        }
        tts.stop()
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vasyok_reply")
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }
        val key = EditText(this).apply {
            hint = "Authorization Key GigaChat"
            setSingleLine(true)
            setText(prefs.getString("giga_auth_key", ""))
        }
        val model = EditText(this).apply {
            hint = "Модель"
            setSingleLine(true)
            setText(prefs.getString("giga_model", "GigaChat-3-Ultra"))
        }
        box.addView(label("GigaChat API", 17f, primaryText, true))
        box.addView(label("Вставь Authorization Key из кабинета разработчика Сбера. Это не пароль от СберБанк Онлайн.", 12f, secondaryText))
        box.addView(key)
        box.addView(model)
        val autoSpeak = CheckBox(this).apply {
            text = "Автоматически озвучивать ответы"
            setTextColor(primaryText)
            isChecked = prefs.getBoolean("auto_speak", false)
        }
        box.addView(autoSpeak)
        box.addView(label("Скорость речи", 13f, secondaryText))
        val rate = SeekBar(this).apply {
            max = 100
            progress = ((prefs.getFloat("speech_rate", 0.94f) - 0.65f) / 0.7f * 100).toInt().coerceIn(0, 100)
        }
        box.addView(rate)
        box.addView(label("Тембр голоса", 13f, secondaryText))
        val pitch = SeekBar(this).apply {
            max = 100
            progress = ((prefs.getFloat("speech_pitch", 1.0f) - 0.7f) / 0.6f * 100).toInt().coerceIn(0, 100)
        }
        box.addView(pitch)

        val russianVoices = (tts.voices ?: emptySet<Voice>())
            .filter { it.locale.language == "ru" }
            .sortedByDescending { it.quality }
        val voiceNames = mutableListOf("Автоматически — лучший русский голос")
        voiceNames.addAll(russianVoices.map { it.name })
        val voicePicker = Spinner(this)
        voicePicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voiceNames)
        val savedVoice = prefs.getString("speech_voice", "") ?: ""
        voicePicker.setSelection(if (savedVoice.isBlank()) 0 else (russianVoices.indexOfFirst { it.name == savedVoice } + 1).coerceAtLeast(0))
        box.addView(label("Голос на телефоне", 13f, secondaryText))
        box.addView(voicePicker)
        box.addView(label("Качество голоса зависит от установленного движка синтеза речи Android. Можно установить более естественный русский голос в настройках телефона.", 11f, secondaryText))

        android.app.AlertDialog.Builder(this)
            .setTitle("Настройки Абсолюта")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить") { _, _ ->
                val speechRate = 0.65f + rate.progress / 100f * 0.7f
                val speechPitch = 0.7f + pitch.progress / 100f * 0.6f
                val voiceName = if (voicePicker.selectedItemPosition == 0) "" else russianVoices[voicePicker.selectedItemPosition - 1].name
                prefs.edit()
                    .putString("giga_auth_key", key.text.toString().trim())
                    .putString("giga_model", model.text.toString().trim().ifBlank { "GigaChat-3-Ultra" })
                    .putBoolean("auto_speak", autoSpeak.isChecked)
                    .putFloat("speech_rate", speechRate)
                    .putFloat("speech_pitch", speechPitch)
                    .putString("speech_voice", voiceName)
                    .apply()
                cachedToken = ""
                tokenExpiresAt = 0L
                applyVoiceSettings()
                Toast.makeText(this, "Настройки сохранены", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun readResponse(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            val detail = try {
                JSONObject(body).optString("message").ifBlank { body }
            } catch (_: Exception) { body }
            throw Exception("HTTP $code: $detail")
        }
        return body
    }

    private fun getAccessToken(authKey: String): String {
        synchronized(tokenLock) {
            if (cachedToken.isNotBlank() && System.currentTimeMillis() < tokenExpiresAt) return cachedToken
            val conn = (URL("https://ngw.devices.sberbank.ru:9443/api/v2/oauth").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 25000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Authorization", "Basic $authKey")
                setRequestProperty("RqUID", UUID.randomUUID().toString())
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept", "application/json")
            }
            try {
                val form = "scope=" + URLEncoder.encode("GIGACHAT_API_PERS", "UTF-8")
                conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                val json = JSONObject(readResponse(conn))
                val token = json.optString("access_token")
                if (token.isBlank()) throw Exception("GigaChat не вернул access_token")
                cachedToken = token
                tokenExpiresAt = System.currentTimeMillis() + 29L * 60L * 1000L
                return token
            } finally { conn.disconnect() }
        }
    }

    private fun sendMessage() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        val authKey = prefs.getString("giga_auth_key", "") ?: ""
        if (authKey.isBlank()) {
            addMessage("Абсолют", "Сначала добавь Authorization Key GigaChat в настройках.")
            return
        }
        addMessage("Ты", prompt)
        history.put(JSONObject().put("role", "user").put("content", prompt))
        val historySnapshot = JSONArray(history.toString())
        val model = prefs.getString("giga_model", "GigaChat-3-Ultra") ?: "GigaChat-3-Ultra"
        input.setText("")
        send.isEnabled = false
        val waiting = addMessage("Абсолют", "Подключаюсь к GigaChat…")
        thread {
            var answer = ""
            var error = ""
            try {
                val token = getAccessToken(authKey)
                val conn = (URL("https://api.giga.chat/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 25000
                    readTimeout = 90000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val systemPrompt = "Тебя зовут Абсолют. Ты личный помощник пользователя. Отвечай по-русски, дружелюбно, естественно, компактно и по делу. Используй короткие абзацы и списки, не растягивай ответы. В словах, где ударение может быть неоднозначным или влияет на смысл, ставь знак ударения над гласной (Unicode combining acute accent U+0301), например: зво́нит, краси́вее. Не расставляй ударения во всех словах подряд."
                    val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
                    for (i in 0 until historySnapshot.length()) msgs.put(historySnapshot.getJSONObject(i))
                    val payload = JSONObject().put("model", model).put("messages", msgs).put("stream", false).put("repetition_penalty", 1)
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    val response = JSONObject(readResponse(conn))
                    answer = response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                } finally { conn.disconnect() }
            } catch (e: Exception) { error = e.message ?: "Неизвестная ошибка" }
            runOnUiThread {
                messages.removeView(waiting.parent as View)
                if (error.isEmpty()) {
                    history.put(JSONObject().put("role", "assistant").put("content", answer))
                    addMessage("Абсолют", answer)
                    if (prefs.getBoolean("auto_speak", false)) speakText(answer)
                } else {
                    addMessage("Абсолют", "Не удалось получить ответ от GigaChat. $error")
                }
                send.isEnabled = true
            }
        }
    }

    override fun onDestroy() {
        if (::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
        super.onDestroy()
    }
}
