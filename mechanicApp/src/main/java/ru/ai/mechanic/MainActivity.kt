package ru.ai.mechanic

import android.Manifest
import androidx.appcompat.app.AppCompatActivity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.content.Intent
import android.graphics.Color
import android.widget.FrameLayout
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {
    private lateinit var root: LinearLayout
    private lateinit var preview: PreviewView
    private var imageCapture: ImageCapture? = null
    private val scanHandler = Handler(Looper.getMainLooper())
    private var liveScan = false
    private lateinit var status: TextView
    private lateinit var answer: TextView
    private lateinit var input: EditText
    private lateinit var profile: Spinner
    private lateinit var tts: TextToSpeech
    private var speech: SpeechRecognizer? = null
    private val http = OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build()
    private val prefs by lazy {
        val master = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(this, "mechanic_secure", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        buildScreen()
        if (hasCamera()) startCamera() else ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 20)
    }

    private fun buildScreen() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 12); setBackgroundColor(Color.rgb(17, 24, 39)) }
        val header = TextView(this).apply { text = "⚙  AI МЕХАНИК"; textSize = 23f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(4,8,4,12) }
        root.addView(header)
        profile = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("КАМАЗ", "Лада Приора хэтчбек 2009"))
        }
        root.addView(profile)
        val cameraFrame = FrameLayout(this)
        preview = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        cameraFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
        root.addView(cameraFrame, LinearLayout.LayoutParams(-1, 0, 1.1f))
        status = TextView(this).apply {
            text = "КАМЕРА ГОТОВА • локальная модель автомобильных деталей ещё обучается"
            textSize = 12f; setTextColor(Color.rgb(255, 205, 90)); setPadding(4,8,4,8)
        }
        root.addView(status)
        answer = TextView(this).apply {
            text = "Привет! Я помогу разбирать неисправности и объяснять ремонт. Сначала опиши симптом или задай вопрос."
            textSize = 15f; setTextColor(Color.WHITE); setPadding(8,10,8,10)
        }
        val scroll = ScrollView(this).apply { addView(answer) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 0.8f))
        input = EditText(this).apply { hint = "Например: стартер щёлкает, но не крутит"; setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY) }
        root.addView(input)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        actions.addView(makeButton("Спросить") { ask(input.text.toString()) }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(makeButton("🎙 Голос") { listen() }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(makeButton("▶ Живой ИИ") { toggleLiveScan() }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(makeButton("API-ключи") { keyDialog() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)
        setContentView(root)
    }

    private fun makeButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label; setOnClickListener { action() }
    }

    private fun keyDialog() {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0) }
        val pemius = EditText(this).apply {
            hint = "Pemius API key"
            inputType = 129
            setText(prefs.getString("api_key", ""))
        }
        panel.addView(pemius)
        AlertDialog.Builder(this).setTitle("Pemius API")
            .setMessage("Нужен только ключ Pemius. Он хранится в зашифрованном хранилище телефона. Для распознавания деталей внешний API не используется: модель должна работать локально.")
            .setView(panel).setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putString("api_key", pemius.text.toString().trim()).apply()
                status.text = "Ключ Pemius сохранён на устройстве"
            }.setNegativeButton("Отмена", null).show()
    }

    private fun toggleLiveScan() {
        AlertDialog.Builder(this)
            .setTitle("Автораспознавание деталей")
            .setMessage("В этой сборке ещё нет обученной модели автомобильных деталей. Я убрал Gemini и не буду показывать выдуманные подписи. Следующий этап — обучить модель на размеченных фотографиях КАМАЗа и Приоры и встроить её в приложение.")
            .setPositiveButton("Понятно", null)
            .show()
    }

    private fun ask(question: String) {
        if (question.isBlank()) return
        val key = prefs.getString("api_key", "").orEmpty()
        if (key.isBlank()) { keyDialog(); return }
        val vehicle = profile.selectedItem.toString()
        answer.text = "Ты: $question\n\nAI Механик: думаю…"
        status.text = "Отправляю запрос в Pemius…"
        val payload = JSONObject().apply {
            put("model", "gpt-6-luna")
            put("max_tokens", 700)
            put("messages", org.json.JSONArray().put(JSONObject().put("role","system").put("content",
                "Ты — осторожный русскоязычный автомеханик-консультант. Транспорт: $vehicle. Уточняй симптомы, давай пошаговые безопасные проверки. Не выдумывай диагноз по отсутствующему изображению. Для тормозов, рулевого управления и подъёма машины предупреждай о рисках."))
                .put(JSONObject().put("role","user").put("content", question)))
        }
        val body = payload.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("https://pemius.com/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .post(body).build()
        Thread {
            try {
                http.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IOException("Pemius HTTP ${response.code}: $raw")
                    val text = JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
                    runOnUiThread {
                        answer.text = "Ты: $question\n\nAI Механик: $text"
                        status.text = "Ответ получен • Pemius API"
                        if (text.isNotBlank()) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mechanic-answer")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Ошибка API"; answer.text = "Не удалось получить ответ: ${e.message}\nПроверь ключ, баланс и доступность Pemius." }
            }
        }.start()
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.text = "Распознавание речи недоступно на устройстве"; return }
        speech?.destroy()
        speech = SpeechRecognizer.createSpeechRecognizer(this)
        speech?.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { status.text = "Слушаю… говори" }
            override fun onResults(results: Bundle?) {
                val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                input.setText(words); ask(words)
            }
            override fun onError(error: Int) { status.text = "Не удалось распознать речь (код $error)" }
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onRmsChanged(rmsdB: Float) {}
        })
        speech?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU"))
    }

    private fun hasCamera() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val previewUseCase = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            imageCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            try { provider.unbindAll(); provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewUseCase, imageCapture) }
            catch (e: Exception) { status.text = "Не удалось запустить камеру: ${e.message}" }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 20 && hasCamera()) startCamera() else status.text = "Для камеры нужно разрешение"
    }
    override fun onInit(statusCode: Int) { if (statusCode == TextToSpeech.SUCCESS) tts.language = Locale("ru") }
    override fun onDestroy() { liveScan = false; scanHandler.removeCallbacks(liveFrameTask); speech?.destroy(); tts.stop(); tts.shutdown(); super.onDestroy() }
}