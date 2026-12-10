package id.gesturetab.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bikin 21 landmark sintetis. cx,cy = posisi pergelangan, jari menghadap ke atas.
 * thumbTap = ujung jempol ketemu ujung jari tengah (klik pointer).
 */
fun hand(
    cx: Float, cy: Float,
    thumb: Boolean, index: Boolean, middle: Boolean, ring: Boolean, pinky: Boolean,
    pinch: Boolean = false, thumbTap: Boolean = false,
): List<Pt> {
    val p = MutableList(21) { Pt(cx, cy) }
    p[0] = Pt(cx, cy)
    val mcpX = floatArrayOf(-0.06f, -0.02f, 0.02f, 0.06f) // index..pinky
    val ext = booleanArrayOf(index, middle, ring, pinky)
    for (f in 0 until 4) {
        val base = 5 + f * 4
        val x = cx + mcpX[f]
        val mcpY = cy - 0.15f
        p[base] = Pt(x, mcpY)
        p[base + 1] = Pt(x, mcpY - 0.06f)
        if (ext[f]) {
            p[base + 2] = Pt(x, mcpY - 0.10f); p[base + 3] = Pt(x, mcpY - 0.14f)
        } else { // ditekuk balik ke telapak
            p[base + 2] = Pt(x, mcpY - 0.03f); p[base + 3] = Pt(x, mcpY + 0.01f)
        }
    }
    // jempol (sisi kiri)
    p[1] = Pt(cx - 0.05f, cy - 0.04f); p[2] = Pt(cx - 0.09f, cy - 0.07f)
    if (thumb) { p[3] = Pt(cx - 0.12f, cy - 0.10f); p[4] = Pt(cx - 0.15f, cy - 0.13f) }
    else { p[3] = Pt(cx - 0.06f, cy - 0.10f); p[4] = Pt(cx - 0.01f, cy - 0.11f) }
    if (pinch) { p[4] = p[8]; p[3] = Pt(cx - 0.10f, cy - 0.15f); p[2] = Pt(cx - 0.09f, cy - 0.08f) }
    if (thumbTap) { p[4] = p[12]; p[3] = Pt(cx - 0.06f, cy - 0.12f) }
    return p
}

fun palm(x: Float, y: Float = 0.6f) = hand(x, y, true, true, true, true, true)
fun peace(x: Float, y: Float) = hand(x, y, false, true, true, false, false)
fun point(x: Float, y: Float, thumbOut: Boolean = true, tap: Boolean = false) =
    hand(x, y, thumbOut, true, false, false, false, thumbTap = tap)

class DragRec(private val clock: () -> Long) : DragListener {
    val events = mutableListOf<String>()
    val kinds = mutableListOf<DragKind>()
    val dirs = mutableListOf<Int>()
    var sumX = 0f
    var sumY = 0f
    val stepsY = mutableListOf<Float>()
    var startT = -1L
    var endT = -1L
    override fun onDragStart(kind: DragKind, dir: Int) { events += "start"; kinds += kind; dirs += dir; startT = clock() }
    override fun onDragMove(dx: Float, dy: Float) {
        sumX += dx; sumY += dy
        if (dy != 0f) stepsY += dy
        if (events.lastOrNull() != "move") events += "move"
    }
    override fun onDragEnd() { events += "end"; endT = clock() }
}

class PointerRec : PointerListener {
    val events = mutableListOf<String>()
    val moves = mutableListOf<Pair<Float, Float>>()
    val clicks = mutableListOf<Pair<Float, Float>>()
    override fun onPointerShow() { events += "show" }
    override fun onPointerMove(x: Float, y: Float) { moves += x to y }
    override fun onPointerClick(x: Float, y: Float) { events += "click"; clicks += x to y }
    override fun onPointerHide() { events += "hide" }
}

class Sim(cfg: EngineConfig = EngineConfig()) {
    val fired = mutableListOf<Pair<Long, GestureType>>()
    var t = 1000L
    val drag = DragRec { t }
    val pointer = PointerRec()
    val engine = GestureEngine(cfg, drag, pointer) { fired += t to it }
    fun frames(ms: Long, label: String?, score: Float = 0.9f, hand: String = "Right", lm: (Long) -> List<Pt>?) {
        val end = t + ms
        val start = t
        while (t < end) { engine.process(HandFrame(t, label, score, lm(t - start), 4f / 3f, hand)); t += 66 }
    }
    fun names() = fired.map { it.second }
}

class GestureEngineTest {

    // ---------------------------------------------------------- pose statis

    @Test
    fun `Open palm ditahan  1x OPEN_PALM`() {
        val s = Sim(); s.frames(1500, "Open_Palm") { palm(0.5f, 0.8f) }
        assertEquals(listOf(GestureType.OPEN_PALM), s.names())
    }

    @Test
    fun `3 jari  THREE_FINGERS`() {
        val s = Sim(); s.frames(1500, "None", 0.8f) { hand(0.5f, 0.8f, false, true, true, true, false) }
        assertEquals(listOf(GestureType.THREE_FINGERS), s.names())
    }

    @Test
    fun `4 jari  FOUR_FINGERS`() {
        val s = Sim(); s.frames(1500, "None", 0.8f) { hand(0.5f, 0.8f, false, true, true, true, true) }
        assertEquals(listOf(GestureType.FOUR_FINGERS), s.names())
    }

    @Test
    fun `Pinch OK sign  1x PINCH`() {
        val s = Sim(); s.frames(1500, "None", 0.8f) { hand(0.5f, 0.8f, false, true, true, true, true, pinch = true) }
        assertEquals(listOf(GestureType.PINCH), s.names())
    }

    @Test
    fun `Kepalan  CLOSED_FIST bukan pinch`() {
        val s = Sim(); s.frames(1500, "Closed_Fist") { hand(0.5f, 0.8f, false, false, false, false, false) }
        assertEquals(listOf(GestureType.CLOSED_FIST), s.names())
    }

    @Test
    fun `Repeat mode jempol ditahan  berulang`() {
        val s = Sim(EngineConfig(repeatWhileHeld = true))
        s.frames(3000, "Thumb_Up") { hand(0.5f, 0.8f, true, false, false, false, false) }
        assertTrue("${s.names()}", s.names().size >= 3 && s.names().all { it == GestureType.THUMB_UP })
    }

    @Test
    fun `Label kedip singkat nggak bikin dobel`() {
        val s = Sim()
        val thumbUp = hand(0.5f, 0.8f, true, false, false, false, false)
        s.frames(1000, "Thumb_Up") { thumbUp }
        s.frames(130, "None", 0.3f) { thumbUp }
        s.frames(1000, "Thumb_Up") { thumbUp }
        assertEquals(listOf(GestureType.THUMB_UP), s.names())
    }

    @Test
    fun `Tangan pergi lalu balik  kepicu lagi`() {
        val s = Sim()
        val thumbUp = hand(0.5f, 0.8f, true, false, false, false, false)
        s.frames(1000, "Thumb_Up") { thumbUp }
        s.frames(500, null) { null }
        s.frames(1000, "Thumb_Up") { thumbUp }
        assertEquals(listOf(GestureType.THUMB_UP, GestureType.THUMB_UP), s.names())
    }

    @Test
    fun `Tangan melambai  nggak kepicu pose`() {
        val s = Sim()
        s.frames(2000, "Open_Palm") { dt -> palm(0.5f + 0.12f * kotlin.math.sin(dt / 80.0).toFloat(), 0.8f) }
        assertTrue("${s.names()}", s.names().none { it == GestureType.OPEN_PALM })
    }

    @Test
    fun `Tangan sedikit goyang wajar  tetap kepicu`() {
        val s = Sim()
        s.frames(1500, "Open_Palm") { dt -> palm(0.5f + 0.01f * kotlin.math.sin(dt / 120.0).toFloat(), 0.8f) }
        assertEquals(listOf(GestureType.OPEN_PALM), s.names())
    }

    // ------------------------------------------------------- swipe klasik

    @Test
    fun `Mode klasik swipe kanan  SWIPE_RIGHT tanpa palm nyusul`() {
        val s = Sim(EngineConfig(airDrag = false))
        s.frames(300, "Open_Palm") { palm(0.3f, 0.8f) }
        s.frames(330, "Open_Palm") { dt -> palm(0.3f + 0.4f * dt / 330f, 0.8f) }
        s.frames(1500, "Open_Palm") { palm(0.7f, 0.8f) }
        assertEquals(listOf(GestureType.SWIPE_RIGHT), s.names())
        assertTrue(s.drag.events.isEmpty())
    }

    // ------------------------------------------------ telapak kiri-kanan

    @Test
    fun `Telapak geser pelan ke kanan  layar ngikutin lalu lepas waktu diam`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.3f) }
        s.frames(1000, "Open_Palm") { dt -> palm(0.3f + 0.3f * dt / 1000f) }
        val stopT = s.t
        s.frames(1500, "Open_Palm") { palm(0.6f) }
        assertEquals(listOf("start", "move", "end"), s.drag.events)
        assertEquals(listOf(DragKind.HORIZONTAL), s.drag.kinds)
        assertTrue("sumX ${s.drag.sumX}", s.drag.sumX in 0.24f..0.32f)
        assertEquals(0f, s.drag.sumY)
        assertTrue("lepas ${s.drag.endT - stopT}ms", s.drag.endT - stopT >= 250)
        val afterDrag = s.fired.filter { it.first >= s.drag.startT }
        assertTrue("$afterDrag", afterDrag.isEmpty())
    }

    @Test
    fun `Kibasan cepat  lepas langsung biar fling`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.3f) }
        s.frames(200, "Open_Palm") { dt -> palm(0.3f + 0.3f * dt / 200f) }
        val stopT = s.t
        s.frames(800, "Open_Palm") { palm(0.6f) }
        assertEquals(listOf("start", "move", "end"), s.drag.events)
        assertTrue("lepas ${s.drag.endT - stopT}ms", s.drag.endT - stopT <= 140)
    }

    @Test
    fun `Telapak gerak ke atas  bukan scroll lagi`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.5f, 0.8f) }
        s.frames(600, "Open_Palm") { dt -> palm(0.5f, 0.8f - 0.3f * dt / 600f) }
        assertTrue("${s.drag.events}", s.drag.events.isEmpty())
    }

    @Test
    fun `Tangan keluar frame waktu drag  drag selesai`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.3f) }
        s.frames(500, "Open_Palm") { dt -> palm(0.3f + 0.3f * dt / 500f) }
        s.frames(300, null) { null }
        assertEquals(listOf("start", "move", "end"), s.drag.events)
    }

    @Test
    fun `Tangan diam  nggak ada drag`() {
        val s = Sim(); s.frames(2000, "None", 0.4f) { palm(0.5f) }
        assertTrue(s.drag.events.isEmpty())
    }

    @Test
    fun `Tangan baru masuk frame  nggak langsung drag`() {
        val s = Sim(); s.frames(200, "Open_Palm") { dt -> palm(0.1f + 0.4f * dt / 200f) }
        assertTrue(s.drag.events.isEmpty())
    }

    // ------------------------------------------------------ scroll 2 jari

    @Test
    fun `2 jari naik  jari virtual naik ngikutin`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.8f) }
        s.frames(500, "Victory") { dt -> peace(0.5f, 0.8f - 0.3f * dt / 500f) }
        s.frames(800, "Victory") { peace(0.5f, 0.5f) }
        assertEquals(listOf(DragKind.VERTICAL), s.drag.kinds)
        assertEquals(listOf(-1), s.drag.dirs)
        assertEquals(listOf("start", "move", "end"), s.drag.events)
        assertTrue("sumY ${s.drag.sumY}", s.drag.sumY < -0.24f && s.drag.sumX == 0f)
    }

    @Test
    fun `2 jari turun  jari virtual turun ngikutin`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.4f) }
        s.frames(500, "Victory") { dt -> peace(0.5f, 0.4f + 0.3f * dt / 500f) }
        s.frames(800, "Victory") { peace(0.5f, 0.7f) }
        assertEquals(listOf(1), s.drag.dirs)
        assertTrue("sumY ${s.drag.sumY}", s.drag.sumY > 0.24f)
    }

    @Test
    fun `Tangan kanan atau kiri sama aja`() {
        for (side in listOf("Left", "Right")) {
            val s = Sim()
            s.frames(400, "Victory", hand = side) { peace(0.5f, 0.8f) }
            s.frames(500, "Victory", hand = side) { dt -> peace(0.5f, 0.8f - 0.3f * dt / 500f) }
            assertEquals("tangan $side", listOf(-1), s.drag.dirs)
        }
    }

    @Test
    fun `Swipe naik berulang  tangan balik turun diabaikan`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.8f) }
        repeat(3) {
            s.frames(330, "Victory") { dt -> peace(0.5f, 0.8f - 0.3f * dt / 330f) } // swipe naik
            s.frames(330, "Victory") { dt -> peace(0.5f, 0.5f + 0.3f * dt / 330f) } // balik turun
        }
        assertEquals("3x swipe naik doang ${s.drag.dirs}", listOf(-1, -1, -1), s.drag.dirs)
        assertTrue("sumY ${s.drag.sumY}", s.drag.sumY in -0.95f..-0.6f)
    }

    @Test
    fun `Swipe turun berulang  tangan balik naik diabaikan`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.4f) }
        repeat(3) {
            s.frames(330, "Victory") { dt -> peace(0.5f, 0.4f + 0.3f * dt / 330f) }
            s.frames(330, "Victory") { dt -> peace(0.5f, 0.7f - 0.3f * dt / 330f) }
        }
        assertEquals(listOf(1, 1, 1), s.drag.dirs)
    }

    @Test
    fun `Ganti arah setelah tangan berhenti  kebaca`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.6f) }
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.6f - 0.25f * dt / 330f) } // naik
        s.frames(500, "Victory") { peace(0.5f, 0.35f) }                          // diam
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.35f + 0.25f * dt / 330f) } // turun
        assertEquals(listOf(-1, 1), s.drag.dirs)
    }

    @Test
    fun `2 jari rapat kebaca Pointing_Up  tetap scroll bukan pointer`() {
        val s = Sim()
        s.frames(400, "Pointing_Up") { peace(0.5f, 0.8f) }
        s.frames(500, "Pointing_Up") { dt -> peace(0.5f, 0.8f - 0.3f * dt / 500f) }
        assertEquals(listOf(DragKind.VERTICAL), s.drag.kinds)
        assertTrue("${s.pointer.events}", s.pointer.events.isEmpty())
    }

    @Test
    fun `2 jari ditahan diam  nggak screenshot nggak scroll`() {
        val s = Sim(); s.frames(2000, "Victory") { peace(0.5f, 0.6f) }
        assertTrue("${s.names()} ${s.drag.events}", s.names().isEmpty() && s.drag.events.isEmpty())
    }

    @Test
    fun `Scroll 2 jari dimatiin  peace jadi pose statis lagi`() {
        val s = Sim(EngineConfig(twoFingerScroll = false)); s.frames(1500, "Victory") { peace(0.5f, 0.6f) }
        assertEquals(listOf(GestureType.VICTORY), s.names())
    }

    @Test
    fun `Telapak geser kanan berulang  tangan balik kiri diabaikan`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.3f) }
        repeat(2) {
            s.frames(330, "Open_Palm") { dt -> palm(0.3f + 0.3f * dt / 330f) }
            s.frames(330, "Open_Palm") { dt -> palm(0.6f - 0.3f * dt / 330f) }
        }
        assertEquals(listOf(1, 1), s.drag.dirs)
    }

    // ----------------------------------------------------- pointer telunjuk

    @Test
    fun `Telunjuk  kursor muncul ngikutin lalu hilang waktu tangan pergi`() {
        val s = Sim()
        s.frames(600, "Pointing_Up") { point(0.35f, 0.5f) }
        s.frames(800, "Pointing_Up") { dt -> point(0.35f + 0.3f * dt / 800f, 0.5f) }
        s.frames(600, "Pointing_Up") { point(0.65f, 0.5f) }
        s.frames(400, null) { null }
        assertEquals(listOf("show", "hide"), s.pointer.events)
        val first = s.pointer.moves.first().first
        val last = s.pointer.moves.last().first
        assertTrue("kursor gerak ke kanan $first -> $last", last - first > 0.35f)
        assertTrue("telunjuk gerak bukan drag ${s.drag.events}", s.drag.events.isEmpty())
        assertTrue("nggak ada pose statis ${s.names()}", s.names().isEmpty())
    }

    @Test
    fun `Jempol ketemu jari tengah  1x klik di posisi sebelum jari gerak`() {
        val s = Sim()
        s.frames(800, "Pointing_Up") { point(0.5f, 0.5f) }
        val before = s.pointer.moves.last()
        s.frames(200, "Pointing_Up") { point(0.5f, 0.5f, tap = true) }
        s.frames(400, "Pointing_Up") { point(0.5f, 0.5f) }
        assertEquals(listOf("show", "click"), s.pointer.events)
        val c = s.pointer.clicks.first()
        assertTrue("klik di $c, kursor tadi $before", kotlin.math.abs(c.first - before.first) < 0.02f)
    }

    @Test
    fun `Jempol jari tengah dua kali  dua klik`() {
        val s = Sim()
        s.frames(800, "Pointing_Up") { point(0.5f, 0.5f) }
        repeat(2) {
            s.frames(200, "Pointing_Up") { point(0.5f, 0.5f, tap = true) }
            s.frames(400, "Pointing_Up") { point(0.5f, 0.5f) }
        }
        assertEquals(2, s.pointer.clicks.size)
    }

    @Test
    fun `Masuk pointer dengan jempol udah nempel  nggak langsung klik`() {
        val s = Sim()
        s.frames(1000, "Pointing_Up") { point(0.5f, 0.5f, tap = true) }
        assertTrue("${s.pointer.events}", s.pointer.clicks.isEmpty())
    }

    @Test
    fun `Pointer dimatiin  telunjuk jadi pose statis`() {
        val s = Sim(EngineConfig(pointerMode = false)); s.frames(1500, "Pointing_Up") { point(0.5f, 0.5f) }
        assertEquals(listOf(GestureType.POINTING_UP), s.names())
        assertTrue(s.pointer.events.isEmpty())
    }

    @Test
    fun `Jari tengah agak kebuka waktu klik  pointer tetap aktif dan klik kebaca`() {
        val s = Sim()
        s.frames(800, "Pointing_Up") { point(0.5f, 0.5f) }
        // jari tengah setengah kebuka nyamperin jempol, label model jadi None
        s.frames(200, "None", 0.4f) {
            val p = hand(0.5f, 0.5f, false, true, true, false, false).toMutableList()
            p[4] = p[12]
            p
        }
        s.frames(400, "Pointing_Up") { point(0.5f, 0.5f) }
        assertEquals(listOf("show", "click"), s.pointer.events)
    }

    @Test
    fun `Jempol nempel telunjuk doang  bukan klik`() {
        val s = Sim()
        s.frames(800, "Pointing_Up") { point(0.5f, 0.5f) }
        s.frames(200, "Pointing_Up") {
            val p = point(0.5f, 0.5f).toMutableList()
            p[4] = p[6] // jempol ke sendi telunjuk, bukan ke jari tengah
            p
        }
        s.frames(400, "Pointing_Up") { point(0.5f, 0.5f) }
        assertTrue("${s.pointer.events}", s.pointer.clicks.isEmpty())
    }

    @Test
    fun `Scroll 2 jari kena motion blur  tetap scroll bukan pointer`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.8f) }
        // waktu gerak cepat, jari tengah kebaca kelipat & label hilang
        s.frames(400, "None", 0.3f) { dt -> point(0.5f, 0.8f - 0.3f * dt / 400f, thumbOut = false) }
        s.frames(600, "Victory") { peace(0.5f, 0.5f) }
        assertEquals(listOf(DragKind.VERTICAL), s.drag.kinds)
        assertTrue("nggak masuk pointer ${s.pointer.events}", s.pointer.events.isEmpty())
    }

    // ----------------------------------------------------------- kehalusan

    @Test
    fun `Tangan gemetar  geseran layar lebih halus tapi jaraknya tetap pas`() {
        val s = Sim()
        val noise = floatArrayOf(0.008f, -0.008f, 0.006f, -0.007f, 0.009f, -0.006f)
        s.frames(400, "Victory") { peace(0.5f, 0.8f) }
        var i = 0
        val rawSteps = mutableListOf<Float>()
        var prev = 0.8f
        s.frames(800, "Victory") { dt ->
            val y = 0.8f - 0.35f * dt / 800f + noise[i++ % noise.size]
            rawSteps += (y - prev); prev = y
            peace(0.5f, y)
        }
        s.frames(800, "Victory") { peace(0.5f, 0.45f) }
        fun stdev(v: List<Float>): Float {
            val m = v.average().toFloat()
            return kotlin.math.sqrt(v.map { (it - m) * (it - m) }.average().toFloat())
        }
        val rawSd = stdev(rawSteps.drop(4))
        // Langkah pertama = lompatan nangkep gerakan sebelum swipe kedeteksi (dihaluskan di sisi layar)
        val outSd = stdev(s.drag.stepsY.drop(1))
        assertTrue("lebih halus: raw $rawSd vs layar $outSd", outSd < rawSd * 0.97f)
        assertTrue("jarak total ${s.drag.sumY}", s.drag.sumY in -0.40f..-0.28f)
        assertEquals("satu geseran doang", 1, s.drag.kinds.size)
    }

    @Test
    fun `Kibasan cepat  jarak total tetap ke-kirim walau filter ketinggalan`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.8f) }
        s.frames(200, "Victory") { dt -> peace(0.5f, 0.8f - 0.3f * dt / 200f) }
        s.frames(600, "Victory") { peace(0.5f, 0.5f) }
        assertTrue("sumY ${s.drag.sumY}", s.drag.sumY in -0.33f..-0.25f)
    }

    // ------------------------------------------------ skenario "kebalik"

    @Test
    fun `Ancang-ancang turun dikit sebelum swipe naik  tetap kebaca naik`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.6f) }
        s.frames(130, "Victory") { dt -> peace(0.5f, 0.6f + 0.04f * dt / 130f) }   // ancang-ancang turun
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.64f - 0.3f * dt / 330f) }   // swipe naik
        s.frames(600, "Victory") { peace(0.5f, 0.34f) }
        assertTrue("dirs ${s.drag.dirs}", s.drag.dirs.isNotEmpty() && s.drag.dirs.last() == -1)
        assertTrue("arah naik nggak keblok: ${s.drag.dirs}", -1 in s.drag.dirs)
    }

    @Test
    fun `Ancang-ancang turun agak panjang  swipe naik setelahnya nggak keblok`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.55f) }
        s.frames(260, "Victory") { dt -> peace(0.5f, 0.55f + 0.07f * dt / 260f) }  // ancang-ancang 7%
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.62f - 0.3f * dt / 330f) }   // swipe naik
        s.frames(600, "Victory") { peace(0.5f, 0.32f) }
        assertEquals("swipe naik kebaca", -1, s.drag.dirs.last())
    }

    @Test
    fun `Swipe naik  tahan bentar di atas  turunin tangan  nggak jadi swipe turun`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.8f) }
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.8f - 0.3f * dt / 330f) }
        s.frames(260, "Victory") { peace(0.5f, 0.5f) }                            // tahan bentar
        s.frames(400, "Victory") { dt -> peace(0.5f, 0.5f + 0.35f * dt / 400f) }   // turunin tangan
        assertEquals(listOf(-1), s.drag.dirs)
    }

    @Test
    fun `Swipe naik lalu tangan diturunin keluar frame  nggak swipe turun`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.7f) }
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.7f - 0.3f * dt / 330f) }
        s.frames(200, "Victory") { peace(0.5f, 0.4f) }
        s.frames(260, "Victory") { dt -> peace(0.5f, 0.4f + 0.5f * dt / 260f) }    // jatuhin tangan
        s.frames(300, null) { null }
        assertEquals(listOf(-1), s.drag.dirs)
    }

    @Test
    fun `Titik tangan loncat 1 frame  nggak mulai swipe`() {
        val s = Sim()
        var i = 0
        s.frames(1500, "Victory") {
            i++
            if (i == 10) peace(0.5f, 0.70f) else peace(0.5f, 0.6f)               // glitch 1 frame
        }
        assertTrue("${s.drag.events}", s.drag.events.isEmpty())
    }

    @Test
    fun `Sengaja ganti arah setelah diam  tetap bisa`() {
        val s = Sim()
        s.frames(400, "Victory") { peace(0.5f, 0.8f) }
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.8f - 0.3f * dt / 330f) }  // naik
        s.frames(600, "Victory") { peace(0.5f, 0.5f) }                            // diam
        s.frames(330, "Victory") { dt -> peace(0.5f, 0.5f + 0.3f * dt / 330f) }  // turun
        assertEquals(listOf(-1, 1), s.drag.dirs)
    }
}
