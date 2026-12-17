package ru.ai.mechanic

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.media.Image
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

private data class DetectedPart(val label: String, val confidence: Float, val x: Float, val y: Float, val w: Float, val h: Float)

private class DetectionOverlay(context: android.content.Context) : View(context) {
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(80, 230, 150); style = Paint.Style.STROKE; strokeWidth = 3.5f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 8, 18, 30) }
    private var parts: List<DetectedPart> = emptyList()
    private var sourceWidth = 4
    private var sourceHeight = 3

    fun show(parts: List<DetectedPart>, width: Int, height: Int) {
        this.parts = parts
        sourceWidth = max(1, width)
        sourceHeight = max(1, height)
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        val drawW = sourceWidth * scale
        val drawH = sourceHeight * scale
        val offsetX = (width - drawW) / 2f
        val offsetY = (height - drawH) / 2f
        for (part in parts) {
            val left = offsetX + part.x.coerceIn(0f, 1f) * drawW
            val top = offsetY + part.y.coerceIn(0f, 1f) * drawH
            val right = left + part.w.coerceIn(0f, 1f) * drawW
            val bottom = top + part.h.coerceIn(0f, 1f) * drawH
            canvas.drawRoundRect(left, top, right, bottom, 10f, 10f, boxPaint)
            val label = "${part.label}  ${(part.confidence * 100).toInt()}%"
            val labelWidth = textPaint.measureText(label) + 22f
            val labelTop = max(0f, top - 48f)
            canvas.drawRoundRect(left, labelTop, left + labelWidth, labelTop + 43f, 8f, 8f, bgPaint)
            canvas.drawText(label, left + 10f, labelTop + 31f, textPaint)
        }
    }
}

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {
    private lateinit var root: LinearLayout
    private lateinit var preview: PreviewView
    private lateinit var overlay: DetectionOverlay
    private lateinit var status: TextView
    private lateinit var answer: TextView
    private lateinit var input: EditText
    private lateinit var profile: Spinner
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    private var speakEnabled = true
    private var speech: SpeechRecognizer? = null
    private var scanning = false
    private var lastScanAt = 0L
    private var lastSpokenLabel = ""
    @Volatile private var lastFrameJpeg: ByteArray? = null
    @Volatile private var lastDetectedLabels: List<String> = emptyList()
    private val requestInFlight = AtomicBoolean(false)
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val http = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    private val prefs by lazy {
        val master = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            this, "mechanic_secure", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        buildScreen()
        requestMissingPermissions()
    }

    private fun buildScreen() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 8)
            setBackgroundColor(Color.rgb(17, 24, 39))
        }
        root.addView(TextView(this).apply {
            text = "⚙  AI МЕХАНИК"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(4, 6, 4, 8)
        })

        profile = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("КАМАЗ", "Лада Приора хэтчбек 2009"))
        }
        root.addView(profile)

        val cameraFrame = FrameLayout(this)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        overlay = DetectionOverlay(this)
        cameraFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
        cameraFrame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(cameraFrame, LinearLayout.LayoutParams(-1, 0, 1.15f))

        status = TextView(this).apply {
            text = "Камера: ожидание разрешения"
            textSize = 12f
            setTextColor(Color.rgb(255, 205, 90))
            setPadding(4, 7, 4, 7)
        }
        root.addView(status)

        answer = TextView(this).apply {
            text = "AI Механик готов помочь. Наведи камеру на узел и включи распознавание либо задай вопрос."
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(8, 8, 8, 8)
        }
        root.addView(ScrollView(this).apply { addView(answer) }, LinearLayout.LayoutParams(-1, 0, 0.65f))

        input = EditText(this).apply {
            hint = "Опиши неисправность или задай вопрос"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setSingleLine(false)
        }
        root.addView(input)

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row1.addView(makeButton("Спросить") { ask(input.text.toString()) }, LinearLayout.LayoutParams(0, -2, 1f))
        row1.addView(makeButton("🎙 Голос") { listen() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row2.addView(makeButton("▶ Сканировать") { toggleLiveScan() }, LinearLayout.LayoutParams(0, -2, 1f))
        row2.addView(makeButton("🔊 Озвучка: ВКЛ") {
            speakEnabled = !speakEnabled
            (it as Button).text = if (speakEnabled) "🔊 Озвучка: ВКЛ" else "🔇 Озвучка: ВЫКЛ"
            if (!speakEnabled && ttsReady) tts.stop()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row2.addView(makeButton("Исправить") { correctionDialog() }, LinearLayout.LayoutParams(0, -2, 1f))
        row2.addView(makeButton("API-ключ") { keyDialog() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row2)
        setContentView(root)
    }

    private fun makeButton(label: String, action: (View) -> Unit) = Button(this).apply {
        text = label
        textSize = 11f
        setOnClickListener { action(it) }
    }

    private fun requestMissingPermissions() {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.CAMERA)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.RECORD_AUDIO)
        if (missing.isEmpty()) startCamera()
        else ActivityCompat.requestPermissions(this, missing.toTypedArray(), 20)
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
            .setMessage("Используется только Pemius API. Ключ хранится в зашифрованном хранилище телефона. Не отправляй его никому.")
            .setView(panel).setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putString("api_key", pemius.text.toString().trim()).apply()
                status.text = "Ключ Pemius сохранён"
            }.setNegativeButton("Отмена", null).show()
    }

    private fun toggleLiveScan() {
        val key = prefs.getString("api_key", "").orEmpty()
        if (key.isBlank()) { keyDialog(); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestMissingPermissions(); return
        }
        scanning = !scanning
        overlay.show(emptyList(), 4, 3)
        lastSpokenLabel = ""
        status.text = if (scanning) "Распознавание включено • анализ кадров через Pemius Vision" else "Распознавание остановлено"
        (root.getChildAt(root.childCount - 1) as? LinearLayout)?.let { row ->
            (row.getChildAt(0) as? Button)?.text = if (scanning) "■ Стоп скан" else "▶ Сканировать"
        }
    }

    private fun ask(question: String) {
        if (question.isBlank()) return
        val key = prefs.getString("api_key", "").orEmpty()
        if (key.isBlank()) { keyDialog(); return }
        val vehicle = profile.selectedItem.toString()
        answer.text = "Ты: $question\n\nAI Механик: думаю…"
        status.text = "Отправляю запрос в Pemius…"
        val payload = JSONObject().apply {
            put("model", "gpt-6-1-sol")
            put("max_tokens", 700)
            put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content",
                    "Ты — внимательный русскоязычный автомеханик-консультант. Транспорт: $vehicle. Отвечай по делу, пошагово. Не выдумывай факты. Для тормозов, рулевого управления и подъёма машины предупреждай о рисках."))
                .put(JSONObject().put("role", "user").put("content", question)))
        }
        executePemius(payload) { text ->
            answer.text = "Ты: $question\n\nAI Механик: $text"
            status.text = "Ответ получен • Pemius"
            speak(text)
        }
    }

    private fun listen() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 21)
            status.text = "Разреши доступ к микрофону"
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "На телефоне нет службы распознавания речи. Установи/включи службу Speech Services."
            return
        }
        speech?.destroy()
        speech = SpeechRecognizer.createSpeechRecognizer(this)
        speech?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { status.text = "Слушаю… говори" }
            override fun onResults(results: Bundle?) {
                val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                input.setText(words)
                if (words.isNotBlank()) ask(words) else status.text = "Речь не распознана, попробуй ещё раз"
            }
            override fun onError(error: Int) { status.text = "Ошибка распознавания речи: код $error. Проверь службу речи и интернет." }
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { status.text = "Обрабатываю речь…" }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onRmsChanged(rmsdB: Float) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speech?.startListening(intent)
    }

    private fun speak(text: String) {
        if (speakEnabled && ttsReady && text.isNotBlank()) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mechanic-answer-${System.currentTimeMillis()}")
        }
    }

    private fun startCamera() {
        status.text = "Запускаю камеру…"
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val previewUseCase = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(android.util.Size(640, 480))
                    .build()
                analysis.setAnalyzer(cameraExecutor) { image ->
                    try { processCameraFrame(image) } catch (_: Exception) { } finally { image.close() }
                }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewUseCase, analysis)
                status.text = "Камера работает • нажми «Сканировать» для поиска деталей"
            } catch (e: Exception) {
                status.text = "Ошибка запуска камеры: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processCameraFrame(image: ImageProxy) {
        if (!scanning || requestInFlight.get()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastScanAt < 3500) return
        val key = prefs.getString("api_key", "").orEmpty()
        if (key.isBlank()) {
            runOnUiThread { status.text = "Введи Pemius API-ключ" }
            scanning = false
            return
        }
        val jpeg = imageToJpeg(image) ?: return
        lastScanAt = now
        requestInFlight.set(true)
        lastFrameJpeg = jpeg.first
        val b64 = android.util.Base64.encodeToString(jpeg.first, android.util.Base64.NO_WRAP)
        analyzeWithVision(b64, jpeg.second.first, jpeg.second.second)
    }

    private fun imageToJpeg(proxy: ImageProxy): Pair<ByteArray, Pair<Int, Int>>? {
        val image = proxy.image ?: return null
        val width = image.width
        val height = image.height
        val nv21 = yuv420ToNv21(image) ?: return null
        val out = ByteArrayOutputStream()
        val yuv = YuvImage(nv21, ImageFormat.NV21, width, height, null)
        if (!yuv.compressToJpeg(Rect(0, 0, width, height), 68, out)) return null
        var bitmap = BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size()) ?: return null
        val rotation = proxy.imageInfo.rotationDegrees
        if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }
        val maxSide = 640
        val ratio = min(1f, maxSide.toFloat() / max(bitmap.width, bitmap.height))
        if (ratio < 1f) bitmap = Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
        val finalOut = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 62, finalOut)
        val dims = Pair(bitmap.width, bitmap.height)
        bitmap.recycle()
        return Pair(finalOut.toByteArray(), dims)
    }

    private fun yuv420ToNv21(image: Image): ByteArray? {
        val w = image.width
        val h = image.height
        val ySize = w * h
        val output = ByteArray(ySize + ySize / 2)
        val y = image.planes[0]
        val u = image.planes[1]
        val v = image.planes[2]
        var pos = 0
        val yBuffer = y.buffer
        for (row in 0 until h) {
            for (col in 0 until w) {
                output[pos++] = yBuffer.get(row * y.rowStride + col * y.pixelStride)
            }
        }
        val uBuffer = u.buffer
        val vBuffer = v.buffer
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                output[pos++] = vBuffer.get(row * v.rowStride + col * v.pixelStride)
                output[pos++] = uBuffer.get(row * u.rowStride + col * u.pixelStride)
            }
        }
        return output
    }

    private fun analyzeWithVision(base64: String, frameWidth: Int, frameHeight: Int) {
        val vehicle = profile.selectedItem?.toString() ?: "автомобиль"
        val correctionContext = loadRecentCorrections()
        val prompt = """
            Ты анализируешь кадр камеры механика. Транспорт выбран пользователем: $vehicle.
            Найди только те автомобильные детали и узлы, которые действительно различимы на изображении.
            Не угадывай скрытые детали и не называй неопределённые объекты. Если уверенность ниже 0.60, не включай объект.
            Верни СТРОГО JSON без markdown: {"objects":[{"label":"короткое название детали по-русски","confidence":0.0,"box":[x,y,width,height],"note":"короткое пояснение"}],"summary":"одно короткое предложение"}.
            Координаты box нормализованы от 0 до 1 относительно всего изображения: x,y — левый верхний угол, width,height — размеры рамки.
            Максимум 6 объектов. Если детали неразличимы, верни пустой objects и объясни это в summary.
            Учитывай подтверждённые пользователем поправки из его локальной истории (это примеры, а не безусловные правила):
            $correctionContext
        """.trimIndent()
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64,$base64").put("detail", "low")))
        val payload = JSONObject().apply {
            put("model", "gpt-6-luna")
            put("max_tokens", 450)
            put("temperature", 0.1)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        }
        Thread {
            try {
                val responseText = postPemius(payload)
                val clean = responseText.substring(responseText.indexOf('{').coerceAtLeast(0), responseText.lastIndexOf('}') + 1)
                val result = JSONObject(clean)
                val objects = result.optJSONArray("objects") ?: JSONArray()
                val found = mutableListOf<DetectedPart>()
                val notes = mutableListOf<String>()
                for (i in 0 until objects.length()) {
                    val item = objects.optJSONObject(i) ?: continue
                    val confidence = item.optDouble("confidence", 0.0).toFloat()
                    val box = item.optJSONArray("box") ?: continue
                    if (confidence < 0.60f || box.length() < 4) continue
                    val label = item.optString("label", "Деталь")
                    found.add(DetectedPart(label, confidence,
                        box.optDouble(0).toFloat(), box.optDouble(1).toFloat(),
                        box.optDouble(2).toFloat(), box.optDouble(3).toFloat()))
                    val note = item.optString("note", "")
                    if (note.isNotBlank()) notes.add("$label — $note")
                }
                val summary = result.optString("summary", "Анализ кадра завершён")
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    lastDetectedLabels = found.map { it.label }
                    overlay.show(found, frameWidth, frameHeight)
                    answer.text = if (notes.isEmpty()) summary else "$summary\n\n" + notes.joinToString("\n")
                    status.text = if (found.isEmpty()) "На кадре нет уверенно распознанных деталей • повторяю анализ" else "Найдено объектов: ${found.size} • Pemius Vision"
                    val firstLabel = found.firstOrNull()?.label.orEmpty()
                    if (firstLabel.isNotBlank() && firstLabel != lastSpokenLabel) {
                        lastSpokenLabel = firstLabel
                        speak("Вижу: $firstLabel")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "Ошибка анализа кадра: ${e.message}"
                        answer.text = "Не удалось распознать изображение. Проверь поддержку vision у модели и доступность Pemius."
                    }
                }
            } finally {
                requestInFlight.set(false)
            }
        }.start()
    }


    private fun correctionDialog() {
        val frame = lastFrameJpeg
        if (frame == null) {
            status.text = "Сначала включи сканирование и дождись анализа кадра"
            return
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
        }
        val predicted = EditText(this).apply {
            hint = "Что приложение распознало неверно?"
            setText(lastDetectedLabels.joinToString(", "))
        }
        val correct = EditText(this).apply {
            hint = "Как правильно называется деталь?"
        }
        val note = EditText(this).apply {
            hint = "Уточнение (необязательно)"
        }
        panel.addView(predicted)
        panel.addView(correct)
        panel.addView(note)
        AlertDialog.Builder(this)
            .setTitle("Обучение на твоей поправке")
            .setMessage("Поправка и кадр сохранятся только на телефоне. Они будут использоваться как примеры в следующих запросах. Это не меняет веса нейросети автоматически.")
            .setView(panel)
            .setPositiveButton("Сохранить") { _, _ ->
                val correction = correct.text.toString().trim()
                if (correction.isBlank()) {
                    status.text = "Введи правильное название детали"
                    return@setPositiveButton
                }
                try {
                    saveCorrection(frame, predicted.text.toString().trim(), correction, note.text.toString().trim())
                    status.text = "Поправка сохранена • буду учитывать её в следующих анализах"
                    answer.text = "Запомнил поправку: $correction"
                } catch (e: Exception) {
                    status.text = "Не удалось сохранить поправку: ${e.message}"
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun correctionFile() = java.io.File(filesDir, "mechanic_corrections.jsonl")

    private fun saveCorrection(frame: ByteArray, predicted: String, corrected: String, note: String) {
        val directory = java.io.File(filesDir, "correction_images")
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Не удалось создать папку примеров")
        val id = UUID.randomUUID().toString()
        val imageFile = java.io.File(directory, "$id.jpg")
        imageFile.writeBytes(frame)
        val record = JSONObject().apply {
            put("id", id)
            put("vehicle", profile.selectedItem?.toString() ?: "не указан")
            put("image", "correction_images/$id.jpg")
            put("predicted", predicted)
            put("corrected", corrected)
            put("note", note)
            put("created_at", System.currentTimeMillis())
        }
        try {
            correctionFile().appendText(record.toString() + "\\n")
        } catch (e: Exception) {
            imageFile.delete()
            throw e
        }
        // Keep the private on-device correction set bounded.
        val lines = correctionFile().readLines()
        if (lines.size > 100) {
            val removed = lines.take(lines.size - 100)
            removed.forEach { line ->
                try {
                    val old = JSONObject(line)
                    java.io.File(filesDir, old.optString("image")).delete()
                } catch (_: Exception) { }
            }
            correctionFile().writeText(lines.takeLast(100).joinToString("\\n", postfix = "\\n"))
        }
    }

    private fun loadRecentCorrections(): String {
        val file = correctionFile()
        if (!file.exists()) return "Пока нет поправок пользователя."
        return file.readLines().takeLast(8).mapNotNull { line ->
            try {
                val item = JSONObject(line)
                "Для ${item.optString("vehicle")}: вместо «${item.optString("predicted")}» пользователь подтвердил «${item.optString("corrected")}». Примечание: ${item.optString("note")}"
            } catch (_: Exception) { null }
        }.joinToString("\\n").ifBlank { "Пока нет поправок пользователя." }
    }

    private fun executePemius(payload: JSONObject, onSuccess: (String) -> Unit) {
        Thread {
            try {
                val result = postPemius(payload)
                runOnUiThread { if (!isFinishing && !isDestroyed) onSuccess(result) }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "Ошибка Pemius API"
                        answer.text = "Не удалось получить ответ: ${e.message}\nПроверь ключ, баланс и доступность Pemius."
                    }
                }
            }
        }.start()
    }

    private fun postPemius(payload: JSONObject): String {
        val key = prefs.getString("api_key", "").orEmpty()
        if (key.isBlank()) throw IOException("Не указан API-ключ")
        val body = payload.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("https://pemius.com/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .post(body).build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Pemius HTTP ${response.code}: $raw")
            val content = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content")
            if (content.isBlank()) throw IOException("Пустой ответ модели")
            return content
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        val cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val audioGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (cameraGranted) startCamera()
        status.text = when {
            cameraGranted && audioGranted -> "Камера и микрофон разрешены"
            cameraGranted -> "Камера работает • разреши микрофон для голосового ввода"
            audioGranted -> "Микрофон разрешён • для камеры нужно разрешение"
            else -> "Нужны разрешения камеры и микрофона для всех функций"
        }
        if (requestCode == 21 && audioGranted) listen()
    }

    override fun onInit(statusCode: Int) {
        if (statusCode == TextToSpeech.SUCCESS) {
            val languageResult = tts.setLanguage(Locale.forLanguageTag("ru-RU"))
            ttsReady = languageResult != TextToSpeech.LANG_MISSING_DATA &&
                languageResult != TextToSpeech.LANG_NOT_SUPPORTED
            runOnUiThread {
                if (ttsReady) status.text = "Озвучка ответов готова"
                else status.text = "На телефоне не установлен русский голос TTS"
            }
        } else {
            ttsReady = false
            runOnUiThread { status.text = "Системная озвучка недоступна на телефоне" }
        }
    }

    override fun onDestroy() {
        scanning = false
        speech?.destroy()
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
