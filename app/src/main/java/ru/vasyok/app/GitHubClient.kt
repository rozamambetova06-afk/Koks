package ru.vasyok.app

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.util.Base64

object GitHubClient {
    data class RepoFile(val name: String, val path: String, val type: String)

    private fun request(token: String, url: String, method: String = "GET", body: JSONObject? = null): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (body != null) doOutput = true
        }
        return try {
            if (body != null) c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("GitHub API ($code): ${response.take(300)}")
            response
        } finally { c.disconnect() }
    }

    private fun contentsUrl(repo: String, path: String = ""): String {
        val safePath = path.trim('/').split('/').filter { it.isNotBlank() }.joinToString("/") { Uri.encode(it) }
        return "https://api.github.com/repos/$repo/contents/$safePath"
    }

    fun check(token: String, repo: String): String {
        val json = JSONObject(request(token, "https://api.github.com/repos/$repo"))
        return "${json.optString("full_name")} • ветка ${json.optString("default_branch")}"
    }

    fun listFiles(token: String, repo: String, path: String = ""): List<RepoFile> {
        val raw = request(token, contentsUrl(repo, path))
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { RepoFile(it.optString("name"), it.optString("path"), it.optString("type")) }
        }
    }

    fun readFile(token: String, repo: String, path: String): String {
        val json = JSONObject(request(token, contentsUrl(repo, path)))
        if (json.optString("type") != "file") throw IllegalArgumentException("Это не обычный файл.")
        val encoded = json.optString("content").replace("\n", "")
        return String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
    }

    fun writeFile(token: String, repo: String, path: String, content: String, message: String): String {
        val current = try { JSONObject(request(token, contentsUrl(repo, path))) } catch (_: Exception) { null }
        val payload = JSONObject()
            .put("message", message)
            .put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        if (current != null) payload.put("sha", current.optString("sha"))
        val result = JSONObject(request(token, contentsUrl(repo, path), "PUT", payload))
        return result.optJSONObject("commit")?.optString("html_url").orEmpty()
    }
}
