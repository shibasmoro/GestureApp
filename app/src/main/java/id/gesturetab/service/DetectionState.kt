package id.gesturetab.service

import kotlinx.coroutines.flow.MutableStateFlow

/** State live dari service, dipantau UI (satu proses, jadi cukup singleton). */
object DetectionState {
    val running = MutableStateFlow(false)
    val paused = MutableStateFlow(false)
    val handVisible = MutableStateFlow(false)
    /** Label mentah dari model, buat debug / kalibrasi. */
    val liveLabel = MutableStateFlow("-")
    /** Event gesture terakhir yang terpicu. */
    val lastEvent = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
}
