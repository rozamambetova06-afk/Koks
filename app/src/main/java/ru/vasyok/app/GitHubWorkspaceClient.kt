package ru.vasyok.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** GitHub REST bridge for a user-supplied fine-grained token. Never logs credentials. */
class GitHubWorkspaceClient(private val token: String) {
    init { require(token.isNotBlank()) { "Сначала подключи GitHub." } }
    data class Repo(val fullName: String, val defaultBranch: String, val isPrivate: Boolean)
    private data class Cached<T>(val value: T, val expiresAt: Long)
    private val repoCache = ConcurrentHashMap<String, Cached<JSONObject>>()
    private val treeCache = ConcurrentHashMap<String, Cached<JSONObject>>()
    private val fileCache = ConcurrentHashMap<String, Cached<String>>()
    private val cacheTtlMs = 30_000L

    private fun <T> cached(map: ConcurrentHashMap<String, Cached<T>>, key: String): T? {
        val entry = map[key] ?: return null
        if (entry.expiresAt < System.currentTimeMillis()) {
            map.remove(key, entry)
            return null
        }
        return entry.value
    }

    fun listRepositories(): List<Repo> {
        val json = JSONArray(request("GET", "/user/repos?per_page=100&sort=updated"))
        return (0 until json.length()).mapNotNull { i ->
            json.optJSONObject(i)?.let {
                Repo(it.optString("full_name"), it.optString("default_branch", "main"), it.optBoolean("private"))
            }
        }
    }

    /** Read repository metadata without relying on /user/repos, which may be unavailable to repo-scoped tokens. */
    fun repositoryInfo(repo: String): JSONObject {
        cached(repoCache, repo)?.let { return JSONObject(it.toString()) }
        val value = JSONObject(request("GET", "/repos/$repo"))
        repoCache[repo] = Cached(JSONObject(value.toString()), System.currentTimeMillis() + cacheTtlMs)
        return value
    }

    /** List tracked files in a branch so the agent can inspect project structure before editing. */
    fun listFiles(repo: String, ref: String): JSONObject {
        val cacheKey = "$repo|$ref"
        cached(treeCache, cacheKey)?.let { return JSONObject(it.toString()) }
        val tree = JSONObject(request("GET", "/repos/$repo/git/trees/" + enc(ref) + "?recursive=1"))
        val source = tree.optJSONArray("tree") ?: JSONArray()
        val files = JSONArray()
        for (i in 0 until source.length()) {
            val item = source.optJSONObject(i) ?: continue
            if (item.optString("type") == "blob") {
                files.put(JSONObject().put("path", item.optString("path")).put("size", item.optLong("size")))
            }
        }
        val result = JSONObject().put("files", files).put("truncated", tree.optBoolean("truncated"))
        treeCache[cacheKey] = Cached(JSONObject(result.toString()), System.currentTimeMillis() + cacheTtlMs)
        return result
    }

    /** Verify the exact selected repository directly; this also works with a token scoped to one repo. */
    fun checkRepositoryAccess(repo: String): JSONObject {
        val json = JSONObject(request("GET", "/repos/$repo"))
        val permissionsReported = json.has("permissions") && json.optJSONObject("permissions") != null
        val permissions = json.optJSONObject("permissions") ?: JSONObject()
        // GitHub may omit the permissions object for fine-grained, repository-scoped tokens.
        // Missing metadata is NOT proof that the token is read-only.
        return JSONObject()
            .put("full_name", json.optString("full_name"))
            .put("default_branch", json.optString("default_branch", "main"))
            .put("private", json.optBoolean("private"))
            .put("can_read", true)
            .put("can_write", permissions.optBoolean("push", false))
            .put("write_permission_known", permissionsReported)
            .put("permissions_reported", permissionsReported)
    }

    fun createBranch(repo: String, branch: String, base: String): String {
        val baseJson = JSONObject(request("GET", "/repos/$repo/git/ref/heads/${enc(base)}"))
        val sha = baseJson.getJSONObject("object").getString("sha")
        request("POST", "/repos/$repo/git/refs", JSONObject().put("ref", "refs/heads/$branch").put("sha", sha))
        return sha
    }

    fun readFile(repo: String, path: String, ref: String): String {
        val cacheKey = "$repo|$ref|$path"
        cached(fileCache, cacheKey)?.let { return it }
        val encodedPath = path.split("/").joinToString("/") { enc(it) }
        val json = JSONObject(request("GET", "/repos/$repo/contents/$encodedPath?ref=${enc(ref)}"))
        val content = String(Base64.decode(json.optString("content").replace("\n", ""), Base64.DEFAULT), Charsets.UTF_8)
        fileCache[cacheKey] = Cached(content, System.currentTimeMillis() + cacheTtlMs)
        return content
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
        val commitSha = JSONObject(request("PUT", "/repos/$repo/contents/$encodedPath", body))
            .getJSONObject("commit").getString("sha")
        fileCache.remove("$repo|$branch|$path")
        treeCache.remove("$repo|$branch")
        return commitSha
    }

    /** Commit a group of new files atomically using Git Data API. */
    fun writeFiles(repo: String, branch: String, files: Map<String, String>, message: String): String {
        require(files.isNotEmpty() && files.size <= 30) { "Пакет должен содержать от 1 до 30 файлов." }
        require(files.values.sumOf { it.length } <= 180_000) { "Пакет файлов превышает лимит 180 КБ." }
        files.keys.forEach { path ->
            require(path.isNotBlank() && !path.startsWith("/") &&
                path.split("/").none { it.isBlank() || it == "." || it == ".." }) { "Недопустимый путь: $path" }
        }
        val refJson = JSONObject(request("GET", "/repos/$repo/git/ref/heads/${enc(branch)}"))
        val parentSha = refJson.getJSONObject("object").getString("sha")
        val parent = JSONObject(request("GET", "/repos/$repo/git/commits/$parentSha"))
        val baseTree = parent.getJSONObject("tree").getString("sha")
        val entries = JSONArray()
        files.forEach { (path, content) ->
            val blob = JSONObject(request("POST", "/repos/$repo/git/blobs",
                JSONObject().put("content", content).put("encoding", "utf-8")))
            entries.put(JSONObject().put("path", path).put("mode", "100644")
                .put("type", "blob").put("sha", blob.getString("sha")))
        }
        val tree = JSONObject(request("POST", "/repos/$repo/git/trees",
            JSONObject().put("base_tree", baseTree).put("tree", entries)))
        val parents = JSONArray().put(parentSha)
        val commit = JSONObject(request("POST", "/repos/$repo/git/commits",
            JSONObject().put("message", message).put("tree", tree.getString("sha")).put("parents", parents)))
        val commitSha = commit.getString("sha")
        request("PATCH", "/repos/$repo/git/refs/heads/${enc(branch)}",
            JSONObject().put("sha", commitSha).put("force", false))
        treeCache.remove("$repo|$branch")
        files.keys.forEach { fileCache.remove("$repo|$branch|$it") }
        return commitSha
    }

    fun openPullRequest(repo: String, title: String, description: String, head: String, base: String): String {
        val body = JSONObject().put("title", title).put("body", description).put("head", head).put("base", base)
        return JSONObject(request("POST", "/repos/$repo/pulls", body)).getString("html_url")
    }

    fun dispatchWorkflow(repo: String, workflowFile: String, branch: String, projectDir: String? = null) {
        val body = JSONObject().put("ref", branch)
        if (projectDir != null) body.put("inputs", JSONObject().put("project_dir", projectDir))
        request("POST", "/repos/$repo/actions/workflows/${enc(workflowFile)}/dispatches", body)
    }

    fun workflowJobs(repo: String, runId: Long): JSONArray =
        JSONObject(request("GET", "/repos/$repo/actions/runs/$runId/jobs?per_page=100"))
            .optJSONArray("jobs") ?: JSONArray()

    fun jobLogs(repo: String, jobId: Long): String {
        val bytes = downloadRedirected("/repos/$repo/actions/jobs/$jobId/logs")
        val out = StringBuilder()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".txt", true)) {
                    if (out.isNotEmpty()) out.append("\n\n")
                    out.append("===== ").append(entry.name).append(" =====\n")
                    out.append(zip.readBytes().toString(Charsets.UTF_8).take(50000))
                }
                entry = zip.nextEntry
            }
        }
        return out.toString().ifBlank { "Логи пока недоступны или пусты." }
    }

    fun artifacts(repo: String, runId: Long): JSONArray =
        JSONObject(request("GET", "/repos/$repo/actions/runs/$runId/artifacts?per_page=100"))
            .optJSONArray("artifacts") ?: JSONArray()

    fun downloadArtifactZip(repo: String, artifactId: Long): ByteArray =
        downloadRedirected("/repos/$repo/actions/artifacts/$artifactId/zip")

    private fun downloadRedirected(apiPath: String): ByteArray {
        val first = (URL("https://api.github.com$apiPath").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 20000
            readTimeout = 60000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Authorization", "Bearer $token")
        }
        val location: String
        try {
            val code = first.responseCode
            if (code !in 300..399) {
                val detail = first.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("GitHub download ($code): ${detail.take(250)}")
            }
            location = first.getHeaderField("Location")
                ?: throw IllegalStateException("GitHub не выдал ссылку на скачивание.")
        } finally { first.disconnect() }
        val second = (URL(location).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 120000
        }
        return try {
            if (second.responseCode !in 200..299) throw IllegalStateException("Не удалось скачать архив.")
            second.inputStream.use { it.readBytes() }
        } finally { second.disconnect() }
    }

    fun workflowRuns(repo: String): JSONArray =
        JSONObject(request("GET", "/repos/$repo/actions/runs?per_page=30"))
            .optJSONArray("workflow_runs") ?: JSONArray()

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
