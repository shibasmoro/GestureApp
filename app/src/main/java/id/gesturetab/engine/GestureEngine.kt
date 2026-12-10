package id.gesturetab.engine

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

/** Titik landmark, koordinat ternormalisasi 0..1 relatif ke lebar/tinggi frame. */
data class Pt(val x: Float, val y: Float)

/** Satu frame hasil MediaPipe yang sudah disederhanakan. */
data class HandFrame(
    val timestampMs: Long,
    /** Label gesture dari model MediaPipe, mis. "Open_Palm" / "None". */
    val label: String?,
    val score: Float,
    /** 21 landmark tangan; null kalau tidak ada tangan di frame. */
    val landmarks: List<Pt>?,
    /** lebar / tinggi frame, buat koreksi jarak di frame yang tidak persegi. */
    val aspectRatio: Float,
)

data class EngineConfig(
    /** Lama pose statis harus ditahan sebelum dianggap valid. */
    val holdMs: Long = 500,
    /** Jeda setelah gesture terpicu supaya tidak dobel. */
    val cooldownMs: Long = 900,
    /** Jarak swipe minimal (fraksi lebar/tinggi frame). */
    val swipeDistance: Float = 0.25f,
    val swipeWindowMs: Long = 450,
    val minGestureScore: Float = 0.6f,
    /** Kalau true, pose yang terus ditahan akan memicu aksi berulang (cocok buat volume). */
    val repeatWhileHeld: Boolean = false,
    val repeatIntervalMs: Long = 700,
    /** Toleransi gerak tangan selama pose statis ditahan. */
    val stillTolerance: Float = 0.08f,
    val pinchHoldMs: Long = 200,

    // ---- Mode "swipe beneran" (air drag) ----
    /** true = layar ngikutin gerakan tangan real-time; swipe diskrit dimatikan. */
    val airDrag: Boolean = true,
    /** Kunci ke satu sumbu (atas-bawah ATAU kiri-kanan) sesuai arah awal gerakan. */
    val dragAxisLock: Boolean = true,
    /** Tangan harus gerak sejauh ini (fraksi frame) dalam ~200 ms biar drag mulai. */
    val dragStartDistance: Float = 0.05f,
    /** Kecepatan puncak (frame/detik) yang dianggap "kibasan" → lepas langsung biar fling. */
    val flickSpeed: Float = 0.9f,
)

/** Callback buat mode air drag. dx/dy = delta posisi telapak (fraksi frame, ter-mirror). */
interface DragListener {
    fun onDragStart()
    fun onDragMove(dx: Float, dy: Float)
    fun onDragEnd()
}

/**
 * State machine buat ngubah stream landmark per-frame jadi event gesture.
 * Murni Kotlin (tanpa Android API) jadi gampang di-unit-test.
 *
 * Urutan prioritas per frame:
 *   Air drag (mode default) atau Swipe diskrit (mode klasik) → Pinch → Pose statis.
 */
class GestureEngine(
    @Volatile var config: EngineConfig,
    private val dragListener: DragListener? = null,
    private val onGesture: (GestureType) -> Unit,
) {
    private data class Sample(val t: Long, val x: Float, val y: Float)

    private val history = ArrayDeque<Sample>()
    private var handPresentSince = 0L

    private var candidate: GestureType? = null
    private var candidateSince = 0L
    private var candidateStart: Pt? = null

    private var lastFiredStatic: GestureType? = null
    private var releaseSince = 0L
    private var lastFireTime = 0L
    private var cooldownUntil = 0L

    private var pinchActive = false
    private var pinchSince = 0L

    // state air drag
    private var dragging = false
    private var dragLast: Pt? = null
    private var dragLastFrameT = 0L
    private var dragLastMoveT = 0L
    private var dragAxis = AXIS_FREE
    private var dragBlockedUntil = 0L
    private val dragSpeeds = ArrayDeque<Pair<Long, Float>>()

    /** Lagi dalam mode drag atau nggak (buat UI/debug). */
    val isDragging: Boolean get() = dragging

    @Synchronized
    fun reset() {
        if (dragging) endDrag()
        history.clear()
        handPresentSince = 0L
        resetCandidate()
        lastFiredStatic = null
        releaseSince = 0L
        pinchActive = false
        pinchSince = 0L
    }

    @Synchronized
    fun process(frame: HandFrame) {
        val cfg = config
        val lm = frame.landmarks
        if (lm == null || lm.size < 21) {
            reset()
            return
        }
        val t = frame.timestampMs
        val ar = frame.aspectRatio
        if (handPresentSince == 0L) handPresentSince = t

        val center = palmCenter(lm)
        history.addLast(Sample(t, center.x, center.y))
        while (history.isNotEmpty() && t - history.first().t > cfg.swipeWindowMs) history.removeFirst()

        // 1a) AIR DRAG yang lagi jalan -----------------------------------------
        if (dragging) {
            if (!cfg.airDrag) {
                endDrag()
            } else {
                continueDrag(frame, lm, ar, center, t, cfg)
                return
            }
        }

        // 1b) MULAI AIR DRAG ----------------------------------------------------
        // Sengaja sebelum cek cooldown: pose yang barusan kepicu nggak boleh ngeblok drag.
        if (cfg.airDrag && t >= dragBlockedUntil) {
            if (t - handPresentSince >= DRAG_ARM_MS && pinchSince == 0L && !pinchActive) {
                val ref = history.firstOrNull { t - it.t <= DRAG_START_WINDOW_MS }
                if (ref != null) {
                    val dx = center.x - ref.x
                    val dy = center.y - ref.y
                    if (hypot(dx, dy) >= cfg.dragStartDistance) {
                        startDrag(dx, dy, center, t, cfg)
                        return
                    }
                }
            }
        }

        if (t < cooldownUntil) return

        // 1c) SWIPE DISKRIT (kalau air drag mati) ------------------------------
        val swipe = if (!cfg.airDrag && t - handPresentSince >= 150) detectSwipe(cfg) else null
        if (swipe != null) {
            fire(swipe, t, cfg.cooldownMs)
            history.clear()
            resetCandidate()
            // Pose tangan setelah swipe (biasanya telapak terbuka) jangan ikut kepicu
            lastFiredStatic = classifyStatic(frame, lm, ar, cfg)
            releaseSince = 0L
            return
        }

        // 2) PINCH -------------------------------------------------------------
        val handSize = dist(lm[WRIST], lm[MIDDLE_MCP], ar).coerceAtLeast(1e-4f)
        val pinchRatio = dist(lm[THUMB_TIP], lm[INDEX_TIP], ar) / handSize
        if (pinchActive) {
            if (pinchRatio > PINCH_OFF) pinchActive = false else return
        }
        val pinchPose = pinchRatio < PINCH_ON &&
            frame.label != "Closed_Fist" &&
            listOf(MIDDLE_MCP, RING_MCP, PINKY_MCP).count { isFingerExtended(lm, it, ar) } >= 2
        if (pinchPose) {
            if (pinchSince == 0L) pinchSince = t
            if (t - pinchSince >= cfg.pinchHoldMs) {
                pinchActive = true
                pinchSince = 0L
                resetCandidate()
                fire(GestureType.PINCH, t, cfg.cooldownMs)
            }
            return // lagi nunggu pinch stabil, skip pose statis
        } else {
            pinchSince = 0L
        }

        // 3) POSE STATIS -------------------------------------------------------
        val pose = classifyStatic(frame, lm, ar, cfg)

        // "Lepas" pose terakhir yang terpicu, pakai toleransi biar label yang
        // kedip 1-2 frame tidak bikin aksi kepicu ulang.
        if (lastFiredStatic != null && pose != lastFiredStatic) {
            if (releaseSince == 0L) releaseSince = t
            if (t - releaseSince >= RELEASE_MS) {
                lastFiredStatic = null
                releaseSince = 0L
            }
        } else {
            releaseSince = 0L
        }

        if (pose == null) {
            resetCandidate()
            return
        }
        if (pose != candidate) {
            candidate = pose
            candidateSince = t
            candidateStart = center
            return
        }
        val start = candidateStart ?: center
        // Mode drag: toleransi diam lebih ketat dari ambang mulai drag, biar tangan
        // yang baru mulai gerak nggak dianggap "lagi nahan pose".
        val stillTol = if (cfg.airDrag) minOf(cfg.stillTolerance, cfg.dragStartDistance * 0.6f) else cfg.stillTolerance
        if (hypot(center.x - start.x, center.y - start.y) > stillTol) {
            // Tangan gerak, hitung ulang hold-nya
            candidateSince = t
            candidateStart = center
            return
        }
        if (t - candidateSince < cfg.holdMs) return

        if (pose != lastFiredStatic) {
            lastFiredStatic = pose
            releaseSince = 0L
            fire(pose, t, cfg.cooldownMs)
        } else if (cfg.repeatWhileHeld && t - lastFireTime >= cfg.repeatIntervalMs) {
            fire(pose, t, 0L)
        }
    }

    // ------------------------------------------------------------------------

    private fun fire(g: GestureType, t: Long, cooldown: Long) {
        lastFireTime = t
        cooldownUntil = t + cooldown
        onGesture(g)
    }

    private fun startDrag(dx: Float, dy: Float, center: Pt, t: Long, cfg: EngineConfig) {
        dragging = true
        dragAxis = when {
            !cfg.dragAxisLock -> AXIS_FREE
            abs(dx) >= abs(dy) -> AXIS_X
            else -> AXIS_Y
        }
        dragLast = center
        dragLastFrameT = t
        dragLastMoveT = t
        dragSpeeds.clear()
        resetCandidate()
        dragListener?.onDragStart()
        emitDragMove(dx, dy)
    }

    private fun continueDrag(frame: HandFrame, lm: List<Pt>, ar: Float, center: Pt, t: Long, cfg: EngineConfig) {
        val last = dragLast ?: center
        val dx = center.x - last.x
        val dy = center.y - last.y
        val dt = (t - dragLastFrameT).coerceAtLeast(1L)
        dragLast = center
        dragLastFrameT = t

        val step = hypot(dx, dy)
        val speed = step * 1000f / dt
        dragSpeeds.addLast(t to speed)
        while (dragSpeeds.isNotEmpty() && t - dragSpeeds.first().first > FLICK_WINDOW_MS) dragSpeeds.removeFirst()

        if (step >= DRAG_MOVE_EPS) {
            dragLastMoveT = t
            emitDragMove(dx, dy)
        }

        // Kibasan: tadi cepat, sekarang tiba-tiba berhenti → lepas sekarang biar
        // app ngelihat kecepatan tinggi waktu "jari" diangkat (fling).
        val peak = dragSpeeds.maxOfOrNull { it.second } ?: 0f
        val flickRelease = speed < DRAG_STOP_SPEED && peak >= cfg.flickSpeed
        // Drag pelan: lepas kalau tangan diam sebentar (sebelum jadi long-press)
        val stillRelease = t - dragLastMoveT >= DRAG_STILL_MS

        if (flickRelease || stillRelease) {
            endDrag()
            history.clear()
            resetCandidate()
            // Pose tangan waktu berhenti jangan langsung kepicu jadi aksi
            lastFiredStatic = classifyStatic(frame, lm, ar, cfg)
            releaseSince = 0L
            dragBlockedUntil = t + DRAG_COOLDOWN_MS
        }
    }

    private fun emitDragMove(dx: Float, dy: Float) {
        val mx = if (dragAxis == AXIS_Y) 0f else dx
        val my = if (dragAxis == AXIS_X) 0f else dy
        if (mx != 0f || my != 0f) dragListener?.onDragMove(mx, my)
    }

    private fun endDrag() {
        dragging = false
        dragLast = null
        dragSpeeds.clear()
        dragListener?.onDragEnd()
    }

    private fun resetCandidate() {
        candidate = null
        candidateSince = 0L
        candidateStart = null
    }

    private fun detectSwipe(cfg: EngineConfig): GestureType? {
        if (history.size < 3) return null
        val first = history.first()
        val last = history.last()
        if (last.t - first.t < 80) return null
        val dx = last.x - first.x
        val dy = last.y - first.y
        val thr = cfg.swipeDistance
        return when {
            abs(dx) >= thr && abs(dx) > abs(dy) * 1.5f ->
                if (dx > 0) GestureType.SWIPE_RIGHT else GestureType.SWIPE_LEFT
            abs(dy) >= thr && abs(dy) > abs(dx) * 1.5f ->
                if (dy > 0) GestureType.SWIPE_DOWN else GestureType.SWIPE_UP
            else -> null
        }
    }

    private fun classifyStatic(frame: HandFrame, lm: List<Pt>, ar: Float, cfg: EngineConfig): GestureType? {
        val label = frame.label
        if (label != null && label != "None" && frame.score >= cfg.minGestureScore) {
            GestureType.fromMediaPipeLabel(label)?.let { return it }
        }
        // Model bawaan nggak punya "3 jari" & "4 jari", jadi kita hitung sendiri
        return when (countExtendedFingers(lm, ar)) {
            3 -> GestureType.THREE_FINGERS
            4 -> GestureType.FOUR_FINGERS
            else -> null
        }
    }

    private fun countExtendedFingers(lm: List<Pt>, ar: Float): Int {
        var n = if (isThumbExtended(lm, ar)) 1 else 0
        for (mcp in listOf(INDEX_MCP, MIDDLE_MCP, RING_MCP, PINKY_MCP)) {
            if (isFingerExtended(lm, mcp, ar)) n++
        }
        return n
    }

    /** Jari lurus kalau ujungnya lebih jauh dari pergelangan dibanding sendi PIP dan ruasnya lurus. */
    private fun isFingerExtended(lm: List<Pt>, mcp: Int, ar: Float): Boolean {
        val pip = mcp + 1
        val dip = mcp + 2
        val tip = mcp + 3
        val tipFar = dist(lm[tip], lm[WRIST], ar) > dist(lm[pip], lm[WRIST], ar) * 1.15f
        val straight = angleDeg(vec(lm[mcp], lm[pip], ar), vec(lm[dip], lm[tip], ar)) < 50f
        return tipFar && straight
    }

    /** Jempol terbuka kalau lurus dan ujungnya menjauh dari pangkal kelingking. */
    private fun isThumbExtended(lm: List<Pt>, ar: Float): Boolean {
        val straight = angleDeg(vec(lm[THUMB_MCP], lm[THUMB_IP], ar), vec(lm[THUMB_IP], lm[THUMB_TIP], ar)) < 35f
        val away = dist(lm[THUMB_TIP], lm[PINKY_MCP], ar) > dist(lm[THUMB_MCP], lm[PINKY_MCP], ar) * 1.05f
        return straight && away
    }

    private fun palmCenter(lm: List<Pt>): Pt {
        val ids = intArrayOf(WRIST, INDEX_MCP, MIDDLE_MCP, RING_MCP, PINKY_MCP)
        var x = 0f
        var y = 0f
        for (i in ids) {
            x += lm[i].x
            y += lm[i].y
        }
        return Pt(x / ids.size, y / ids.size)
    }

    private fun vec(a: Pt, b: Pt, ar: Float) = Pt((b.x - a.x) * ar, b.y - a.y)

    private fun dist(a: Pt, b: Pt, ar: Float) = hypot((b.x - a.x) * ar, b.y - a.y)

    private fun angleDeg(u: Pt, w: Pt): Float {
        val norm = hypot(u.x, u.y) * hypot(w.x, w.y)
        if (norm < 1e-6f) return 180f
        val cos = ((u.x * w.x + u.y * w.y) / norm).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cos).toDouble()).toFloat()
    }

    companion object {
        // Index landmark tangan MediaPipe
        const val WRIST = 0
        const val THUMB_MCP = 2
        const val THUMB_IP = 3
        const val THUMB_TIP = 4
        const val INDEX_MCP = 5
        const val INDEX_TIP = 8
        const val MIDDLE_MCP = 9
        const val RING_MCP = 13
        const val PINKY_MCP = 17

        private const val PINCH_ON = 0.22f
        private const val PINCH_OFF = 0.38f
        private const val RELEASE_MS = 300L

        private const val AXIS_FREE = 0
        private const val AXIS_X = 1
        private const val AXIS_Y = 2
        /** Tangan harus kelihatan selama ini dulu sebelum boleh mulai drag. */
        private const val DRAG_ARM_MS = 250L
        private const val DRAG_START_WINDOW_MS = 200L
        /** Gerak per frame di bawah ini dianggap getaran, diabaikan. */
        private const val DRAG_MOVE_EPS = 0.003f
        /** Di bawah kecepatan ini (frame/detik) tangan dianggap berhenti. */
        private const val DRAG_STOP_SPEED = 0.15f
        private const val DRAG_STILL_MS = 250L
        private const val FLICK_WINDOW_MS = 200L
        private const val DRAG_COOLDOWN_MS = 250L
    }
}
