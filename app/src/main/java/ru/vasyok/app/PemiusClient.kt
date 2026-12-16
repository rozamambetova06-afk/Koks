package ru.vasyok.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.UUID

object PemiusClient {
    private const val ENDPOINT = "https://pemius.com/v1/chat/completions"
    const val DEFAULT_MODEL = "gpt-6-1-sol"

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

        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Idempotency-Key", UUID.randomUUID().toString())
        }

        return try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try {
                    val error = JSONObject(response).opt("error")
                    when (error) {
                        is JSONObject -> error.optString("message", error.toString())
                        null -> response
                        else -> error.toString()
                    }
                } catch (_: Exception) { response }
                val explanation = when (code) {
                    522, 524 -> "Сервер Pemius не отвечает вовремя. Это сбой на стороне сервера или его маршрута, а не подтверждение ошибки API-ключа. Не меняй ключ; попробуй позже."
                    401 -> "Pemius отклонил авторизацию. Проверь API-ключ в настройках."
                    429 -> "Pemius ограничил частоту запросов или исчерпан лимит. Попробуй позже."
                    in 500..599 -> "Временная ошибка сервера Pemius. Попробуй позже."
                    else -> detail.take(250)
                }
                throw IllegalStateException("Pemius API ($code): $explanation")
            }
            val json = JSONObject(response)
            val answer = json.optJSONArray("choices")
                ?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            if (answer.isBlank()) throw IllegalStateException("API вернул пустой ответ.")
            answer
        } catch (_: SocketTimeoutException) {
            throw IllegalStateException("Истекло время ожидания ответа Pemius. Сервер не успел ответить; повтори попытку позже.")
        } catch (e: IOException) {
            throw IllegalStateException("Не удалось связаться с Pemius: ${e.message ?: "ошибка сети"}. Проверь интернет или попробуй позже.")
        } finally {
            connection.disconnect()
        }
    }
}
