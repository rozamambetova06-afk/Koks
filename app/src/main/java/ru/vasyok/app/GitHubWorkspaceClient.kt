package ru.vasyok.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** GitHub REST bridge for a user-supplied fine-grained token. Never logs credentials. */
class GitHubWorkspaceClient(private val token: String) {
    init { require(token.isNotBlank()) { "Сначала подключи GitHub." } }
    data class Repo(val fullName: String, val defaultBranch: String, val isPrivate: Boolean)

    fun listRepositories(): List<Repo> {
        val json = JSONArray(request("GET", "/user/repos?per_page=100&sort=updated"))
        return (0 until json.length()).mapNotNull { i ->
            json.optJSONObject(i)?.let {
                Repo(it.optString("full_name"), it.optString("default_branch", "main"), it.optBoolean("private"))
            }
        }
    }

    fun createBranch(repo: String, branch: String, base: String): String {
        val baseJson = JSONObject(request("GET", "/repos/$repo/git/ref/heads/${enc(base)}"))
        val sha = baseJson.getJSONObject("object").getString("sha")
        request("POST", "/repos/$repo/git/refs", JSONObject().put("ref", "refs/heads/$branch").put("sha", sha))
        return sha
    }

    fun readFile(repo: String, path: String, ref: String): String {
        val encodedPath = path.split("/").joinToString("/") { enc(it) }
        val json = JSONObject(request("GET", "/repos/$repo/contents/$encodedPath?ref=${enc(ref)}"))
        return String(Base64.decode(json.optString("content").replace("\n", ""), Base64.DEFAULT), Charsets.UTF_8)
    }

    fun writeFile(repo: String, path: String, branch: String, content: String, message: String): String {
        val encodedPath = path.split("/").joinToString("/") { enc(it) }
        val existing = try {
            JSONObject(request("GET", "/repos/$repo/contents/$encodedPath?ref=${enc(branch)}"))
                .optString("sha").takeIf { it.isNotBlank() }
        } catch (_: Exception) { null }
        val body = JSONObject()
            .put("message", message)
            .put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            .put("branch", branch)
        if (existing != null) body.put("sha", existing)
        return JSONObject(request("PUT", "/repos/$repo/contents/$encodedPath", body))
            .getJSONObject("commit").getString("sha")
    }

    fun openPullRequest(repo: String, title: String, description: String, head: String, base: String): String {
        val body = JSONObject().put("title", title).put("body", description).put("head", head).put("base", base)
        return JSONObject(request("POST", "/repos/$repo/pulls", body)).getString("html_url")
    }

    fun dispatchWorkflow(repo: String, workflowFile: String, branch: String) {
        request("POST", "/repos/$repo/actions/workflows/${enc(workflowFile)}/dispatches", JSONObject().put("ref", branch))
    }

    fun workflowRuns(repo: String, branch: String): JSONArray =
        JSONObject(request("GET", "/repos/$repo/actions/runs?branch=${enc(branch)}&per_page=10"))
            .optJSONArray("workflow_runs") ?: JSONArray()

    private fun request(method: String, path: String, body: JSONObject? = null): String {
        val connection = (URL("https://api.github.com$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (body != null) doOutput = true
        }
        return try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(response).optString("message", response) } catch (_: Exception) { response }
                throw IllegalStateException("GitHub API ($code): ${detail.take(300)}")
            }
            response
        } finally { connection.disconnect() }
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
