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
    private const val ENDPOINT = "https://pemius.com/v1/chat/completions"
    const val DEFAULT_MODEL = "claude-sonnet-5-5"
    private val retryDelaysMs = longArrayOf(1500L, 4000L, 9000L)


    fun validateKey(apiKey: String, model: String = DEFAULT_MODEL): String {
        val connection = (URL("https://pemius.com/v1/models").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException(formatApiError(code, response, connection.getHeaderField("X-Request-ID")))
            val models = JSONObject(response).optJSONArray("data")
                ?: throw IllegalStateException("Pemius ответил, но каталог моделей не распознан.")
            val hasDefault = (0 until models.length()).any {
                models.optJSONObject(it)?.optString("id") == model
            }
            if (!hasDefault) "Ключ действителен. Каталог Pemius доступен, но модель $model не найдена. Проверь точный ID модели."
            else "Ключ действителен. Pemius доступен, модель $model найдена в каталоге."
        } finally {
            connection.disconnect()
        }
    }

    private fun formatApiError(code: Int, response: String, headerRequestId: String?): String {
        val error = try { JSONObject(response).optJSONObject("error") } catch (_: Exception) { null }
        val errorCode = error?.optString("code").orEmpty()
        val message = error?.optString("message").orEmpty().ifBlank { response }
        val requestId = error?.optString("request_id").orEmpty().ifBlank { headerRequestId.orEmpty() }
        val suffix = if (requestId.isNotBlank()) " • Request ID: $requestId" else ""
        val meaning = when (code) {
            401 -> "Ключ Pemius неверный или отозван."
            402 -> "Недостаточно средств или достигнут лимит ключа."
            403 -> "Нет доступа к API или выбранной модели."
            404 -> "Модель или endpoint не найдены."
            429 -> "Превышен лимит запросов. Попробуй позже."
            522, 524 -> "Шлюз Pemius не дождался ответа сервера. Это не доказывает, что API-ключ неверный."
            503 -> "Сервис Pemius временно недоступен."
            else -> message
        }
        return "Pemius API ($code${if (errorCode.isNotBlank()) ", $errorCode" else ""}): $meaning$suffix"
    }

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
                throw IllegalStateException(formatApiError(code, response, connection.getHeaderField("X-Request-ID")).take(500))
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
