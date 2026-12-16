package ru.vasyok.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.UUID

object PemiusClient {
    private const val ENDPOINT = "https://api.pemius.ru/v1/chat/completions"
    const val DEFAULT_MODEL = "gpt-6-1-sol"
    private val retryDelaysMs = longArrayOf(1500L, 4000L, 9000L)

    fun complete(apiKey: String, model: String, history: JSONArray): String {
        val messages = JSONArray()
        messages.put(JSONObject()
            .put("role", "system")
            .put("content", "Тебя зовут Абсолют. Ты личный интеллектуальный помощник. Отвечай по-русски, естественно, внимательно и по делу. Помогай пользователю планировать жизнь, развивать инженерные идеи и доводить проекты до результата. Не выдумывай факты; если не знаешь — скажи. Учитывай контекст переписки."))
        val start = (history.length() - 24).coerceAtLeast(0)
        for (i in start until history.length()) {
            val item = history.optJSONObject(i) ?: continue
            val role = item.optString("role")
            if (role == "user" || role == "assistant") {
                messages.put(JSONObject()
                    .put("role", role)
                    .put("content", item.optString("content")))
            }
        }

        val body = JSONObject()
            .put("model", model.ifBlank { DEFAULT_MODEL })
            .put("messages", messages)
            .put("max_tokens", 1200)
            .put("temperature", 0.7)

        // Reuse one idempotency key for every retry so a timed-out paid request
        // is not accidentally billed more than once by a provider that supports it.
        val idempotencyKey = UUID.randomUUID().toString()
        var attempt = 0
        while (true) {
            try {
                return execute(apiKey, body, idempotencyKey)
            } catch (e: Exception) {
                if (!isTransient(e) || attempt >= retryDelaysMs.size) throw e
                try {
                    Thread.sleep(retryDelaysMs[attempt])
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw interrupted
                }
                attempt++
            }
        }
    }

    private fun execute(apiKey: String, body: JSONObject, idempotencyKey: String): String {
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Idempotency-Key", idempotencyKey)
        }
        return try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(response).optString("error", response) } catch (_: Exception) { response }
                throw IllegalStateException("Pemius API ($code): ${detail.take(350)}")
            }
            val json = JSONObject(response)
            val answer = json.optJSONArray("choices")
                ?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            if (answer.isBlank()) throw IllegalStateException("API вернул пустой ответ.")
            answer
        } finally {
            connection.disconnect()
        }
    }

    private fun isTransient(error: Exception): Boolean {
        if (error is SocketTimeoutException || error is ConnectException || error is IOException) return true
        val message = error.message.orEmpty()
        return listOf("Pemius API (500)", "Pemius API (502)", "Pemius API (503)",
            "Pemius API (504)", "Pemius API (522)", "Pemius API (524)").any { message.contains(it) }
    }
}
