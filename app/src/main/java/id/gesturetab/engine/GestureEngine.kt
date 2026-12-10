package id.gesturetab.engine

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max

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
    /** "Right" / "Left" dari MediaPipe (dari sudut pandang user, karena frame di-mirror). */
    val handedness: String? = null,
)

data class EngineConfig(
    /** Lama pose statis harus ditahan sebelum dianggap valid. */
    val holdMs: Long = 500,
    /** Jeda setelah gesture terpicu supaya tidak dobel. */
    val cooldownMs: Long = 900,
    /** Jarak swipe minimal (fraksi lebar/tinggi frame) buat mode klasik. */
    val swipeDistance: Float = 0.25f,
    val swipeWindowMs: Long = 450,
    val minGestureScore: Float = 0.6f,
    /** Kalau true, pose yang terus ditahan akan memicu aksi berulang (cocok buat volume). */
    val repeatWhileHeld: Boolean = false,
    val repeatIntervalMs: Long = 700,
    /** Toleransi gerak tangan selama pose statis ditahan. */
    val stillTolerance: Float = 0.08f,
    val pinchHoldMs: Long = 200,

    // ---- Gerakan "beneran" (layar ngikutin tangan) ----
    /** Telapak digeser kiri/kanan → layar ikut geser kiri/kanan. */
    val airDrag: Boolean = true,
    /** ✌️ 2 jari (telunjuk + tengah) digerakin atas/bawah = scroll, layar ngikutin jari. */
    val twoFingerScroll: Boolean = true,
    /** Tangan harus gerak sejauh ini (fraksi frame) dalam ~200 ms biar drag mulai. */
    val dragStartDistance: Float = 0.05f,
    /** Kecepatan puncak (frame/detik) yang dianggap "kibasan" → lepas langsung biar fling. */
    val flickSpeed: Float = 0.9f,

    // ---- Pointer telunjuk ----
    /** ☝️ telunjuk = kursor, jempol ketemu jari tengah = klik. */
    val pointerMode: Boolean = true,
    /** Luas area gerak telunjuk di depan kamera (fraksi frame). Kecil = gerak dikit kursor jauh. */
    val pointerArea: Float = 0.7f,
)

enum class DragKind { HORIZONTAL, VERTICAL }

/** Callback gerakan "beneran". dx/dy = berapa jauh jari virtual harus geser (fraksi layar, sebelum dikali gain). */
interface DragListener {
    /** dir: +1 = kanan/bawah, -1 = kiri/atas (arah gerak tangan di frame yang udah di-mirror). */
    fun onDragStart(kind: DragKind, dir: Int)
    fun onDragMove(dx: Float, dy: Float)
    fun onDragEnd()
}

/** Callback pointer telunjuk. x/y = posisi di layar dalam fraksi 0..1. */
interface PointerListener {
    fun onPointerShow()
    fun onPointerMove(x: Float, y: Float)
    fun onPointerClick(x: Float, y: Float)
    fun onPointerHide()
}

/**
 * State machine buat ngubah stream landmark per-frame jadi event gesture.
 * Murni Kotlin (tanpa Android API) jadi gampang di-unit-test.
 *
 * Urutan prioritas per frame:
 *   Drag yang lagi jalan → Pointer telunjuk (klik: jempol + jari tengah) → Mulai drag (✌️ scroll / telapak kiri-kanan)
 *   → Swipe klasik → Pinch → Pose statis.
 */
class GestureEngine(
    @Volatile var config: EngineConfig,
    private val dragListener: DragListener? = null,
    private val pointerListener: PointerListener? = null,
    private val onGesture: (GestureType) -> Unit,
) {
    private data class Sample(val t: Long, val x: Float, val y: Float)
    private data class CursorSample(val t: Long, val x: Float, val y: Float)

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

    // state drag
    private var dragging = false
    private var dragKind = DragKind.HORIZONTAL
    private var dragDir = 1

    // Setelah satu geseran dilepas, gerak balik ke arah sebaliknya diblok sampai
    // tangan berhenti sebentar (kayak ngangkat jari dari layar sebelum swipe lagi).
    private var blockedKind: DragKind? = null
    private var blockedDir = 0
    private var blockedSince = 0L
    private var pausedSince = 0L
    private var prevCenter: Pt? = null
    private var prevT = 0L
    /** Posisi drag yang udah dihaluskan (dipakai buat gerakan layar). */
    private var dragLast: Pt? = null
    /** Posisi drag mentah (dipakai buat keputusan lepas, biar responsif). */
    private var dragRawLast: Pt? = null
    /** Titik terjauh (searah geseran) yang dicapai tangan selama drag ini. */
    private var dragRawExtreme = 0f
    /** Total jarak yang udah dikirim di geseran ini (buat bedain swipe beneran vs ancang-ancang). */
    private var dragTotal = 0f
    private var dragStartT = 0L
    private val dragFilterX = OneEuroFilter(minCutoff = 1.5f, beta = 1.5f)
    private val dragFilterY = OneEuroFilter(minCutoff = 1.5f, beta = 1.5f)
    private var dragLastFrameT = 0L
    private var dragLastMoveT = 0L
    private var dragBlockedUntil = 0L
    private val dragSpeeds = ArrayDeque<Pair<Long, Float>>()

    // state pointer
    private var pointerActive = false
    private var pointerSeenSince = 0L
    private var pointerLostSince = 0L
    private val filterX = OneEuroFilter()
    private val filterY = OneEuroFilter()
    private val cursorHistory = ArrayDeque<CursorSample>()
    private var thumbClosed: Boolean? = null
    private var lastClickT = 0L

    /** Terakhir kali pose ✌️ kelihatan (buat toleransi motion blur waktu tangan gerak cepat). */
    private var lastTwoFingerT = 0L

    val isDragging: Boolean get() = dragging
    val isPointerActive: Boolean get() = pointerActive

    /** Rasio jarak ujung jempol ke ujung jari tengah terakhir (buat kalibrasi klik di UI). */
    @Volatile var lastThumbRatio: Float = -1f
        private set

    @Synchronized
    fun reset() {
        if (dragging) endDrag()
        if (pointerActive) hidePointer()
        pointerSeenSince = 0L
        history.clear()
        handPresentSince = 0L
        resetCandidate()
        lastFiredStatic = null
        releaseSince = 0L
        pinchActive = false
        pinchSince = 0L
        lastTwoFingerT = 0L
        blockedKind = null
        prevCenter = null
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
        if (cfg.twoFingerScroll && isTwoFingerPose(frame, lm, ar)) lastTwoFingerT = t
        updateReverseBlock(center, t)
        history.addLast(Sample(t, center.x, center.y))
        while (history.isNotEmpty() && t - history.first().t > cfg.swipeWindowMs) history.removeFirst()

        // 1) DRAG YANG LAGI JALAN ----------------------------------------------
        if (dragging) {
            if (!dragAllowed(dragKind, cfg)) {
                endDrag()
            } else {
                continueDrag(frame, lm, ar, center, t, cfg)
                return
            }
        }

        // 2) POINTER TELUNJUK --------------------------------------------------
        if (cfg.pointerMode) {
            if (handlePointer(frame, lm, ar, t, cfg)) return
        } else if (pointerActive) {
            hidePointer()
        }

        // 3) MULAI DRAG --------------------------------------------------------
        // Sengaja sebelum cek cooldown: pose yang barusan kepicu nggak boleh ngeblok drag.
        if (t >= dragBlockedUntil && t - handPresentSince >= DRAG_ARM_MS && pinchSince == 0L && !pinchActive) {
            val ref = history.firstOrNull { t - it.t <= DRAG_START_WINDOW_MS }
            if (ref != null) {
                val dx = center.x - ref.x
                val dy = center.y - ref.y
                // Pakai memori: waktu tangan gerak cepat, kamera suka blur dan pose ✌️
                // kebaca jadi pose lain beberapa frame.
                val twoFinger = cfg.twoFingerScroll && lastTwoFingerT > 0L &&
                    t - lastTwoFingerT <= TWO_FINGER_MEMORY_MS
                if (twoFinger) {
                    val dir = if (dy > 0) 1 else -1
                    if (abs(dy) >= cfg.dragStartDistance && abs(dy) > abs(dx) && !isBlocked(DragKind.VERTICAL, dir) &&
                        consistentMotion(vertical = true, dir = dir, t = t)
                    ) {
                        startDrag(DragKind.VERTICAL, dir, abs(dy), abs(dy) * 1000f / (t - ref.t).coerceAtLeast(1L), lm, center, t)
                        return
                    }
                } else if (cfg.airDrag) {
                    val dir = if (dx > 0) 1 else -1
                    if (abs(dx) >= cfg.dragStartDistance && abs(dx) > abs(dy) * 1.5f && !isBlocked(DragKind.HORIZONTAL, dir) &&
                        consistentMotion(vertical = false, dir = dir, t = t)
                    ) {
                        startDrag(DragKind.HORIZONTAL, dir, abs(dx), abs(dx) * 1000f / (t - ref.t).coerceAtLeast(1L), lm, center, t)
                        return
                    }
                }
            }
        }

        if (t < cooldownUntil) return

        // 4) SWIPE KLASIK (kalau mode telapak-geser mati) ---------------------
        val swipe = if (!cfg.airDrag && t - handPresentSince >= 150) detectSwipe(cfg) else null
        if (swipe != null) {
            fire(swipe, t, cfg.cooldownMs)
            history.clear()
            resetCandidate()
            lastFiredStatic = classifyStatic(frame, lm, ar, cfg)
            releaseSince = 0L
            return
        }

        // 5) PINCH -------------------------------------------------------------
        val handSize = handSize(lm, ar)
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
            return
        } else {
            pinchSince = 0L
        }

        // 6) POSE STATIS -------------------------------------------------------
        val pose = classifyStatic(frame, lm, ar, cfg)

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
        // Toleransi diam lebih ketat dari ambang mulai drag, biar tangan yang baru
        // mulai gerak nggak dianggap "lagi nahan pose".
        val stillTol = if (cfg.airDrag || cfg.twoFingerScroll)
            minOf(cfg.stillTolerance, cfg.dragStartDistance * 0.6f) else cfg.stillTolerance
        if (hypot(center.x - start.x, center.y - start.y) > stillTol) {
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

    // ================================================================ POINTER

    /** @return true kalau frame ini "dimakan" mode pointer (langkah lain di-skip). */
    private fun handlePointer(frame: HandFrame, lm: List<Pt>, ar: Float, t: Long, cfg: EngineConfig): Boolean {
        val hs = handSize(lm, ar)
        // Klik = ujung jempol ketemu ujung jari tengah
        val thumbD = minOf(
            dist(lm[THUMB_TIP], lm[MIDDLE_TIP], ar),
            dist(lm[THUMB_TIP], lm[MIDDLE_MCP + 2], ar),
        ) / hs

        val isPointer = if (!pointerActive) {
            // Masuk mode pointer: telunjuk doang. Jangan masuk kalau barusan pose ✌️
            // (lagi scroll, jari tengah blur kebaca kelipat).
            isPointerPose(frame, lm, ar) &&
                !(cfg.twoFingerScroll && lastTwoFingerT > 0L && t - lastTwoFingerT <= TWO_FINGER_MEMORY_MS)
        } else {
            // Tetap di mode pointer selama telunjuk lurus, manis & kelingking kelipat.
            // Jari tengah boleh gerak (buat klik), asal lagi deket jempol.
            isPointerPose(frame, lm, ar) ||
                (isFingerExtended(lm, INDEX_MCP, ar) && !isFingerExtended(lm, RING_MCP, ar) &&
                    !isFingerExtended(lm, PINKY_MCP, ar) && thumbD < THUMB_OPEN)
        }

        if (!pointerActive) {
            if (!isPointer) {
                pointerSeenSince = 0L
                return false
            }
            if (pointerSeenSince == 0L) pointerSeenSince = t
            if (t - pointerSeenSince < POINTER_ARM_MS) return true // nunggu stabil, jangan mulai drag
            pointerActive = true
            pointerLostSince = 0L
            filterX.reset()
            filterY.reset()
            cursorHistory.clear()
            thumbClosed = null
            resetCandidate()
            pointerListener?.onPointerShow()
        }

        if (isPointer) {
            pointerLostSince = 0L
        } else {
            if (pointerLostSince == 0L) pointerLostSince = t
            if (t - pointerLostSince >= POINTER_EXIT_MS) {
                hidePointer()
                dragBlockedUntil = t + DRAG_COOLDOWN_MS
                history.clear()
                return false
            }
        }

        // Posisi kursor = ujung telunjuk, dipetakan dari "area gerak" ke seluruh layar
        val tip = lm[INDEX_TIP]
        val a = cfg.pointerArea.coerceIn(0.3f, 1f)
        val ah = a * 0.85f
        val nx = ((tip.x - (0.5f - a / 2f)) / a).coerceIn(0f, 1f)
        val ny = ((tip.y - (POINTER_CENTER_Y - ah / 2f)) / ah).coerceIn(0f, 1f)
        val sx = filterX.filter(nx, t)
        val sy = filterY.filter(ny, t)
        cursorHistory.addLast(CursorSample(t, sx, sy))
        while (cursorHistory.isNotEmpty() && t - cursorHistory.first().t > 500) cursorHistory.removeFirst()
        pointerListener?.onPointerMove(sx, sy)

        lastThumbRatio = thumbD
        val closed: Boolean? = when {
            thumbD < THUMB_CLOSE -> true
            thumbD > THUMB_OPEN -> false
            else -> thumbClosed
        }
        if (thumbClosed == false && closed == true && t - lastClickT >= CLICK_DEBOUNCE_MS) {
            lastClickT = t
            // Pakai posisi kursor sebelum jempol mulai gerak, biar nggak meleset
            val past = cursorHistory.lastOrNull { t - it.t >= CLICK_LOOKBACK_MS } ?: cursorHistory.first()
            pointerListener?.onPointerClick(past.x, past.y)
        }
        if (closed != null) thumbClosed = closed
        return true
    }

    private fun hidePointer() {
        pointerActive = false
        pointerSeenSince = 0L
        pointerLostSince = 0L
        cursorHistory.clear()
        thumbClosed = null
        lastThumbRatio = -1f
        pointerListener?.onPointerHide()
    }

    // =================================================================== DRAG

    private fun dragAllowed(kind: DragKind, cfg: EngineConfig) = when (kind) {
        DragKind.HORIZONTAL -> cfg.airDrag
        DragKind.VERTICAL -> cfg.twoFingerScroll
    }

    private fun isBlocked(kind: DragKind, dir: Int) = blockedKind == kind && blockedDir == dir

    /**
     * Gerakan beneran = beberapa frame berturut-turut gerak searah. Ini nyaring
     * "loncatan" titik tangan 1 frame dari model dan getaran waktu tangan ngatur pose.
     */
    private fun consistentMotion(vertical: Boolean, dir: Int, t: Long): Boolean {
        val recent = history.filter { t - it.t <= DRAG_START_WINDOW_MS }
        if (recent.size < MIN_CONSISTENT_STEPS + 1) return false
        val tail = recent.takeLast(MIN_CONSISTENT_STEPS + 1)
        for (i in 1 until tail.size) {
            val step = (if (vertical) tail[i].y - tail[i - 1].y else tail[i].x - tail[i - 1].x) * dir
            if (step < MIN_STEP || step > MAX_STEP) return false
        }
        return true
    }

    private fun updateReverseBlock(center: Pt, t: Long) {
        val prev = prevCenter
        val dt = (t - prevT).coerceAtLeast(1L)
        prevCenter = center
        prevT = t
        if (blockedKind == null || prev == null) return
        val speed = hypot(center.x - prev.x, center.y - prev.y) * 1000f / dt
        if (speed < PAUSE_SPEED) {
            if (pausedSince == 0L) pausedSince = t
            if (t - pausedSince >= PAUSE_MS) blockedKind = null
        } else {
            pausedSince = 0L
        }
        if (t - blockedSince >= BLOCK_MAX_MS) blockedKind = null
    }

    /**
     * Titik yang dilacak waktu drag. Swipe 2 jari pakai ujung telunjuk (yang paling
     * banyak gerak waktu orang swipe), geser telapak pakai tengah telapak.
     */
    private fun dragPoint(kind: DragKind, lm: List<Pt>, center: Pt): Pt =
        if (kind == DragKind.VERTICAL) lm[INDEX_TIP] else center

    private fun startDrag(
        kind: DragKind, dir: Int, initialAmount: Float, initialSpeed: Float,
        lm: List<Pt>, center: Pt, t: Long,
    ) {
        dragging = true
        dragKind = kind
        dragDir = dir
        val p = dragPoint(kind, lm, center)
        dragFilterX.reset()
        dragFilterY.reset()
        dragLast = Pt(dragFilterX.filter(p.x, t), dragFilterY.filter(p.y, t))
        dragRawLast = p
        dragRawExtreme = if (kind == DragKind.VERTICAL) p.y else p.x
        dragLastFrameT = t
        dragLastMoveT = t
        dragSpeeds.clear()
        // Bawa kecepatan gerakan sebelum swipe kedeteksi, biar kibasan cepat tetap fling
        dragSpeeds.addLast(t to initialSpeed)
        dragTotal = 0f
        dragStartT = t
        blockedKind = null
        resetCandidate()
        dragListener?.onDragStart(kind, dir)
        emitDragMove(initialAmount)
    }

    private fun continueDrag(frame: HandFrame, lm: List<Pt>, ar: Float, center: Pt, t: Long, cfg: EngineConfig) {
        val vertical = dragKind == DragKind.VERTICAL
        val raw = dragPoint(dragKind, lm, center)
        val rawLast = dragRawLast ?: raw
        val dt = (t - dragLastFrameT).coerceAtLeast(1L)
        dragRawLast = raw
        dragLastFrameT = t

        // Gerak mentah → buat keputusan (kibasan, berhenti, balik arah) biar responsif
        val rawAlong = if (vertical) raw.y - rawLast.y else raw.x - rawLast.x
        val rawPos = if (vertical) raw.y else raw.x
        if ((rawPos - dragRawExtreme) * dragDir > 0f) dragRawExtreme = rawPos
        val rawAmount = max(0f, rawAlong * dragDir)
        val speed = rawAmount * 1000f / dt
        dragSpeeds.addLast(t to speed)
        while (dragSpeeds.isNotEmpty() && t - dragSpeeds.first().first > FLICK_WINDOW_MS) dragSpeeds.removeFirst()
        if (rawAmount >= DRAG_MOVE_EPS) dragLastMoveT = t

        // Gerak yang dihaluskan → buat geser layar, biar getaran tangan nggak kebawa
        val fx = dragFilterX.filter(raw.x, t)
        val fy = dragFilterY.filter(raw.y, t)
        val last = dragLast ?: Pt(fx, fy)
        val fAlong = if (vertical) fy - last.y else fx - last.x
        dragLast = Pt(fx, fy)
        // Cuma gerak searah geseran yang dihitung. Gerak balik = "angkat jari".
        val amount = max(0f, fAlong * dragDir)
        if (amount >= DRAG_EMIT_EPS) emitDragMove(amount)

        val peak = dragSpeeds.maxOfOrNull { it.second } ?: 0f
        val flickRelease = speed < DRAG_STOP_SPEED && peak >= cfg.flickSpeed
        val stillRelease = t - dragLastMoveT >= DRAG_STILL_MS
        val reverseRelease = rawAlong * dragDir < -DRAG_RETURN_EPS

        if (flickRelease || stillRelease || reverseRelease) {
            // Filter agak ketinggalan dari tangan: kirim sisa jarak sampai titik terjauh
            // yang dicapai tangan, biar total geseran pas (juga waktu tangan balik arah)
            val lag = (dragRawExtreme - (if (vertical) fy else fx)) * dragDir
            if (lag > 0f) emitDragMove(lag)

            val kind = dragKind
            val dir = dragDir
            endDrag()
            history.clear()
            resetCandidate()
            lastFiredStatic = classifyStatic(frame, lm, ar, cfg)
            releaseSince = 0L
            dragBlockedUntil = t + DRAG_COOLDOWN_MS
            // Tangan biasanya balik ke posisi awal abis swipe: jangan dianggap swipe kebalikannya.
            // Tapi kalau geseran tadi cuma kecil (ancang-ancang), jangan ngeblok arah sebaliknya,
            // soalnya justru itu swipe yang dimaksud.
            val wasRealSwipe = dragTotal >= SUBSTANTIAL_SWIPE || t - dragStartT >= SUBSTANTIAL_SWIPE_MS
            if (wasRealSwipe) {
                blockedKind = kind
                blockedDir = -dir
                blockedSince = t
                // Kalau lepasnya karena tangan diam, hitungan "diam" mulai dari tangan berhenti
                pausedSince = when {
                    stillRelease -> dragLastMoveT
                    flickRelease -> t
                    else -> 0L
                }
            } else {
                blockedKind = null
                dragBlockedUntil = t
            }
        }
    }

    private fun emitDragMove(amount: Float) {
        if (amount <= 0f) return
        dragTotal += amount
        // Jari virtual ngikutin arah tangan, persis kayak jari di layar
        when (dragKind) {
            DragKind.HORIZONTAL -> dragListener?.onDragMove(dragDir * amount, 0f)
            DragKind.VERTICAL -> dragListener?.onDragMove(0f, dragDir * amount)
        }
    }

    private fun endDrag() {
        dragging = false
        dragLast = null
        dragRawLast = null
        dragSpeeds.clear()
        dragListener?.onDragEnd()
    }

    // ================================================================ UTILITY

    private fun fire(g: GestureType, t: Long, cooldown: Long) {
        lastFireTime = t
        cooldownUntil = t + cooldown
        onGesture(g)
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
            val g = GestureType.fromMediaPipeLabel(label)
            if (g != null) {
                // Pose ini dipakai mode gerakan, jadi nggak dipakai sebagai aksi statis
                if (g == GestureType.VICTORY && cfg.twoFingerScroll) return null
                if (g == GestureType.POINTING_UP && cfg.pointerMode) return null
                return g
            }
        }
        return when (countExtendedFingers(lm, ar)) {
            3 -> GestureType.THREE_FINGERS
            4 -> GestureType.FOUR_FINGERS
            else -> null
        }
    }

    private fun isTwoFingerPose(frame: HandFrame, lm: List<Pt>, ar: Float): Boolean {
        if (frame.label == "Victory" && frame.score >= 0.5f) return true
        return isFingerExtended(lm, INDEX_MCP, ar) && isFingerExtended(lm, MIDDLE_MCP, ar) &&
            !isFingerExtended(lm, RING_MCP, ar) && !isFingerExtended(lm, PINKY_MCP, ar)
    }

    private fun isPointerPose(frame: HandFrame, lm: List<Pt>, ar: Float): Boolean {
        // Label "Pointing_Up" cuma bantu buat telunjuk; jari tengah tetap dicek pakai bentuk,
        // soalnya 2 jari yang rapat sering kebaca model sebagai Pointing_Up.
        val index = isFingerExtended(lm, INDEX_MCP, ar) ||
            (frame.label == "Pointing_Up" && frame.score >= 0.5f)
        return index && !isFingerExtended(lm, MIDDLE_MCP, ar) &&
            !isFingerExtended(lm, RING_MCP, ar) && !isFingerExtended(lm, PINKY_MCP, ar)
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

    private fun isThumbExtended(lm: List<Pt>, ar: Float): Boolean {
        val straight = angleDeg(vec(lm[THUMB_MCP], lm[THUMB_IP], ar), vec(lm[THUMB_IP], lm[THUMB_TIP], ar)) < 35f
        val away = dist(lm[THUMB_TIP], lm[PINKY_MCP], ar) > dist(lm[THUMB_MCP], lm[PINKY_MCP], ar) * 1.05f
        return straight && away
    }

    private fun handSize(lm: List<Pt>, ar: Float) = dist(lm[WRIST], lm[MIDDLE_MCP], ar).coerceAtLeast(1e-4f)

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
        const val MIDDLE_TIP = 12
        const val RING_MCP = 13
        const val PINKY_MCP = 17

        private const val PINCH_ON = 0.22f
        private const val PINCH_OFF = 0.38f
        private const val RELEASE_MS = 300L

        /** Tangan harus kelihatan selama ini dulu sebelum boleh mulai drag. */
        private const val DRAG_ARM_MS = 250L
        private const val DRAG_START_WINDOW_MS = 200L
        /** Gerak per frame di bawah ini dianggap getaran, diabaikan. */
        private const val DRAG_MOVE_EPS = 0.003f
        /** Gerak (yang udah dihaluskan) di bawah ini nggak dikirim ke layar. */
        private const val DRAG_EMIT_EPS = 0.0005f
        /** Gerak balik lebih dari ini per frame = jari diangkat. */
        private const val DRAG_RETURN_EPS = 0.012f
        /** Di bawah kecepatan ini (frame/detik) tangan dianggap berhenti. */
        private const val DRAG_STOP_SPEED = 0.15f
        private const val DRAG_STILL_MS = 250L
        private const val FLICK_WINDOW_MS = 200L
        private const val DRAG_COOLDOWN_MS = 250L
        /** Tangan dianggap "berhenti" (blok gerak balik dibuka) di bawah kecepatan ini. */
        private const val PAUSE_SPEED = 0.25f
        /** Tangan harus diam selama ini dulu sebelum boleh swipe ke arah sebaliknya. */
        private const val PAUSE_MS = 350L
        private const val BLOCK_MAX_MS = 1500L
        /** Geseran lebih kecil & lebih singkat dari ini dianggap ancang-ancang, bukan swipe. */
        private const val SUBSTANTIAL_SWIPE = 0.12f
        private const val SUBSTANTIAL_SWIPE_MS = 400L
        /** Mulai swipe butuh sekian frame berturut-turut gerak searah. */
        private const val MIN_CONSISTENT_STEPS = 3
        private const val MIN_STEP = 0.002f
        /** Loncatan lebih dari ini dalam 1 frame dianggap glitch model, bukan gerakan. */
        private const val MAX_STEP = 0.15f

        private const val POINTER_ARM_MS = 200L
        private const val POINTER_EXIT_MS = 300L
        /** Titik tengah vertikal area gerak telunjuk (tangan biasanya agak di atas tengah frame). */
        private const val POINTER_CENTER_Y = 0.42f
        /**
         * Jempol ketemu jari tengah kalau rasio < ini, lepas kalau > THUMB_OPEN.
         * Dikalibrasi dari tangan user: nempel 0.05–0.10, lepas 0.15–0.26.
         */
        private const val THUMB_CLOSE = 0.11f
        private const val THUMB_OPEN = 0.14f
        private const val TWO_FINGER_MEMORY_MS = 350L
        private const val CLICK_LOOKBACK_MS = 120L
        private const val CLICK_DEBOUNCE_MS = 350L
    }
}
