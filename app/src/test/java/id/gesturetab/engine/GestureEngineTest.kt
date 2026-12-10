package id.gesturetab.engine

import org.junit.Assert.assertTrue
import org.junit.Test

// Bikin 21 landmark sintetis. cx,cy = posisi pergelangan.
fun hand(cx: Float, cy: Float, thumb: Boolean, index: Boolean, middle: Boolean, ring: Boolean, pinky: Boolean, pinch: Boolean = false): List<Pt> {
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
    return p
}

class DragRec(private val clock: () -> Long) : DragListener {
    val events = mutableListOf<String>()
    var sumX = 0f
    var sumY = 0f
    var startT = -1L
    var endT = -1L
    override fun onDragStart() { events += "start"; startT = clock() }
    override fun onDragMove(dx: Float, dy: Float) {
        sumX += dx; sumY += dy
        if (events.lastOrNull() != "move") events += "move"
    }
    override fun onDragEnd() { events += "end"; endT = clock() }
}

class Sim(cfg: EngineConfig = EngineConfig()) {
    val fired = mutableListOf<Pair<Long, GestureType>>()
    val drag = DragRec { t }
    val engine = GestureEngine(cfg, drag) { fired += t to it }
    var t = 1000L
    fun frames(ms: Long, label: String?, score: Float = 0.9f, lm: (Long) -> List<Pt>?) {
        val end = t + ms
        val start = t
        while (t < end) { engine.process(HandFrame(t, label, score, lm(t - start), 4f / 3f)); t += 66 }
    }
    fun names() = fired.map { it.second }
}

class GestureEngineTest {
    @Test
    fun `Open palm ditahan  1x OPENPALM`() {
        val s = Sim(); s.frames(1500, "Open_Palm") { hand(0.5f, 0.8f, true, true, true, true, true) }
        assertTrue("Open palm ditahan -> 1x OPEN_PALM -> ${s.names()}", s.names() == listOf(GestureType.OPEN_PALM))
    }

    @Test
    fun `Swipe kanan  SWIPERIGHT tanpa palm nyusul`() {
        val s = Sim(EngineConfig(airDrag = false))
        s.frames(300, "Open_Palm") { hand(0.3f, 0.8f, true, true, true, true, true) }
        s.frames(330, "Open_Palm") { dt -> hand(0.3f + 0.4f * dt / 330f, 0.8f, true, true, true, true, true) }
        s.frames(1500, "Open_Palm") { hand(0.7f, 0.8f, true, true, true, true, true) }
        assertTrue("Swipe kanan -> SWIPE_RIGHT tanpa palm nyusul -> ${s.names()}", s.names() == listOf(GestureType.SWIPE_RIGHT))
    }

    @Test
    fun `Swipe bawah  SWIPEDOWN`() {
        val s = Sim(EngineConfig(airDrag = false))
        s.frames(300, "Open_Palm") { hand(0.5f, 0.5f, true, true, true, true, true) }
        s.frames(330, "Open_Palm") { dt -> hand(0.5f, 0.5f + 0.35f * dt / 330f, true, true, true, true, true) }
        assertTrue("Swipe bawah -> SWIPE_DOWN -> ${s.names()}", s.names().firstOrNull() == GestureType.SWIPE_DOWN)
    }

    @Test
    fun `3 jari label None  THREEFINGERS`() {
        val s = Sim(); s.frames(1500, "None", 0.8f) { hand(0.5f, 0.8f, false, true, true, true, false) }
        assertTrue("3 jari (label None) -> THREE_FINGERS -> ${s.names()}", s.names() == listOf(GestureType.THREE_FINGERS))
    }

    @Test
    fun `4 jari  FOURFINGERS`() {
        val s = Sim(); s.frames(1500, "None", 0.8f) { hand(0.5f, 0.8f, false, true, true, true, true) }
        assertTrue("4 jari -> FOUR_FINGERS -> ${s.names()}", s.names() == listOf(GestureType.FOUR_FINGERS))
    }

    @Test
    fun `Pinch OK sign  1x PINCH`() {
        val s = Sim(); s.frames(1500, "None", 0.8f) { hand(0.5f, 0.8f, false, true, true, true, true, pinch = true) }
        assertTrue("Pinch (OK sign) -> 1x PINCH -> ${s.names()}", s.names() == listOf(GestureType.PINCH))
    }

    @Test
    fun `Kepalan  CLOSEDFIST bukan pinch`() {
        val s = Sim(); s.frames(1500, "Closed_Fist") { hand(0.5f, 0.8f, false, false, false, false, false) }
        assertTrue("Kepalan -> CLOSED_FIST (bukan pinch) -> ${s.names()}", s.names() == listOf(GestureType.CLOSED_FIST))
    }

    @Test
    fun `Repeat mode jempol ditahan 3s  berulang`() {
        val s = Sim(EngineConfig(repeatWhileHeld = true)); s.frames(3000, "Thumb_Up") { hand(0.5f, 0.8f, true, false, false, false, false) }
        assertTrue("Repeat mode: jempol ditahan 3s -> berulang -> ${s.names()}", s.names().size >= 3 && s.names().all { it == GestureType.THUMB_UP })
    }

    @Test
    fun `Label kedip singkat nggak bikin dobel`() {
        val s = Sim()
        s.frames(1000, "Victory") { hand(0.5f, 0.8f, false, true, true, false, false) }
        s.frames(130, "None", 0.3f) { hand(0.5f, 0.8f, false, true, true, false, false) } // kedip
        s.frames(1000, "Victory") { hand(0.5f, 0.8f, false, true, true, false, false) }
        assertTrue("Label kedip singkat nggak bikin dobel -> ${s.names()}", s.names() == listOf(GestureType.VICTORY))
    }

    @Test
    fun `Tangan pergi lalu balik  kepicu lagi`() {
        val s = Sim()
        s.frames(1000, "Victory") { hand(0.5f, 0.8f, false, true, true, false, false) }
        s.frames(500, null) { null } // tangan pergi
        s.frames(1000, "Victory") { hand(0.5f, 0.8f, false, true, true, false, false) }
        assertTrue("Tangan pergi lalu balik -> kepicu lagi -> ${s.names()}", s.names() == listOf(GestureType.VICTORY, GestureType.VICTORY))
    }

    @Test
    fun `Tangan melambai terus  nggak kepicu pose`() {
        val s = Sim(); s.frames(2000, "Open_Palm") { dt -> hand(0.5f + 0.12f * kotlin.math.sin(dt / 80.0).toFloat(), 0.8f, true, true, true, true, true) }
        assertTrue("Tangan melambai terus -> nggak kepicu pose -> ${s.names()}", s.names().none { it == GestureType.OPEN_PALM })
    }

    @Test
    fun `Tangan sedikit goyang wajar  tetap kepicu`() {
        val s = Sim(); s.frames(1500, "Open_Palm") { dt -> hand(0.5f + 0.03f * kotlin.math.sin(dt / 120.0).toFloat(), 0.8f, true, true, true, true, true) }
        assertTrue("Tangan sedikit goyang (wajar) -> tetap kepicu -> ${s.names()}", s.names() == listOf(GestureType.OPEN_PALM))
    }

    // ------------------------------------------------------------ air drag

    private fun palm(x: Float, y: Float = 0.6f) = hand(x, y, true, true, true, true, true)

    @Test
    fun `Drag pelan ke kanan  layar ngikutin lalu lepas waktu diam`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.3f) }
        s.frames(1000, "Open_Palm") { dt -> palm(0.3f + 0.3f * dt / 1000f) }
        val stopT = s.t
        s.frames(1500, "Open_Palm") { palm(0.6f) }
        assertTrue("events ${s.drag.events}", s.drag.events == listOf("start", "move", "end"))
        assertTrue("sumX ${s.drag.sumX}", s.drag.sumX in 0.24f..0.32f)
        assertTrue("axis lock: sumY ${s.drag.sumY}", s.drag.sumY == 0f)
        assertTrue("lepas setelah diam >=250ms: ${s.drag.endT - stopT}", s.drag.endT - stopT >= 250)
        val afterDrag = s.fired.filter { it.first >= s.drag.startT }
        assertTrue("nggak ada pose kepicu selama/habis drag: $afterDrag", afterDrag.isEmpty())
    }

    @Test
    fun `Kibasan cepat  lepas langsung biar fling`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.3f) }
        s.frames(200, "Open_Palm") { dt -> palm(0.3f + 0.3f * dt / 200f) }
        val stopT = s.t
        s.frames(800, "Open_Palm") { palm(0.6f) }
        assertTrue("events ${s.drag.events}", s.drag.events == listOf("start", "move", "end"))
        assertTrue("lepas cepat: ${s.drag.endT - stopT}ms", s.drag.endT - stopT <= 140)
    }

    @Test
    fun `Drag ke atas  dy negatif`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.5f, 0.8f) }
        s.frames(600, "Open_Palm") { dt -> palm(0.5f, 0.8f - 0.3f * dt / 600f) }
        s.frames(800, "Open_Palm") { palm(0.5f, 0.5f) }
        assertTrue("sumY ${s.drag.sumY}", s.drag.sumY < -0.2f && s.drag.sumX == 0f)
    }

    @Test
    fun `Tangan keluar frame waktu drag  drag selesai`() {
        val s = Sim()
        s.frames(400, "Open_Palm") { palm(0.3f) }
        s.frames(500, "Open_Palm") { dt -> palm(0.3f + 0.3f * dt / 500f) }
        s.frames(300, null) { null }
        assertTrue("events ${s.drag.events}", s.drag.events == listOf("start", "move", "end"))
    }

    @Test
    fun `Tangan diam  nggak ada drag`() {
        val s = Sim()
        s.frames(2000, "None", 0.4f) { palm(0.5f) }
        assertTrue("events ${s.drag.events}", s.drag.events.isEmpty())
    }

    @Test
    fun `Tangan baru masuk frame  nggak langsung drag`() {
        val s = Sim()
        s.frames(200, "Open_Palm") { dt -> palm(0.1f + 0.4f * dt / 200f) }
        assertTrue("events ${s.drag.events}", s.drag.events.isEmpty())
    }

    @Test
    fun `Tanpa kunci arah  diagonal kebaca dua sumbu`() {
        val s = Sim(EngineConfig(dragAxisLock = false))
        s.frames(400, "Open_Palm") { palm(0.3f, 0.7f) }
        s.frames(800, "Open_Palm") { dt -> palm(0.3f + 0.2f * dt / 800f, 0.7f - 0.2f * dt / 800f) }
        s.frames(800, "Open_Palm") { palm(0.5f, 0.5f) }
        assertTrue("sum ${s.drag.sumX},${s.drag.sumY}", s.drag.sumX > 0.12f && s.drag.sumY < -0.12f)
    }

    @Test
    fun `Mode klasik  nggak ada event drag`() {
        val s = Sim(EngineConfig(airDrag = false))
        s.frames(400, "Open_Palm") { palm(0.3f) }
        s.frames(330, "Open_Palm") { dt -> palm(0.3f + 0.4f * dt / 330f) }
        assertTrue("events ${s.drag.events}", s.drag.events.isEmpty())
    }
}
