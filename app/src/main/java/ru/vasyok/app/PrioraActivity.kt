package ru.vasyok.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.*
import android.content.pm.ActivityInfo
import java.util.Locale

/**
 * First dedicated AiМеханик screen. Camera preview and selectable AR-style
 * component labels are real; automatic visual recognition is intentionally
 * not claimed until a verified multimodal Pemius endpoint/model is configured.
 */
class PrioraActivity : Activity(), TextToSpeech.OnInitListener {
    private val green = Color.rgb(38, 255, 112)
    private val dark = Color.rgb(8, 15, 25)
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private lateinit var preview: TextureView
    private lateinit var overlay: TextView
    private lateinit var speech: TextToSpeech
    private var ttsReady = false
    private var selected = "Выбери узел ниже — покажу подсказку и озвучу назначение."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        speech = TextToSpeech(this, this)
        buildScreen()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = speech.setLanguage(Locale("ru", "RU")) >= TextToSpeech.LANG_AVAILABLE
            speech.setSpeechRate(0.92f)
        }
    }

    private fun buildScreen() {
        window.statusBarColor = dark
        window.navigationBarColor = dark
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 14, 16, 12)
            setBackgroundColor(dark)
        }
        root.addView(TextView(this).apply {
            text = "АБСОЛЮТ  /  AiМеханик"
            textSize = 23f; setTextColor(Color.WHITE); setTypeface(null, 1)
        })
        root.addView(TextView(this).apply {
            text = "LADA Priora • хэтчбек • 2008–2009 • 1.6 16V (пока не подтверждено)"
            textSize = 12f; setTextColor(0xFFB8C7D9.toInt()); setPadding(0, 5, 0, 12)
        })
        preview = TextureView(this)
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(preview, FrameLayout.LayoutParams(-1, -1))
        }
        overlay = TextView(this).apply {
            text = "◉ AiМеханик\nКамера готова к запуску"
            textSize = 15f; setTextColor(green); setPadding(12, 10, 12, 10)
            setBackgroundColor(0xB9000000.toInt())
        }
        frame.addView(overlay, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(TextView(this).apply {
            text = "УЗЛЫ ДЛЯ ПОДСКАЗОК"
            textSize = 12f; setTextColor(green); setPadding(0, 12, 0, 5)
        })
        val nodes = listOf("Двигатель", "Охлаждение", "ГРМ", "Датчики", "Генератор", "Тормоза", "Подвеска", "Электрика")
        val grid = GridLayout(this).apply { columnCount = 2 }
        nodes.forEach { node ->
            grid.addView(Button(this).apply {
                text = node; isAllCaps = false
                setTextColor(Color.WHITE); setBackgroundColor(0xFF1C3042.toInt())
                setOnClickListener {
                    selected = "$node: наведи камеру на узел. Перед работой заглуши двигатель и исключи самопроизвольный запуск."
                    this@PrioraActivity.overlay.text = "▣ $node\nЗелёная метка — выбранная область. Это подсказка, не автоматическое распознавание."
                    if (ttsReady) speech.speak(selected, TextToSpeech.QUEUE_FLUSH, null, "node")
                }
            }, GridLayout.LayoutParams().apply {
                width = 0; height = -2; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(3, 3, 3, 3)
            })
        }
        root.addView(grid)
        root.addView(TextView(this).apply {
            text = "Важно: автоматическое распознавание деталей и отправка видеокадров в ИИ ещё не подключены. Не выполняй опасные работы только по подсказке приложения."
            textSize = 11f; setTextColor(0xFFFFD18A.toInt()); setPadding(2, 8, 2, 4)
        })
        val back = Button(this).apply {
            text = "Открыть чат Абсолюта"; isAllCaps = false
            setOnClickListener {
                try {
                    startActivity(Intent(this@PrioraActivity, MainActivity::class.java))
                } catch (e: Exception) {
                    Toast.makeText(this@PrioraActivity, "Не удалось открыть чат: ${e.message ?: "ошибка запуска"}", Toast.LENGTH_LONG).show()
                }
            }
        }
        root.addView(back)
        setContentView(root)
        preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) { startCamera() }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { }
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { closeCamera(); return true }
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) { }
        }
    }

    private fun startCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 41); return
        }
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
                    android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.first()
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    val texture = preview.surfaceTexture ?: return
                    texture.setDefaultBufferSize(preview.width.coerceAtLeast(640), preview.height.coerceAtLeast(480))
                    val surface = Surface(texture)
                    val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                    }
                    device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(value: CameraCaptureSession) {
                            session = value
                            try { value.setRepeatingRequest(request.build(), null, null) } catch (_: Exception) { }
                        }
                        override fun onConfigureFailed(value: CameraCaptureSession) {
                            runOnUiThread { overlay.text = "Не удалось запустить предпросмотр камеры" }
                        }
                    }, null)
                }
                override fun onDisconnected(device: CameraDevice) { device.close(); camera = null }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close(); camera = null
                    runOnUiThread { overlay.text = "Ошибка камеры: $error" }
                }
            }, null)
        } catch (e: Exception) {
            overlay.text = "Камера недоступна: ${e.message ?: "ошибка"}"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
        else overlay.text = "Разреши доступ к камере в настройках Android"
    }

    private fun closeCamera() {
        try { session?.close() } catch (_: Exception) { }
        try { camera?.close() } catch (_: Exception) { }
        session = null; camera = null
    }

    override fun onPause() { closeCamera(); super.onPause() }
    override fun onDestroy() {
        closeCamera()
        if (::speech.isInitialized) { speech.stop(); speech.shutdown() }
        super.onDestroy()
    }
}
