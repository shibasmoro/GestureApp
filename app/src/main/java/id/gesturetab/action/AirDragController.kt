package id.gesturetab.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.Log
import id.gesturetab.settings.GestureSettings
import kotlin.math.abs

/**
 * "Jari virtual" buat mode swipe beneran.
 *
 * Cara kerja: satu sentuhan panjang dipecah jadi potongan-potongan pendek
 * (StrokeDescription dengan willContinue = true, disambung pakai continueStroke).
 * Jadi buat app yang lagi kebuka, kelihatannya ada satu jari yang nempel di layar
 * dan geser ngikutin tangan lu, lalu diangkat waktu tangan berhenti/kibas.
 *
 * Semua method dipanggil dari main thread.
 */
class AirDragController(private val settings: GestureSettings) {

    private val handler = Handler(Looper.getMainLooper())

    /** Engine bilang lagi drag. */
    private var wanted = false
    /** Ada "jari" yang lagi nempel di layar. */
    private var strokeActive = false
    private var lastStroke: GestureDescription.StrokeDescription? = null
    private var inFlight = false
    private var liftPending = false
    private var liftSent = false
    private var restartAfterLift = false

    // posisi jari sekarang (ujung potongan terakhir) & target
    private var cx = 0f
    private var cy = 0f
    private var tx = 0f
    private var ty = 0f
    private var w = 0
    private var h = 0
    private var gain = 1.5f
    private var invert = false

    private val callback = object : AccessibilityService.GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            inFlight = false
            if (liftSent) onLifted()
            pump()
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            // Disela sesuatu (user nyentuh layar, gesture lain). Jari dianggap keangkat;
            // kalau tangan masih gerak, potongan berikutnya mulai sentuhan baru.
            Log.d(TAG, "stroke dibatalin sistem")
            inFlight = false
            liftPending = false
            liftSent = false
            strokeActive = false
            lastStroke = null
            if (!wanted) placeAtCenter()
            pump()
        }
    }

    /** @return false kalau Accessibility belum aktif. */
    fun start(): Boolean {
        val svc = GestureActionService.instance ?: return false
        val (sw, sh) = svc.screenSize()
        w = sw
        h = sh
        gain = settings.dragGain
        invert = settings.dragInvert
        wanted = true
        if (!strokeActive && !inFlight) placeAtCenter()
        return true
    }

    fun move(dxNorm: Float, dyNorm: Float) {
        if (!wanted || w == 0) return
        val sign = if (invert) -1f else 1f
        tx += dxNorm * w * gain * sign
        ty += dyNorm * h * gain * sign

        // Jaga jarak dari tepi layar biar nggak nyenggol gesture sistem (back/home)
        val minX = w * MARGIN
        val maxX = w * (1 - MARGIN)
        val minY = h * MARGIN
        val maxY = h * (1 - MARGIN)
        val hitEdge = tx < minX || tx > maxX || ty < minY || ty > maxY
        tx = tx.coerceIn(minX, maxX)
        ty = ty.coerceIn(minY, maxY)
        if (hitEdge && strokeActive) {
            // Kayak di touchpad: jari mentok → angkat, taruh lagi di tengah, lanjut geser
            liftPending = true
            restartAfterLift = true
        }
        pump()
    }

    fun end() {
        wanted = false
        if (strokeActive) liftPending = true
        pump()
    }

    // ------------------------------------------------------------------------

    private fun pump() {
        if (inFlight) return
        val svc = GestureActionService.instance ?: run { hardReset(); return }

        if (liftPending) {
            if (!strokeActive) {
                liftPending = false
                onLifted()
                return
            }
            dispatch(svc, lift = true)
            return
        }
        if (!wanted) return
        if (abs(tx - cx) < 1f && abs(ty - cy) < 1f) return
        dispatch(svc, lift = false)
    }

    private fun dispatch(svc: GestureActionService, lift: Boolean) {
        // Path wajib punya panjang > 0 dan koordinat nggak boleh negatif
        var ex = tx
        val ey = ty
        if (abs(ex - cx) < 1f && abs(ey - cy) < 1f) ex = if (cx + 1f < w) cx + 1f else cx - 1f
        val path = Path().apply {
            moveTo(cx, cy)
            lineTo(ex, ey)
        }
        val stroke = try {
            lastStroke?.continueStroke(path, 0, SEGMENT_MS, !lift)
                ?: GestureDescription.StrokeDescription(path, 0, SEGMENT_MS, !lift)
        } catch (e: Exception) {
            Log.w(TAG, "Stroke invalid", e)
            hardReset()
            return
        }
        val ok = svc.dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(), callback, handler
        )
        if (!ok) {
            hardReset()
            return
        }
        inFlight = true
        strokeActive = true
        lastStroke = stroke
        cx = ex
        cy = ey
        if (lift) liftSent = true
    }

    private fun onLifted() {
        liftSent = false
        liftPending = false
        strokeActive = false
        lastStroke = null
        if (restartAfterLift && wanted) {
            restartAfterLift = false
            placeAtCenter()
        } else {
            restartAfterLift = false
            if (!wanted) placeAtCenter()
        }
    }

    private fun placeAtCenter() {
        cx = w / 2f
        cy = h / 2f
        tx = cx
        ty = cy
    }

    private fun hardReset() {
        inFlight = false
        strokeActive = false
        liftPending = false
        liftSent = false
        restartAfterLift = false
        lastStroke = null
        placeAtCenter()
    }

    companion object {
        private const val TAG = "AirDrag"
        /** Durasi tiap potongan. Harus < jarak antar frame kamera (~66 ms di 15 fps). */
        private const val SEGMENT_MS = 40L
        private const val MARGIN = 0.08f
    }
}
