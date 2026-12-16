package ru.vasyok.app

/** Creates a clean Android starter project as one atomic Git commit. */
object AppFactory {
    data class Result(val directory: String, val fileCount: Int, val commitSha: String)

    fun create(
        github: GitHubWorkspaceClient,
        repo: String,
        branch: String,
        projectName: String,
        packageName: String,
        directory: String
    ): Result {
        require(branch.startsWith("absolute-agent/")) {
            "Создавать проекты можно только в отдельной ветке absolute-agent/*."
        }
        require(Regex("^[A-Za-z0-9][A-Za-z0-9 _-]{0,59}$").matches(projectName)) {
            "Название проекта должно содержать только латинские буквы, цифры, пробел, дефис или подчёркивание."
        }
        val slug = projectName.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')
        require(slug.isNotBlank() && slug.length <= 48) { "Укажи короткое название проекта латиницей." }
        require(Regex("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*)+$").matches(packageName) &&
            packageName.length <= 120) { "Package name должен выглядеть как com.example.myapp." }
        val expectedDirectory = "apps/$slug"
        require(directory == expectedDirectory) { "Путь проекта должен быть $expectedDirectory." }

        val existing = github.listFiles(repo, branch)
        require(!existing.optBoolean("truncated")) { "Не удалось полностью проверить файлы ветки; создание отменено ради сохранности проекта." }
        val paths = existing.optJSONArray("files") ?: org.json.JSONArray()
        for (i in 0 until paths.length()) {
            val path = paths.optJSONObject(i)?.optString("path").orEmpty()
            require(path != directory && !path.startsWith("$directory/")) {
                "Папка $directory уже содержит файлы. Выбери другое название."
            }
        }

        val packagePath = packageName.replace('.', '/')
        val root = "$directory/"
        val files = linkedMapOf(
            root + "settings.gradle.kts" to """
                pluginManagement {
                    repositories { google(); mavenCentral(); gradlePluginPortal() }
                }
                dependencyResolutionManagement {
                    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                    repositories { google(); mavenCentral() }
                }
                rootProject.name = "$projectName"
                include(":app")
            """.trimIndent() + "\n",
            root + "build.gradle.kts" to """
                plugins {
                    id("com.android.application") version "8.5.2" apply false
                    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
                }
            """.trimIndent() + "\n",
            root + "gradle.properties" to """
                org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8
                android.useAndroidX=true
                kotlin.code.style=official
            """.trimIndent() + "\n",
            root + "app/build.gradle.kts" to """
                plugins {
                    id("com.android.application")
                    id("org.jetbrains.kotlin.android")
                }

                android {
                    namespace = "$packageName"
                    compileSdk = 35

                    defaultConfig {
                        applicationId = "$packageName"
                        minSdk = 24
                        targetSdk = 35
                        versionCode = 1
                        versionName = "1.0"
                    }

                    compileOptions {
                        sourceCompatibility = JavaVersion.VERSION_17
                        targetCompatibility = JavaVersion.VERSION_17
                    }
                    kotlinOptions { jvmTarget = "17" }
                }

                dependencies {
                    testImplementation("junit:junit:4.13.2")
                }
            """.trimIndent() + "\n",
            root + "app/src/main/AndroidManifest.xml" to """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <application
                        android:allowBackup="false"
                        android:label="$projectName"
                        android:supportsRtl="true"
                        android:theme="@android:style/Theme.Material.Light.NoActionBar">
                        <activity
                            android:name=".MainActivity"
                            android:exported="true">
                            <intent-filter>
                                <action android:name="android.intent.action.MAIN" />
                                <category android:name="android.intent.category.LAUNCHER" />
                            </intent-filter>
                        </activity>
                    </application>
                </manifest>
            """.trimIndent() + "\n",
            root + "app/src/main/java/$packagePath/MainActivity.kt" to """
                package $packageName

                import android.app.Activity
                import android.os.Bundle
                import android.view.Gravity
                import android.widget.TextView

                class MainActivity : Activity() {
                    override fun onCreate(savedInstanceState: Bundle?) {
                        super.onCreate(savedInstanceState)
                        val content = TextView(this).apply {
                            text = "Приложение создано Абсолютом"
                            textSize = 22f
                            gravity = Gravity.CENTER
                            setPadding(32, 32, 32, 32)
                        }
                        setContentView(content)
                    }
                }
            """.trimIndent() + "\n",
            root + "app/src/test/java/$packagePath/SmokeTest.kt" to """
                package $packageName

                import org.junit.Assert.assertTrue
                import org.junit.Test

                class SmokeTest {
                    @Test
                    fun projectNameIsNotBlank() {
                        assertTrue("$projectName".isNotBlank())
                    }
                }
            """.trimIndent() + "\n",
            root + "README.md" to """
                # $projectName

                Native Android starter generated by Absolute.

                ## Build

                From this directory, run Gradle test assembleDebug with JDK 17 and Gradle 8.7.

                ## Package

                $packageName

                Minimum Android version: Android 7.0 (API 24).
            """.trimIndent() + "\n"
        )

        val commit = github.writeFiles(repo, branch, files, "Create Android app scaffold: $projectName")
        return Result(directory, files.size, commit)
    }
}
