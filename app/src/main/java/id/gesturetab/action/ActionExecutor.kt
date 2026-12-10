package id.gesturetab.action

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

sealed class ActionResult {
    data object Ok : ActionResult()
    data object NeedsAccessibility : ActionResult()
    data class Failed(val message: String) : ActionResult()
}

/** Ngejalanin ActionType. Panggil dari main thread. */
class ActionExecutor(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val torchCameraId: String? = findTorchCameraId()
    private var torchOn = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId) torchOn = enabled
        }
    }

    init {
        runCatching { cameraManager.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper())) }
    }

    fun release() {
        runCatching { cameraManager.unregisterTorchCallback(torchCallback) }
    }

    fun execute(action: ActionType, appPackage: String? = null): ActionResult {
        if (action == ActionType.NONE) return ActionResult.Ok
        if (!action.isSupported) return ActionResult.Failed("Butuh Android versi lebih baru")

        val svc = GestureActionService.instance
        if (action.needsAccessibility && svc == null) return ActionResult.NeedsAccessibility

        return try {
            when (action) {
                ActionType.NONE -> Unit
                ActionType.BACK -> svc!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                ActionType.HOME -> svc!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                ActionType.RECENTS -> svc!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                ActionType.NOTIFICATIONS -> svc!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                ActionType.QUICK_SETTINGS -> svc!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
                ActionType.SCREENSHOT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    svc!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                }
                ActionType.LOCK_SCREEN -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    svc!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                }

                ActionType.SCROLL_DOWN -> svc!!.let { s ->
                    val (w, h) = s.screenSize()
                    s.swipe(w / 2f, h * 0.70f, w / 2f, h * 0.30f)
                }
                ActionType.SCROLL_UP -> svc!!.let { s ->
                    val (w, h) = s.screenSize()
                    s.swipe(w / 2f, h * 0.30f, w / 2f, h * 0.70f)
                }
                ActionType.PAGE_NEXT -> svc!!.let { s ->
                    val (w, h) = s.screenSize()
                    s.swipe(w * 0.85f, h / 2f, w * 0.15f, h / 2f, 200)
                }
                ActionType.PAGE_PREV -> svc!!.let { s ->
                    val (w, h) = s.screenSize()
                    s.swipe(w * 0.15f, h / 2f, w * 0.85f, h / 2f, 200)
                }
                ActionType.TAP_CENTER -> svc!!.let { s ->
                    val (w, h) = s.screenSize()
                    s.tap(w / 2f, h / 2f)
                }

                ActionType.PLAY_PAUSE -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                ActionType.NEXT_TRACK -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                ActionType.PREV_TRACK -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                ActionType.VOLUME_UP -> audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
                )
                ActionType.VOLUME_DOWN -> audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
                )
                ActionType.TOGGLE_MUTE -> audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI
                )

                ActionType.FLASHLIGHT -> {
                    val id = torchCameraId ?: return ActionResult.Failed("Tablet ini nggak punya senter")
                    cameraManager.setTorchMode(id, !torchOn)
                }

                ActionType.OPEN_APP -> {
                    if (appPackage.isNullOrBlank()) return ActionResult.Failed("Belum pilih aplikasi")
                    val intent = context.packageManager.getLaunchIntentForPackage(appPackage)
                        ?: return ActionResult.Failed("Aplikasi nggak ditemukan")
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    // Start dari context Accessibility Service supaya lolos
                    // pembatasan "background activity launch" di Android 10+
                    svc!!.startActivity(intent)
                }
            }
            ActionResult.Ok
        } catch (e: Exception) {
            Log.e(TAG, "Gagal eksekusi $action", e)
            ActionResult.Failed(e.message ?: "Error")
        }
    }

    private fun mediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun findTorchCameraId(): String? = runCatching {
        cameraManager.cameraIdList.firstOrNull { id ->
            val c = cameraManager.getCameraCharacteristics(id)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    companion object {
        private const val TAG = "ActionExecutor"
    }
}
