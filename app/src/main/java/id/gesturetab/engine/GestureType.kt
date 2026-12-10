package id.gesturetab.engine

enum class GestureKind { STATIC, MOTION }

/**
 * Semua gesture yang bisa dideteksi.
 * - STATIC  : pose tangan yang ditahan sebentar (hold).
 * - MOTION  : gerakan (swipe di udara) atau transisi (pinch).
 */
enum class GestureType(
    val label: String,
    val emoji: String,
    val kind: GestureKind,
    /** Nama label dari model MediaPipe (null = dideteksi pakai geometri landmark sendiri). */
    val mediaPipeLabel: String? = null,
) {
    OPEN_PALM("Telapak terbuka", "✋", GestureKind.STATIC, "Open_Palm"),
    CLOSED_FIST("Kepalan tangan", "✊", GestureKind.STATIC, "Closed_Fist"),
    THUMB_UP("Jempol ke atas", "👍", GestureKind.STATIC, "Thumb_Up"),
    THUMB_DOWN("Jempol ke bawah", "👎", GestureKind.STATIC, "Thumb_Down"),
    VICTORY("Peace / dua jari", "✌️", GestureKind.STATIC, "Victory"),
    POINTING_UP("Telunjuk ke atas", "☝️", GestureKind.STATIC, "Pointing_Up"),
    I_LOVE_YOU("I love you", "🤟", GestureKind.STATIC, "ILoveYou"),
    THREE_FINGERS("Tiga jari", "3️⃣", GestureKind.STATIC),
    FOUR_FINGERS("Empat jari", "4️⃣", GestureKind.STATIC),
    PINCH("Pinch / tanda OK", "👌", GestureKind.MOTION),
    SWIPE_LEFT("Swipe ke kiri", "👈", GestureKind.MOTION),
    SWIPE_RIGHT("Swipe ke kanan", "👉", GestureKind.MOTION),
    SWIPE_UP("Swipe ke atas", "👆", GestureKind.MOTION),
    SWIPE_DOWN("Swipe ke bawah", "👇", GestureKind.MOTION);

    companion object {
        fun fromMediaPipeLabel(label: String): GestureType? =
            entries.firstOrNull { it.mediaPipeLabel == label }
    }
}
