package id.gesturetab.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.util.Size
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult
import id.gesturetab.R
import id.gesturetab.action.ActionExecutor
import id.gesturetab.action.AirDragController
import id.gesturetab.action.GestureActionService
import id.gesturetab.action.PointerOverlay
import id.gesturetab.action.ActionResult
import id.gesturetab.action.ActionType
import id.gesturetab.engine.DragKind
import id.gesturetab.engine.DragListener
import id.gesturetab.engine.GestureEngine
import id.gesturetab.engine.GestureType
import id.gesturetab.engine.HandFrame
import id.gesturetab.engine.PointerListener
import id.gesturetab.engine.Pt
import id.gesturetab.settings.GestureSettings
import id.gesturetab.ui.MainActivity
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground service (tipe camera) yang:
 * 1. Buka kamera depan via CameraX (cuma ImageAnalysis, tanpa preview)
 * 2. Kirim frame ke MediaPipe Gesture Recognizer (mode LIVE_STREAM)
 * 3. Hasilnya diolah GestureEngine → event gesture
 * 4. Event dieksekusi jadi aksi sesuai mapping user
 */
class GestureDetectionService : LifecycleService() {

    private lateinit var settings: GestureSettings
    private lateinit var engine: GestureEngine
    private lateinit var executor: ActionExecutor
    private lateinit var airDrag: AirDragController
    private val pointerOverlay = PointerOverlay()
    private var lastAccessibilityWarn = 0L
    private lateinit var cameraExecutor: ExecutorService

    private var recognizer: GestureRecognizer? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var started = false
    @Volatile private var paused = false
    @Volatile private var screenOn = true
    @Volatile private var useFrontCamera = true
    /** Jarak antar frame yang diproses waktu ada tangan (dari setting FPS). */
    @Volatile private var frameIntervalMs = 33L
    private var lastFrameTime = 0L
    /** Terakhir kali tangan kelihatan; selama masih "anget", kamera diproses kencang. */
    @Volatile private var lastHandSeenAt = 0L

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        engine.config = settings.engineConfig()
        frameIntervalMs = 1000L / settings.fps.coerceIn(10, 30)
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    // Hemat baterai: matiin kamera waktu layar mati
                    screenOn = false
                    unbindCamera()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    if (!paused) bindCamera()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settings = GestureSettings(this)
        executor = ActionExecutor(this)
        cameraExecutor = Executors.newSingleThreadExecutor()
        frameIntervalMs = 1000L / settings.fps.coerceIn(10, 30)
        airDrag = AirDragController(settings)
        val dragListener = object : DragListener {
            override fun onDragStart(kind: DragKind, dir: Int) { mainHandler.post { onDragStarted(kind, dir) } }
            override fun onDragMove(dx: Float, dy: Float) { mainHandler.post { airDrag.move(dx, dy) } }
            override fun onDragEnd() { mainHandler.post { airDrag.end() } }
        }
        val pointerListener = object : PointerListener {
            override fun onPointerShow() { mainHandler.post { onPointerShown() } }
            override fun onPointerMove(x: Float, y: Float) { mainHandler.post { pointerOverlay.moveToFraction(x, y) } }
            override fun onPointerClick(x: Float, y: Float) { mainHandler.post { onPointerClicked(x, y) } }
            override fun onPointerHide() { mainHandler.post { pointerOverlay.hide() } }
        }
        engine = GestureEngine(settings.engineConfig(), dragListener, pointerListener) { gesture ->
            mainHandler.post { onGestureDetected(gesture) }
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                if (started) setPaused(!paused)
                return START_STICKY
            }
        }

        if (!started) {
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
                )
            } catch (e: Exception) {
                // Android 14+: service kamera cuma boleh di-start waktu app di foreground
                Log.e(TAG, "Gagal startForeground", e)
                DetectionState.error.value = "Gagal mulai service kamera. Buka app lalu tekan Mulai."
                stopSelf()
                return START_NOT_STICKY
            }
            if (!setupRecognizer()) {
                stopSelf()
                return START_NOT_STICKY
            }
            ContextCompat.registerReceiver(
                this, screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            settings.prefs.registerOnSharedPreferenceChangeListener(prefListener)
            started = true
            DetectionState.running.value = true
            DetectionState.paused.value = false
            DetectionState.error.value = null
            bindCamera()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (started) {
            runCatching { unregisterReceiver(screenReceiver) }
            settings.prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        }
        unbindCamera()
        cameraExecutor.shutdown()
        recognizer?.close()
        recognizer = null
        executor.release()
        pointerOverlay.hide()
        started = false
        DetectionState.running.value = false
        DetectionState.paused.value = false
        DetectionState.handVisible.value = false
        DetectionState.liveLabel.value = "-"
        super.onDestroy()
    }

    // ---------------------------------------------------------------- MediaPipe

    private fun setupRecognizer(): Boolean = try {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET)
            .setDelegate(Delegate.CPU)
            .build()
        val options = GestureRecognizer.GestureRecognizerOptions.builder()
            .setBaseOptions(baseOptions)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setResultListener(this::onResult)
            .setErrorListener { e -> Log.e(TAG, "MediaPipe error", e) }
            .build()
        recognizer = GestureRecognizer.createFromOptions(this, options)
        true
    } catch (e: Exception) {
        Log.e(TAG, "Gagal load model", e)
        DetectionState.error.value = "Model gesture gagal di-load: ${e.message}"
        toast("Model gesture gagal di-load")
        false
    }

    private fun onResult(result: GestureRecognizerResult, input: MPImage) {
        val hand = result.landmarks().firstOrNull()
        val top = result.gestures().firstOrNull()?.firstOrNull()
        val side = result.handedness().firstOrNull()?.firstOrNull()?.categoryName()
        val frame = HandFrame(
            timestampMs = result.timestampMs(),
            label = top?.categoryName(),
            score = top?.score() ?: 0f,
            landmarks = hand?.map { Pt(it.x(), it.y()) },
            aspectRatio = input.width.toFloat() / input.height.toFloat(),
            handedness = side,
        )
        engine.process(frame)
        if (hand != null) lastHandSeenAt = SystemClock.uptimeMillis()
        DetectionState.handVisible.value = hand != null
        DetectionState.liveLabel.value = if (top == null) "-" else buildString {
            append("${top.categoryName()} (${(top.score() * 100).toInt()}%)")
            // Frame di-mirror sebelum masuk model, jadi label kanan/kiri MediaPipe kebalik
            when (side) {
                "Left" -> append(" · tangan kanan")
                "Right" -> append(" · tangan kiri")
            }
            val thumb = engine.lastThumbRatio
            if (engine.isPointerActive && thumb >= 0f) append(" · jempol-tengah ${"%.2f".format(thumb)}")
        }
    }

    // ------------------------------------------------------------------ CameraX

    private fun bindCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = runCatching { future.get() }.getOrElse {
                Log.e(TAG, "CameraProvider error", it)
                return@addListener
            }
            cameraProvider = provider
            if (paused || !screenOn || !started) return@addListener

            val hasFront = runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }
                .getOrDefault(false)
            useFrontCamera = hasFront
            val selector = if (hasFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

            val resolution = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                )
                .build()

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolution)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(cameraExecutor, this::analyzeFrame)

            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, analysis)
            } catch (e: Exception) {
                Log.e(TAG, "Gagal bind kamera", e)
                DetectionState.error.value = "Kamera gagal dibuka: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun unbindCamera() {
        mainHandler.post { runCatching { cameraProvider?.unbindAll() } }
        engine.reset()
        DetectionState.handVisible.value = false
    }

    private fun analyzeFrame(image: ImageProxy) {
        val now = SystemClock.uptimeMillis()
        // FPS adaptif: kencang waktu ada tangan (biar gerakan mulus),
        // pelan waktu nggak ada tangan (hemat baterai)
        val handActive = now - lastHandSeenAt <= HAND_ACTIVE_HOLD_MS
        val interval = if (handActive) frameIntervalMs else IDLE_FRAME_INTERVAL_MS
        if (paused || now - lastFrameTime < interval) {
            image.close()
            return
        }
        lastFrameTime = now

        val rotation = image.imageInfo.rotationDegrees
        val raw: Bitmap = try {
            image.toBitmap()
        } catch (e: Exception) {
            image.close()
            return
        }
        image.close()

        // Putar sesuai orientasi + mirror kamera depan → koordinat kayak cermin,
        // jadi "swipe ke kanan" = tangan user gerak ke kanan user.
        val matrix = Matrix().apply {
            postRotate(rotation.toFloat())
            if (useFrontCamera) postScale(-1f, 1f)
        }
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, false)
        val mpImage = BitmapImageBuilder(upright).build()
        try {
            recognizer?.recognizeAsync(mpImage, now)
        } catch (e: Exception) {
            Log.w(TAG, "recognizeAsync gagal", e)
        }
    }

    // ------------------------------------------------------------------ Aksi

    private fun onGestureDetected(gesture: GestureType) {
        val action = settings.getAction(gesture)
        val target = if (action == ActionType.OPEN_APP) settings.getAppLabel(gesture) ?: "?" else action.label
        DetectionState.lastEvent.value = "${gesture.emoji} ${gesture.label} → $target"
        if (action == ActionType.NONE) return

        when (val r = executor.execute(action, settings.getAppPackage(gesture))) {
            ActionResult.Ok -> {
                if (settings.showToast) toast("${gesture.emoji} $target")
                if (settings.vibrate) vibrate()
            }
            ActionResult.NeedsAccessibility -> toast("Aktifkan Accessibility GestureTab dulu buat aksi ini")
            is ActionResult.Failed -> toast("Gagal: ${r.message}")
        }
    }

    private fun onDragStarted(kind: DragKind, dir: Int) {
        DetectionState.lastEvent.value = when (kind) {
            DragKind.HORIZONTAL -> if (dir > 0) "🖐️ Geser ke kanan" else "🖐️ Geser ke kiri"
            DragKind.VERTICAL -> if (dir > 0) "✌️ Swipe ke bawah" else "✌️ Swipe ke atas"
        }
        if (!airDrag.start()) warnAccessibility()
    }

    private fun onPointerShown() {
        DetectionState.lastEvent.value = "☝️ Pointer aktif"
        val svc = GestureActionService.instance
        if (svc == null || !pointerOverlay.show(svc)) warnAccessibility()
    }

    private fun onPointerClicked(x: Float, y: Float) {
        val svc = GestureActionService.instance ?: return warnAccessibility()
        if (!pointerOverlay.isShowing) return
        val (px, py) = pointerOverlay.pixelOf(x, y)
        // Kursor nggak bisa disentuh (FLAG_NOT_TOUCHABLE), jadi tap tembus ke app di bawahnya
        svc.tap(px, py)
        pointerOverlay.flashClick()
        DetectionState.lastEvent.value = "👆 Klik di (${px.toInt()}, ${py.toInt()})"
        if (settings.vibrate) vibrate()
    }

    private fun warnAccessibility() {
        val now = SystemClock.uptimeMillis()
        if (now - lastAccessibilityWarn > 5000) {
            lastAccessibilityWarn = now
            toast("Aktifkan Accessibility GestureTab dulu buat fitur ini")
        }
    }

    private fun setPaused(value: Boolean) {
        paused = value
        DetectionState.paused.value = value
        if (value) unbindCamera() else if (screenOn) bindCamera()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun toast(msg: String) {
        mainHandler.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun vibrate() {
        val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        }
        vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    // ------------------------------------------------------------- Notifikasi

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Deteksi gesture", NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Status GestureTab yang lagi jalan di background" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), flags
        )
        val togglePause = PendingIntent.getService(
            this, 1, Intent(this, GestureDetectionService::class.java).setAction(ACTION_TOGGLE_PAUSE), flags
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, GestureDetectionService::class.java).setAction(ACTION_STOP), flags
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_gesture)
            .setContentTitle(if (paused) "GestureTab dijeda" else "GestureTab aktif")
            .setContentText(if (paused) "Kamera mati. Tap Lanjut buat deteksi lagi." else "Lagi mantau gesture tangan kamu")
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(0, if (paused) "Lanjut" else "Jeda", togglePause)
            .addAction(0, "Stop", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "GestureService"
        private const val CHANNEL_ID = "gesture_detection"
        private const val NOTIFICATION_ID = 1001
        private const val MODEL_ASSET = "gesture_recognizer.task"
        private const val IDLE_FRAME_INTERVAL_MS = 125L
        private const val HAND_ACTIVE_HOLD_MS = 1500L

        const val ACTION_START = "id.gesturetab.START"
        const val ACTION_STOP = "id.gesturetab.STOP"
        const val ACTION_TOGGLE_PAUSE = "id.gesturetab.TOGGLE_PAUSE"
    }
}
