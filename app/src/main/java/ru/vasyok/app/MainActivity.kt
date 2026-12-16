package ru.vasyok.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.*
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("vasyok_settings", MODE_PRIVATE) }
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var send: Button
    private val history = JSONArray()
    private val tokenLock = Any()
    @Volatile private var cachedToken: String = ""
    @Volatile private var tokenExpiresAt: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showChat()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showChat() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(Color.rgb(17, 22, 32))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Васёк"
            textSize = 25f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            gravity = Gravity.CENTER_VERTICAL
        }
        val settings = Button(this).apply {
            text = "Настройки"
            setOnClickListener { showSettings() }
        }
        header.addView(title)
        header.addView(settings)
        root.addView(header)

        val scroll = ScrollView(this)
        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        scroll.addView(messages)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        input = EditText(this).apply {
            hint = "Напиши Васе..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setSingleLine(false)
            minLines = 1
            maxLines = 4
            setBackgroundColor(Color.rgb(35, 43, 58))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        send = Button(this).apply {
            text = "Отправить"
            setOnClickListener { sendMessage() }
        }
        bottom.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(send)
        root.addView(bottom)
        setContentView(root)
        addMessage("Васёк", "Привет! Я на связи. Добавь ключ авторизации GigaChat в настройках.")
    }

    private fun addMessage(who: String, body: String): TextView {
        val tv = TextView(this).apply {
            text = "$who\n$body"
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(if (who == "Ты") Color.rgb(40, 75, 110) else Color.rgb(43, 51, 67))
        }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, dp(5), 0, dp(5))
        messages.addView(tv, lp)
        return tv
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val key = EditText(this).apply {
            hint = "Ключ авторизации GigaChat"
            setSingleLine(true)
            setText(prefs.getString("giga_auth_key", ""))
        }
        val model = EditText(this).apply {
            hint = "Модель GigaChat"
            setSingleLine(true)
            setText(prefs.getString("giga_model", "GigaChat-3-Ultra"))
        }
        box.addView(TextView(this).apply {
            text = "Подключение GigaChat"
            textSize = 20f
        })
        box.addView(TextView(this).apply {
            text = "Вставь Authorization Key из проекта GigaChat API в личном кабинете Сбера. Не вставляй сюда пароль от СберБанк Онлайн."
            textSize = 13f
        })
        box.addView(key)
        box.addView(model)
        android.app.AlertDialog.Builder(this)
            .setTitle("Настройки API")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit()
                    .putString("giga_auth_key", key.text.toString().trim())
                    .putString("giga_model", model.text.toString().trim().ifBlank { "GigaChat-3-Ultra" })
                    .apply()
                cachedToken = ""
                tokenExpiresAt = 0L
                Toast.makeText(this, "Настройки GigaChat сохранены", Toast.LENGTH_SHORT).show()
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
            if (cachedToken.isNotBlank() && System.currentTimeMillis() < tokenExpiresAt) {
                return cachedToken
            }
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
                // Access tokens live for 30 minutes; refresh a little early.
                tokenExpiresAt = System.currentTimeMillis() + 29L * 60L * 1000L
                return token
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun sendMessage() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        val authKey = prefs.getString("giga_auth_key", "") ?: ""
        if (authKey.isBlank()) {
            addMessage("Васёк", "Сначала добавь ключ авторизации GigaChat в настройках.")
            return
        }

        addMessage("Ты", prompt)
        history.put(JSONObject().put("role", "user").put("content", prompt))
        val historySnapshot = JSONArray(history.toString())
        val model = prefs.getString("giga_model", "GigaChat-3-Ultra") ?: "GigaChat-3-Ultra"
        input.setText("")
        send.isEnabled = false
        val waiting = addMessage("Васёк", "Подключаюсь к GigaChat…")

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
                    val msgs = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", "Тебя зовут Васёк. Отвечай по-русски, дружелюбно, честно и по делу."))
                    for (i in 0 until historySnapshot.length()) msgs.put(historySnapshot.getJSONObject(i))
                    val payload = JSONObject()
                        .put("model", model)
                        .put("messages", msgs)
                        .put("stream", false)
                        .put("repetition_penalty", 1)
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    val response = JSONObject(readResponse(conn))
                    answer = response.getJSONArray("choices")
                        .getJSONObject(0).getJSONObject("message").getString("content")
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                error = e.message ?: "Неизвестная ошибка"
            }

            runOnUiThread {
                messages.removeView(waiting)
                if (error.isEmpty()) {
                    history.put(JSONObject().put("role", "assistant").put("content", answer))
                    addMessage("Васёк", answer)
                } else {
                    addMessage("Васёк", "Не удалось получить ответ от GigaChat. $error")
                }
                send.isEnabled = true
            }
        }
    }
}
