package ru.vasyok.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("vasyok_settings", MODE_PRIVATE) }
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var send: Button
    private val history = JSONArray()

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
        addMessage("Васёк", "Привет! Я на связи. Открой «Настройки» и добавь API-ключ Groq.")
    }

    private fun addMessage(who: String, body: String) {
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
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val key = EditText(this).apply {
            hint = "API-ключ Groq"
            setSingleLine(true)
            setText(prefs.getString("api_key", ""))
        }
        val endpoint = EditText(this).apply {
            hint = "API URL"
            setSingleLine(true)
            setText(prefs.getString("endpoint", "https://api.groq.com/openai/v1/chat/completions"))
        }
        val model = EditText(this).apply {
            hint = "Модель"
            setSingleLine(true)
            setText(prefs.getString("model", "llama-3.3-70b-versatile"))
        }
        box.addView(TextView(this).apply { text = "Провайдер API"; textSize = 20f })
        box.addView(TextView(this).apply { text = "Ключ хранится на этом телефоне. Не отправляй его никому." })
        box.addView(key)
        box.addView(endpoint)
        box.addView(model)
        AlertDialogBuilder(this).create(box) {
            prefs.edit()
                .putString("api_key", key.text.toString().trim())
                .putString("endpoint", endpoint.text.toString().trim())
                .putString("model", model.text.toString().trim())
                .apply()
            Toast.makeText(this, "Настройки сохранены", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendMessage() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        val apiKey = prefs.getString("api_key", "") ?: ""
        if (apiKey.isBlank()) {
            addMessage("Васёк", "Сначала добавь API-ключ в настройках.")
            return
        }
        addMessage("Ты", prompt)
        history.put(JSONObject().put("role", "user").put("content", prompt))
        input.setText("")
        send.isEnabled = false
        addMessage("Васёк", "Думаю…")
        thread {
            var answer = ""
            var error = ""
            try {
                val endpoint = prefs.getString("endpoint", "https://api.groq.com/openai/v1/chat/completions")!!
                val model = prefs.getString("model", "llama-3.3-70b-versatile")!!
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 60000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $apiKey")
                    setRequestProperty("Content-Type", "application/json")
                }
                val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", "Тебя зовут Васёк. Отвечай по-русски, дружелюбно и по делу."))
                for (i in 0 until history.length()) msgs.put(history.getJSONObject(i))
                val payload = JSONObject().put("model", model).put("messages", msgs).put("temperature", 0.7)
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val response = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) throw Exception("HTTP $code: $response")
                answer = JSONObject(response).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content")
                history.put(JSONObject().put("role", "assistant").put("content", answer))
                conn.disconnect()
            } catch (e: Exception) {
                error = e.message ?: "Неизвестная ошибка"
            }
            runOnUiThread {
                if (messages.childCount > 0) messages.removeViewAt(messages.childCount - 1)
                addMessage("Васёк", if (error.isEmpty()) answer else "Ошибка API: $error")
                send.isEnabled = true
            }
        }
    }
}

private class AlertDialogBuilder(private val activity: Activity) {
    fun create(view: View, save: () -> Unit) {
        android.app.AlertDialog.Builder(activity)
            .setTitle("Настройки API")
            .setView(view)
            .setPositiveButton("Сохранить") { _, _ -> save() }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
