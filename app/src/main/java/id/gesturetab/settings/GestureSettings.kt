package id.gesturetab.settings

import android.content.Context
import android.content.SharedPreferences
import id.gesturetab.action.ActionType
import id.gesturetab.engine.EngineConfig
import id.gesturetab.engine.GestureType

/** Penyimpanan mapping gesture → aksi + setelan sensitivitas (SharedPreferences). */
class GestureSettings(context: Context) {

    val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("gesture_settings", Context.MODE_PRIVATE)

    fun getAction(g: GestureType): ActionType =
        prefs.getString(KEY_ACTION + g.name, null)
            ?.let { name -> ActionType.entries.firstOrNull { it.name == name } }
            ?: DEFAULT_ACTIONS[g]
            ?: ActionType.NONE

    fun setAction(g: GestureType, action: ActionType) {
        prefs.edit().putString(KEY_ACTION + g.name, action.name).apply()
    }

    fun getAppPackage(g: GestureType): String? = prefs.getString(KEY_APP + g.name, null)

    fun setAppPackage(g: GestureType, pkg: String?, appLabel: String?) {
        prefs.edit()
            .putString(KEY_APP + g.name, pkg)
            .putString(KEY_APP_LABEL + g.name, appLabel)
            .apply()
    }

    fun getAppLabel(g: GestureType): String? = prefs.getString(KEY_APP_LABEL + g.name, null)

    var holdMs: Int
        get() = prefs.getInt("hold_ms", 500)
        set(v) = prefs.edit().putInt("hold_ms", v).apply()

    var cooldownMs: Int
        get() = prefs.getInt("cooldown_ms", 900)
        set(v) = prefs.edit().putInt("cooldown_ms", v).apply()

    /** 0.10 (sensitif banget) .. 0.45 (harus swipe lebar). */
    var swipeDistance: Float
        get() = prefs.getFloat("swipe_distance", 0.25f)
        set(v) = prefs.edit().putFloat("swipe_distance", v).apply()

    var repeatWhileHeld: Boolean
        get() = prefs.getBoolean("repeat_held", false)
        set(v) = prefs.edit().putBoolean("repeat_held", v).apply()

    var showToast: Boolean
        get() = prefs.getBoolean("show_toast", true)
        set(v) = prefs.edit().putBoolean("show_toast", v).apply()

    var vibrate: Boolean
        get() = prefs.getBoolean("vibrate", false)
        set(v) = prefs.edit().putBoolean("vibrate", v).apply()

    /** FPS pemrosesan kamera waktu ada tangan. Tanpa tangan otomatis turun ke 8 fps. */
    var fps: Int
        get() = prefs.getInt("fps_active", 30)
        set(v) = prefs.edit().putInt("fps_active", v).apply()

    /** Telapak geser kiri/kanan: layar ngikutin tangan real-time. */
    var airDrag: Boolean
        get() = prefs.getBoolean("air_drag", true)
        set(v) = prefs.edit().putBoolean("air_drag", v).apply()

    /** Pengali jarak: 1.5 = tangan gerak 1/3 frame → layar geser 1/2 layar. */
    var dragGain: Float
        get() = prefs.getFloat("drag_gain", 1.5f)
        set(v) = prefs.edit().putFloat("drag_gain", v).apply()

    var dragInvert: Boolean
        get() = prefs.getBoolean("drag_invert", false)
        set(v) = prefs.edit().putBoolean("drag_invert", v).apply()

    /** ✌️ 2 jari gerak atas/bawah = scroll, layar ngikutin jari. */
    var twoFingerScroll: Boolean
        get() = prefs.getBoolean("two_finger_scroll", true)
        set(v) = prefs.edit().putBoolean("two_finger_scroll", v).apply()

    /** ☝️ telunjuk = kursor, jempol ketemu jari tengah = klik. */
    var pointerMode: Boolean
        get() = prefs.getBoolean("pointer_mode", true)
        set(v) = prefs.edit().putBoolean("pointer_mode", v).apply()

    /** 0.4 (gerak dikit, kursor jauh) .. 1.0 (harus gerak lebar). */
    var pointerArea: Float
        get() = prefs.getFloat("pointer_area", 0.7f)
        set(v) = prefs.edit().putFloat("pointer_area", v).apply()

    fun engineConfig() = EngineConfig(
        holdMs = holdMs.toLong(),
        cooldownMs = cooldownMs.toLong(),
        swipeDistance = swipeDistance,
        repeatWhileHeld = repeatWhileHeld,
        airDrag = airDrag,
        twoFingerScroll = twoFingerScroll,
        pointerMode = pointerMode,
        pointerArea = pointerArea,
    )

    companion object {
        private const val KEY_ACTION = "action_"
        private const val KEY_APP = "app_"
        private const val KEY_APP_LABEL = "app_label_"

        /** Mapping default, bisa diubah dari UI. */
        val DEFAULT_ACTIONS: Map<GestureType, ActionType> = mapOf(
            // Telapak terbuka sengaja dikosongin: dipakai buat drag di mode swipe beneran
            GestureType.CLOSED_FIST to ActionType.PLAY_PAUSE,
            GestureType.THUMB_UP to ActionType.VOLUME_UP,
            GestureType.THUMB_DOWN to ActionType.VOLUME_DOWN,
            // ✌️ & ☝️ dipakai buat scroll & pointer, screenshot pindah ke 🤟
            GestureType.I_LOVE_YOU to ActionType.SCREENSHOT,
            GestureType.PINCH to ActionType.BACK,
            GestureType.SWIPE_LEFT to ActionType.PAGE_NEXT,
            GestureType.SWIPE_RIGHT to ActionType.PAGE_PREV,
            GestureType.SWIPE_UP to ActionType.SCROLL_DOWN,
            GestureType.SWIPE_DOWN to ActionType.SCROLL_UP,
        )
    }
}
