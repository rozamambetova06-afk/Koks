package ru.vasyok.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded tool executor for the Absolute coding agent.
 * Read-only operations are automatic. Repository writes, PR creation and builds require
 * an explicit UI confirmation supplied by the caller.
 */
class AbsoluteAgentRuntime(private val github: GitHubWorkspaceClient) {
    fun toolCatalog(): JSONArray = JSONArray().apply {
        put(tool("list_repositories", "List repositories accessible to the connected GitHub account.", JSONObject()))
        put(tool("read_file", "Read a UTF-8 file from a repository branch.",
            schema("repository", "path", "branch")))
        put(tool("create_branch", "Create a working branch from an existing base branch.",
            schema("repository", "branch", "base")))
        put(tool("write_file", "Create or replace a UTF-8 file on a working branch.",
            schema("repository", "path", "branch", "content", "message")))
        put(tool("run_build", "Dispatch the repository's configured GitHub Actions workflow.",
            schema("repository", "workflow", "branch")))
        put(tool("get_builds", "Read recent GitHub Actions runs for a branch.",
            schema("repository", "branch")))
        put(tool("open_pull_request", "Open a pull request from a working branch.",
            schema("repository", "title", "description", "head", "base")))
    }

    fun execute(call: JSONObject, userApproved: Boolean): JSONObject {
        val name = call.optString("name")
        val args = call.optJSONObject("arguments") ?: JSONObject()
        return try {
            val result: Any = when (name) {
                "list_repositories" -> JSONArray().apply {
                    github.listRepositories().forEach { repo ->
                        put(JSONObject().put("full_name", repo.fullName)
                            .put("default_branch", repo.defaultBranch).put("private", repo.isPrivate))
                    }
                }
                "read_file" -> github.readFile(repo(args), safePath(args), required(args, "branch"))
                "create_branch" -> {
                    requireApproval(userApproved)
                    val branch = safeBranch(required(args, "branch"))
                    github.createBranch(repo(args), branch, safeBranch(required(args, "base")))
                }
                "write_file" -> {
                    requireApproval(userApproved)
                    val branch = safeBranch(required(args, "branch"))
                    require(branch != "main" && branch != "master") { "Запись напрямую в основную ветку запрещена." }
                    github.writeFile(repo(args), safePath(args), branch,
                        required(args, "content"), required(args, "message"))
                }
                "run_build" -> {
                    requireApproval(userApproved)
                    github.dispatchWorkflow(repo(args), required(args, "workflow"), safeBranch(required(args, "branch")))
                    "Сборка отправлена в GitHub Actions."
                }
                "get_builds" -> github.workflowRuns(repo(args), safeBranch(required(args, "branch")))
                "open_pull_request" -> {
                    requireApproval(userApproved)
                    github.openPullRequest(repo(args), required(args, "title"), required(args, "description"),
                        safeBranch(required(args, "head")), safeBranch(required(args, "base")))
                }
                else -> throw IllegalArgumentException("Неизвестный инструмент: $name")
            }
            JSONObject().put("ok", true).put("tool", name).put("result", result)
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("tool", name)
                .put("error", e.message ?: "Не удалось выполнить действие")
        }
    }

    private fun requireApproval(approved: Boolean) {
        require(approved) { "Требуется подтверждение пользователя перед изменением GitHub или запуском сборки." }
    }

    private fun repo(args: JSONObject): String {
        val value = required(args, "repository")
        require(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(value)) { "Некорректное имя репозитория." }
        return value
    }

    private fun safePath(args: JSONObject): String {
        val value = required(args, "path")
        require(!value.startsWith("/") && value.split("/").none { it == ".." || it.isBlank() }) {
            "Недопустимый путь к файлу."
        }
        return value
    }

    private fun safeBranch(value: String): String {
        require(value.isNotBlank() && !value.startsWith("-") && !value.contains("..") &&
            value.matches(Regex("[A-Za-z0-9._/-]{1,120}"))) { "Недопустимое имя ветки." }
        return value
    }

    private fun required(args: JSONObject, key: String): String =
        args.optString(key).trim().also { require(it.isNotBlank()) { "Не задан параметр: $key" } }

    private fun schema(vararg fields: String) = JSONObject().put("required", JSONArray().apply { fields.forEach { put(it) } })
    private fun tool(name: String, description: String, parameters: JSONObject) =
        JSONObject().put("name", name).put("description", description).put("parameters", parameters)
}
