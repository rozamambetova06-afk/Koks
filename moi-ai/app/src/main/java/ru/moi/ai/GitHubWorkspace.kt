package ru.moi.ai

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * GitHub workspace API for Moi AI.
 * The selected repository is explicit; never assumes that a repository already exists.
 * Never logs or returns the access token.
 */
class GitHubWorkspace(private val tokenProvider: () -> String) {
    data class Repository(val fullName: String, val defaultBranch: String, val isPrivate: Boolean)
    data class Build(val id: Long, val status: String, val conclusion: String?, val url: String)
    data class Artifact(val id: Long, val name: String, val size: Long, val expired: Boolean)

    private fun token(): String = tokenProvider().trim().also {
        require(it.isNotEmpty()) { "Сначала добавь GitHub-токен в настройках." }
    }

    private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    private fun request(method: String, path: String, body: JSONObject? = null): JSONObject {
        val connection = (URL("https://api.github.com$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 45_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Authorization", "Bearer ${token()}")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(raw).optString("message") }.getOrNull().orEmpty()
                val hint = when (code) {
                    401 -> "Токен GitHub неверный или истёк. Проверь токен."
                    403 -> "GitHub запретил операцию. Проверь права токена и лимит запросов."
                    404 -> "GitHub не нашёл репозиторий или скрывает его из-за отсутствия доступа. Проверь владельца, имя и права токена."
                    422 -> "GitHub отклонил данные. Возможно, репозиторий с таким именем уже существует."
                    else -> "Ошибка GitHub HTTP $code."
                }
                throw GitHubException(code, "$hint ${message.take(220)}")
            }
            return if (raw.isBlank()) JSONObject() else JSONObject(raw)
        } finally { connection.disconnect() }
    }

    fun verifyToken(): JSONObject = request("GET", "/user").let {
        JSONObject().put("login", it.optString("login")).put("name", it.optString("name"))
    }

    fun listRepositories(): List<Repository> {
        val result = mutableListOf<Repository>()
        for (page in 1..5) {
            val array = JSONArray(request("GET", "/user/repos?per_page=100&sort=updated&page=$page").toString())
            for (i in 0 until array.length()) {
                val r = array.getJSONObject(i)
                result += Repository(r.optString("full_name"), r.optString("default_branch", "main"), r.optBoolean("private"))
            }
            if (array.length() < 100) break
        }
        return result
    }

    /** Create a repository only when explicitly requested; GitHub returns its canonical full_name. */
    fun createRepository(name: String, private: Boolean = true, description: String = "Проекты, созданные Мой ИИ"): Repository {
        require(name.matches(Regex("[A-Za-z0-9._-]{1,100}"))) { "Недопустимое имя репозитория." }
        val r = request("POST", "/user/repos", JSONObject()
            .put("name", name).put("private", private).put("description", description)
            .put("auto_init", true))
        return Repository(r.getString("full_name"), r.optString("default_branch", "main"), r.optBoolean("private"))
    }

    fun repositoryInfo(fullName: String): Repository {
        val r = request("GET", "/repos/${repoPath(fullName)}")
        return Repository(r.getString("full_name"), r.optString("default_branch", "main"), r.optBoolean("private"))
    }

    fun createBranch(fullName: String, branch: String, base: String): String {
        require(branch.matches(Regex("[A-Za-z0-9._/-]{1,200}")) && !branch.contains(".."))
        val sha = request("GET", "/repos/${repoPath(fullName)}/git/ref/heads/${enc(base)}")
            .getJSONObject("object").getString("sha")
        request("POST", "/repos/${repoPath(fullName)}/git/refs",
            JSONObject().put("ref", "refs/heads/$branch").put("sha", sha))
        return sha
    }

    fun listFiles(fullName: String, ref: String): List<String> {
        val tree = request("GET", "/repos/${repoPath(fullName)}/git/trees/${enc(ref)}?recursive=1")
        val array = tree.optJSONArray("tree") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.takeIf { it.optString("type") == "blob" }?.optString("path")
        }
    }

    fun readFile(fullName: String, path: String, ref: String): String {
        val encoded = path.split("/").joinToString("/") { enc(it) }
        val f = request("GET", "/repos/${repoPath(fullName)}/contents/$encoded?ref=${enc(ref)}")
        val raw = f.optString("content").replace("\n", "")
        return String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8)
    }

    /** Creates or updates one file. Existing SHA is included to avoid accidental overwrite races. */
    fun writeFile(fullName: String, path: String, branch: String, content: String, message: String): String {
        require(path.isNotBlank() && !path.startsWith("/") && path.split("/").none { it == ".." || it.isBlank() })
        val base = "/repos/${repoPath(fullName)}/contents/" + path.split("/").joinToString("/") { enc(it) }
        val existing = runCatching { request("GET", "$base?ref=${enc(branch)}").optString("sha") }.getOrNull()
        val payload = JSONObject().put("message", message)
            .put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            .put("branch", branch)
        if (!existing.isNullOrBlank()) payload.put("sha", existing)
        return request("PUT", base, payload).getJSONObject("commit").getString("sha")
    }

    fun dispatchBuild(fullName: String, workflowFile: String, branch: String, projectDir: String? = null) {
        val payload = JSONObject().put("ref", branch)
        if (!projectDir.isNullOrBlank()) payload.put("inputs", JSONObject().put("project_dir", projectDir))
        request("POST", "/repos/${repoPath(fullName)}/actions/workflows/${enc(workflowFile)}/dispatches", payload)
    }

    fun latestBuilds(fullName: String, branch: String? = null): List<Build> {
        val query = if (branch.isNullOrBlank()) "" else "&branch=${enc(branch)}"
        val array = request("GET", "/repos/${repoPath(fullName)}/actions/runs?per_page=20$query")
            .optJSONArray("workflow_runs") ?: JSONArray()
        return (0 until array.length()).map { i ->
            val r = array.getJSONObject(i)
            Build(r.optLong("id"), r.optString("status"), r.optString("conclusion").takeIf { it != "null" && it.isNotBlank() }, r.optString("html_url"))
        }
    }

    fun artifacts(fullName: String, runId: Long): List<Artifact> {
        val array = request("GET", "/repos/${repoPath(fullName)}/actions/runs/$runId/artifacts")
            .optJSONArray("artifacts") ?: JSONArray()
        return (0 until array.length()).map { i ->
            val a = array.getJSONObject(i)
            Artifact(a.optLong("id"), a.optString("name"), a.optLong("size_in_bytes"), a.optBoolean("expired"))
        }
    }

    private fun repoPath(fullName: String): String {
        val parts = fullName.trim().split("/")
        require(parts.size == 2 && parts.all { it.isNotBlank() }) { "Укажи репозиторий в формате владелец/имя." }
        return parts.joinToString("/") { enc(it) }
    }
}

class GitHubException(val httpCode: Int, message: String) : IllegalStateException(message)
