package id.gesturetab.engine

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro Filter (Casiez dkk., 2012): penghalus sinyal yang adaptif.
 * - Tangan diam → filter kuat, kursor nggak goyang.
 * - Tangan gerak cepat → filter longgar, kursor nggak telat.
 */
class OneEuroFilter(
    private val minCutoff: Float = 1.2f,
    private val beta: Float = 3.0f,
    private val dCutoff: Float = 1.0f,
) {
    private var initialized = false
    private var xPrev = 0f
    private var dxPrev = 0f
    private var tPrev = 0L

    fun reset() {
        initialized = false
    }

    fun filter(x: Float, tMs: Long): Float {
        if (!initialized) {
            initialized = true
            xPrev = x
            dxPrev = 0f
            tPrev = tMs
            return x
        }
        val dt = (tMs - tPrev).coerceAtLeast(1L) / 1000f
        tPrev = tMs
        val dx = (x - xPrev) / dt
        val dxHat = lerp(dxPrev, dx, alpha(dCutoff, dt))
        val cutoff = minCutoff + beta * abs(dxHat)
        val xHat = lerp(xPrev, x, alpha(cutoff, dt))
        xPrev = xHat
        dxPrev = dxHat
        return xHat
    }

    private fun lerp(prev: Float, cur: Float, a: Float) = a * cur + (1f - a) * prev

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}
