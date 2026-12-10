package id.gesturetab.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import id.gesturetab.settings.GestureSettings
import kotlin.math.abs
import kotlin.math.hypot

/**
 * "Jari virtual" buat scroll/swipe yang ngikutin tangan.
 *
 * Satu sentuhan panjang dipecah jadi potongan pendek (StrokeDescription
 * willContinue = true, disambung continueStroke). Buat app yang lagi kebuka,
 * kelihatannya ada satu jari nempel di layar dan geser ngikutin tangan lu.
 *
 * Biar kerasa natural kayak swipe beneran:
 * - Durasi tiap potongan ngikutin jarak antar frame kamera, jadi jarinya gerak
 *   terus tanpa jeda "geser-diam-geser-diam".
 * - Waktu dilepas, potongan terakhir nerusin kecepatan tangan barusan, jadi app
 *   ngitung kecepatan yang bener dan kontennya meluncur (fling) secara alami.
 *   Kalau tangan udah pelan/berhenti, jari diangkat diam (nggak ada fling).
 * - Posisi awal jari ditaruh di sisi berlawanan dari arah gerak, biar geserannya
 *   punya ruang panjang dan nggak cepat mentok tepi layar.
 *
 * Semua method dipanggil dari main thread.
 */
class AirDragController(private val settings: GestureSettings) {

    private val handler = Handler(Looper.getMainLooper())

    private var wanted = false
    private var strokeActive = false
    private var lastStroke: GestureDescription.StrokeDescription? = null
    private var inFlight = false
    private var liftPending = false
    private var liftSent = false
    private var restartAfterLift = false
    private var needPlacement = false

    // posisi jari sekarang (ujung potongan terakhir) & target
    private var cx = 0f
    private var cy = 0f
    private var tx = 0f
    private var ty = 0f
    private var w = 0
    private var h = 0
    private var gain = 1.5f
    private var invert = false

    /** Riwayat target (waktu, x, y) buat ngitung kecepatan tangan. */
    private val trail = ArrayDeque<Triple<Long, Float, Float>>()
    /** Rata-rata jarak antar update dari kamera (ms). */
    private var frameIntervalMs = 50f
    private var lastMoveAt = 0L

    private val callback = object : AccessibilityService.GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            inFlight = false
            if (liftSent) onLifted()
            pump()
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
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
        trail.clear()
        lastMoveAt = 0L
        if (!strokeActive && !inFlight) needPlacement = true
        return true
    }

    fun move(dxNorm: Float, dyNorm: Float) {
        if (!wanted || w == 0) return
        val now = SystemClock.uptimeMillis()
        if (lastMoveAt != 0L) {
            val gap = (now - lastMoveAt).toFloat().coerceIn(15f, 120f)
            frameIntervalMs = frameIntervalMs * 0.7f + gap * 0.3f
        }
        lastMoveAt = now

        val sign = if (invert) -1f else 1f
        val dx = dxNorm * w * gain * sign
        val dy = dyNorm * h * gain * sign

        if (needPlacement && !strokeActive) {
            // Taruh jari di sisi berlawanan dari arah gerak
            cx = when {
                dx > 0f -> w * 0.30f
                dx < 0f -> w * 0.70f
                else -> w / 2f
            }
            cy = when {
                dy > 0f -> h * 0.25f
                dy < 0f -> h * 0.75f
                else -> h / 2f
            }
            tx = cx
            ty = cy
            needPlacement = false
            trail.clear()
        }

        tx += dx
        ty += dy
        val minX = w * MARGIN
        val maxX = w * (1 - MARGIN)
        val minY = h * MARGIN
        val maxY = h * (1 - MARGIN)
        val hitEdge = tx < minX || tx > maxX || ty < minY || ty > maxY
        tx = tx.coerceIn(minX, maxX)
        ty = ty.coerceIn(minY, maxY)

        trail.addLast(Triple(now, tx, ty))
        while (trail.isNotEmpty() && now - trail.first().first > VELOCITY_WINDOW_MS) trail.removeFirst()

        if (hitEdge && strokeActive) {
            // Mentok tepi: angkat (dengan momentum), taruh lagi, lanjut geser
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

    private fun segmentMs(): Long = (frameIntervalMs - 8f).coerceIn(25f, 70f).toLong()

    /** Kecepatan tangan barusan dalam px/ms. 0 kalau tangan udah lama nggak gerak. */
    private fun recentVelocity(): Pair<Float, Float> {
        val now = SystemClock.uptimeMillis()
        if (trail.size < 2 || now - trail.last().first > STALE_MS) return 0f to 0f
        val a = trail.first()
        val b = trail.last()
        val dt = (b.first - a.first).toFloat()
        if (dt < 1f) return 0f to 0f
        return (b.second - a.second) / dt to (b.third - a.third) / dt
    }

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
        val dur = segmentMs()
        var ex = tx
        var ey = ty
        if (lift) {
            // Lanjutin gerakan sesuai kecepatan tangan biar app lihat "jari" masih
            // gerak waktu diangkat → fling natural. Tangan udah pelan → angkat diam.
            val (vx, vy) = recentVelocity()
            if (hypot(vx, vy) * 1000f >= MIN_FLING_PX_PER_S) {
                ex = (cx + vx * dur).coerceIn(w * MARGIN, w * (1 - MARGIN))
                ey = (cy + vy * dur).coerceIn(h * MARGIN, h * (1 - MARGIN))
            } else {
                ex = cx
                ey = cy
            }
        }
        // Path wajib punya panjang > 0 dan koordinat nggak boleh negatif
        if (abs(ex - cx) < 1f && abs(ey - cy) < 1f) ex = if (cx + 1f < w) cx + 1f else cx - 1f
        val path = Path().apply {
            moveTo(cx, cy)
            lineTo(ex, ey)
        }
        val stroke = try {
            lastStroke?.continueStroke(path, 0, dur, !lift)
                ?: GestureDescription.StrokeDescription(path, 0, dur, !lift)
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
        trail.clear()
        if (restartAfterLift && wanted) {
            restartAfterLift = false
            needPlacement = true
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
        trail.clear()
        placeAtCenter()
    }

    companion object {
        private const val TAG = "AirDrag"
        private const val MARGIN = 0.06f
        private const val VELOCITY_WINDOW_MS = 120L
        /** Kalau update terakhir lebih lama dari ini, tangan dianggap udah berhenti. */
        private const val STALE_MS = 150L
        /** Di bawah kecepatan ini jari diangkat diam (nggak fling). */
        private const val MIN_FLING_PX_PER_S = 400f
    }
}
