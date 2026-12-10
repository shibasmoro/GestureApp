package id.gesturetab.action

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Kursor bulat di atas semua app, digambar lewat window TYPE_ACCESSIBILITY_OVERLAY
 * (nggak butuh izin "tampil di atas app lain"). Window-nya nggak bisa disentuh,
 * jadi tap palsu di posisi kursor tembus ke app di bawahnya.
 *
 * Panggil dari main thread.
 */
class PointerOverlay {

    private var wm: WindowManager? = null
    private var view: CursorView? = null
    private var params: WindowManager.LayoutParams? = null
    private var sizePx = 0
    private var screenW = 0
    private var screenH = 0

    /** Posisi kursor terakhir dalam piksel layar. */
    var x = 0f
        private set
    var y = 0f
        private set

    val isShowing: Boolean get() = view != null

    fun show(svc: GestureActionService): Boolean {
        if (view != null) return true
        val (w, h) = svc.screenSize()
        screenW = w
        screenH = h
        sizePx = (36 * svc.resources.displayMetrics.density).toInt()
        val manager = svc.getSystemService(WindowManager::class.java) ?: return false
        val lp = WindowManager.LayoutParams(
            sizePx, sizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val v = CursorView(svc)
        return try {
            manager.addView(v, lp)
            wm = manager
            view = v
            params = lp
            moveToFraction(0.5f, 0.5f)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Gagal nampilin kursor", e)
            false
        }
    }

    /** fx/fy = posisi 0..1 di layar. */
    fun moveToFraction(fx: Float, fy: Float) {
        x = fx * screenW
        y = fy * screenH
        val v = view ?: return
        val lp = params ?: return
        lp.x = (x - sizePx / 2f).toInt()
        lp.y = (y - sizePx / 2f).toInt()
        runCatching { wm?.updateViewLayout(v, lp) }
    }

    fun pixelOf(fx: Float, fy: Float): Pair<Float, Float> = fx * screenW to fy * screenH

    fun flashClick() {
        view?.flash()
    }

    fun hide() {
        val v = view ?: return
        runCatching { wm?.removeViewImmediate(v) }
        view = null
        params = null
        wm = null
    }

    private class CursorView(context: Context) : View(context) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = 3f * resources.displayMetrics.density
        }
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(140, 0, 0, 0)
            strokeWidth = 6f * resources.displayMetrics.density
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(90, 64, 160, 255)
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private var flashing = false

        fun flash() {
            flashing = true
            fill.color = Color.argb(200, 64, 220, 120)
            invalidate()
            postDelayed({
                flashing = false
                fill.color = Color.argb(90, 64, 160, 255)
                invalidate()
            }, 180)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = width / 2f - shadow.strokeWidth
            canvas.drawCircle(cx, cy, r, fill)
            canvas.drawCircle(cx, cy, r, shadow)
            canvas.drawCircle(cx, cy, r, ring)
            canvas.drawCircle(cx, cy, 2.5f * resources.displayMetrics.density, dot)
        }
    }

    companion object {
        private const val TAG = "PointerOverlay"
    }
}
