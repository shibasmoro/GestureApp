package id.gesturetab.action

import android.os.Build

enum class ActionType(
    val label: String,
    /** Butuh Accessibility Service GestureTab aktif. */
    val needsAccessibility: Boolean = false,
    val minSdk: Int = Build.VERSION_CODES.O,
) {
    NONE("— Tidak ada —"),

    // Navigasi sistem
    BACK("Kembali (Back)", needsAccessibility = true),
    HOME("Ke Home", needsAccessibility = true),
    RECENTS("Recent apps", needsAccessibility = true),
    NOTIFICATIONS("Buka notifikasi", needsAccessibility = true),
    QUICK_SETTINGS("Buka Quick Settings", needsAccessibility = true),

    // Navigasi konten
    SCROLL_DOWN("Scroll ke bawah (konten maju)", needsAccessibility = true),
    SCROLL_UP("Scroll ke atas (konten mundur)", needsAccessibility = true),
    PAGE_NEXT("Halaman berikutnya (swipe kiri)", needsAccessibility = true),
    PAGE_PREV("Halaman sebelumnya (swipe kanan)", needsAccessibility = true),
    TAP_CENTER("Tap tengah layar", needsAccessibility = true),

    // Media
    PLAY_PAUSE("Play / Pause media"),
    NEXT_TRACK("Lagu/video berikutnya"),
    PREV_TRACK("Lagu/video sebelumnya"),
    VOLUME_UP("Volume naik"),
    VOLUME_DOWN("Volume turun"),
    TOGGLE_MUTE("Mute / unmute"),

    // Sistem lain
    SCREENSHOT("Screenshot", needsAccessibility = true, minSdk = Build.VERSION_CODES.P),
    LOCK_SCREEN("Kunci layar", needsAccessibility = true, minSdk = Build.VERSION_CODES.P),
    FLASHLIGHT("Senter on/off"),
    OPEN_APP("Buka aplikasi…", needsAccessibility = true);

    val isSupported: Boolean get() = Build.VERSION.SDK_INT >= minSdk
}
