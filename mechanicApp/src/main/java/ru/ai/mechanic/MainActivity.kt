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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.BitmapFactory
import android.util.Base64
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
    private lateinit var detectionOverlay: DetectionOverlay
    private var imageCapture: ImageCapture? = null
    private val scanHandler = Handler(Looper.getMainLooper())
    private var liveScan = false
    private var frameBusy = false
    private var lastSpokenSignature = ""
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
        detectionOverlay = DetectionOverlay(this)
        cameraFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
        cameraFrame.addView(detectionOverlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(cameraFrame, LinearLayout.LayoutParams(-1, 0, 1.1f))
        status = TextView(this).apply {
            text = "КАМЕРА ГОТОВА • распознавание деталей требует отдельной модели зрения"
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
        val pemius = EditText(this).apply { hint = "Pemius API key"; inputType = 129; setText(prefs.getString("api_key", "")) }
        val vision = EditText(this).apply { hint = "Google Gemini API key (для камеры)"; inputType = 129; setText(prefs.getString("vision_key", "")) }
        panel.addView(pemius); panel.addView(vision)
        AlertDialog.Builder(this).setTitle("Ключи ИИ")
            .setMessage("Pemius — разговор и ремонтные инструкции. Gemini — анализ фото деталей. Оба ключа хранятся зашифрованно на телефоне.")
            .setView(panel).setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putString("api_key", pemius.text.toString().trim())
                    .putString("vision_key", vision.text.toString().trim()).apply()
                status.text = "Ключи сохранены на устройстве"
            }.setNegativeButton("Отмена", null).show()
    }

    private fun toggleLiveScan() {
        if (liveScan) {
            liveScan = false
            scanHandler.removeCallbacks(liveFrameTask)
            status.text = "Живое распознавание остановлено"
            return
        }
        if (prefs.getString("vision_key", "").isNullOrBlank()) {
            keyDialog()
            status.text = "Добавь Gemini API key, чтобы включить анализ видеопотока"
            return
        }
        liveScan = true
        lastSpokenSignature = ""
        status.text = "Живой ИИ включён • анализ кадров примерно раз в 3 секунды"
        scanHandler.post(liveFrameTask)
    }

    private val liveFrameTask = object : Runnable {
        override fun run() {
            if (!liveScan || frameBusy) return
            captureFrameForVision(true)
        }
    }

    private fun analyzeCamera() = captureFrameForVision(false)

    private fun captureFrameForVision(isLive: Boolean) {
        val key = prefs.getString("vision_key", "").orEmpty()
        if (key.isBlank()) { if (isLive) toggleLiveScan() else keyDialog(); return }
        val capture = imageCapture
        if (capture == null) { status.text = "Камера ещё запускается"; scheduleNextFrame(); return }
        frameBusy = true
        if (!isLive) status.text = "Снимаю кадр для распознавания…"
        val file = File(cacheDir, "mechanic-camera.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(options, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onError(exception: ImageCaptureException) {
                frameBusy = false
                status.text = "Не удалось получить кадр: ${exception.message}"
                scheduleNextFrame()
            }
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                try {
                    val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: throw IOException("Не удалось прочитать кадр")
                    val scaled = if (bitmap.width > 1280) Bitmap.createScaledBitmap(bitmap, 1280, (bitmap.height * 1280f / bitmap.width).toInt(), true) else bitmap
                    val bytes = java.io.ByteArrayOutputStream().use { out -> scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 78, out); out.toByteArray() }
                    if (scaled !== bitmap) scaled.recycle()
                    bitmap.recycle()
                    sendImageToVision(Base64.encodeToString(bytes, Base64.NO_WRAP), key)
                } catch (e: Exception) {
                    frameBusy = false
                    status.text = "Ошибка подготовки кадра: ${e.message}"
                    scheduleNextFrame()
                }
            }
        })
    }

    private fun scheduleNextFrame() {
        if (liveScan && !isFinishing) scanHandler.postDelayed(liveFrameTask, 3000)
    }

    private fun sendImageToVision(encoded: String, key: String) {
        status.text = "ИИ анализирует текущий кадр…"
        val vehicle = profile.selectedItem.toString()
        val prompt = """Ты — помощник по диагностике автомобилей и грузовиков. На кадре транспорт: $vehicle.
Определи только отчётливо видимые детали. Верни строго JSON без markdown:
{"voice_summary":"Короткое естественное объяснение вслух на русском, до 20 слов","parts":[{"name":"название детали","description":"что это и для чего","box_2d":[ymin,xmin,ymax,xmax],"confidence":0.0}]}
Координаты box_2d — целые числа от 0 до 1000 относительно всего изображения: сверху, слева, снизу, справа.
Не угадывай скрытые детали. Если нет уверенности, верни {"voice_summary":"Не могу уверенно определить детали","parts":[]}. Не диагностируй поломку только по внешнему виду."""
        val part = JSONObject().put("inline_data", JSONObject().put("mime_type","image/jpeg").put("data",encoded))
        val textPart = JSONObject().put("text",prompt)
        val payload = JSONObject().put("contents", org.json.JSONArray().put(JSONObject().put("parts",org.json.JSONArray().put(part).put(textPart))))
            .put("generationConfig", JSONObject().put("temperature",0.1).put("responseMimeType","application/json"))
        val request = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${java.net.URLEncoder.encode(key, "UTF-8")}")
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        Thread {
            try {
                http.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IOException("Gemini HTTP ${response.code}: $raw")
                    val result = JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                    val clean = result.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                    val visionJson = JSONObject(clean)
                    val parts = visionJson.optJSONArray("parts") ?: org.json.JSONArray()
                    val boxes = ArrayList<DetectionOverlay.DetectedPart>()
                    val descriptions = StringBuilder()
                    val spokenSummary = visionJson.optString("voice_summary", "")
                    for (i in 0 until parts.length()) {
                        val item = parts.getJSONObject(i)
                        val box = item.optJSONArray("box_2d") ?: continue
                        if (box.length() < 4) continue
                        val coords = FloatArray(4) { n -> box.optDouble(n, 0.0).toFloat().coerceIn(0f,1000f) }
                        val name = item.optString("name","Деталь")
                        val confidence = item.optDouble("confidence",0.0).toFloat()
                        if (confidence >= 0.35f) boxes.add(DetectionOverlay.DetectedPart(name, coords, confidence))
                        descriptions.append("• ").append(name).append(" — ").append(item.optString("description"))
                            .append(" (уверенность ").append((confidence*100).toInt()).append("%)\n")
                    }
                    runOnUiThread {
                        detectionOverlay.setParts(boxes)
                        answer.text = if (descriptions.isEmpty()) "Пока не удалось уверенно определить детали. Наведи камеру ближе и обеспечь хорошее освещение." else "Детали в текущем кадре:\n\n$descriptions\nПодписи обновляются по мере движения камеры. ИИ может ошибаться."
                        status.text = if (liveScan) "Живой анализ • найдено деталей: ${boxes.size}" else "Анализ кадра завершён • ${boxes.size} деталей"
                        val signature = boxes.map { it.name }.distinct().sorted().joinToString("|")
                        if (liveScan && signature.isNotBlank() && signature != lastSpokenSignature) {
                            lastSpokenSignature = signature
                            val narration = spokenSummary.ifBlank { "В кадре: " + boxes.joinToString(", ") { it.name } }
                            tts.speak(narration, TextToSpeech.QUEUE_FLUSH, null, "live-mechanic-narration")
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Ошибка распознавания"; answer.text = "Gemini не смог проанализировать кадр: ${e.message}" }
            } finally {
                runOnUiThread { frameBusy = false; scheduleNextFrame() }
            }
        }.start()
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
    private class DetectionOverlay(context: android.content.Context) : View(context) {
        data class DetectedPart(val name: String, val box: FloatArray, val confidence: Float)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var items: List<DetectedPart> = emptyList()
        fun setParts(parts: List<DetectedPart>) { items = parts; invalidate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            for (item in items) {
                val b = item.box
                val rect = RectF(b[1] / 1000f * width, b[0] / 1000f * height, b[3] / 1000f * width, b[2] / 1000f * height)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 4f; paint.color = Color.YELLOW
                canvas.drawRect(rect, paint)
                paint.style = Paint.Style.FILL; paint.color = Color.argb(210, 0, 0, 0)
                val labelWidth = paint.measureText(item.name) + 20f
                val top = (rect.top - 42f).coerceAtLeast(0f)
                canvas.drawRect(rect.left, top, (rect.left + labelWidth).coerceAtMost(width.toFloat()), top + 38f, paint)
                paint.color = Color.WHITE; paint.textSize = 27f
                canvas.drawText(item.name, rect.left + 10f, top + 28f, paint)
            }
        }
    }

    override fun onInit(statusCode: Int) { if (statusCode == TextToSpeech.SUCCESS) tts.language = Locale("ru") }
    override fun onDestroy() { liveScan = false; scanHandler.removeCallbacks(liveFrameTask); speech?.destroy(); tts.stop(); tts.shutdown(); super.onDestroy() }
}