package id.gesturetab.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.gesturetab.action.ActionType
import id.gesturetab.action.GestureActionService
import id.gesturetab.engine.GestureKind
import id.gesturetab.engine.GestureType
import id.gesturetab.service.DetectionState
import id.gesturetab.service.GestureDetectionService
import id.gesturetab.settings.GestureSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { MainScreen() }
            }
        }
    }
}

// ============================================================================
// Screen utama
// ============================================================================

@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val settings = remember { GestureSettings(context) }

    // ---- status izin, di-refresh tiap balik ke app ----
    var cameraGranted by remember { mutableStateOf(false) }
    var notifGranted by remember { mutableStateOf(false) }
    var accessibilityOn by remember { mutableStateOf(false) }
    var batteryUnrestricted by remember { mutableStateOf(false) }

    fun refresh() {
        cameraGranted = context.hasPermission(Manifest.permission.CAMERA)
        notifGranted = Build.VERSION.SDK_INT < 33 || context.hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        accessibilityOn = GestureActionService.isEnabled(context)
        batteryUnrestricted = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh() }

    val running by DetectionState.running.collectAsStateWithLifecycle()
    val paused by DetectionState.paused.collectAsStateWithLifecycle()
    val handVisible by DetectionState.handVisible.collectAsStateWithLifecycle()
    val liveLabel by DetectionState.liveLabel.collectAsStateWithLifecycle()
    val lastEvent by DetectionState.lastEvent.collectAsStateWithLifecycle()
    val error by DetectionState.error.collectAsStateWithLifecycle()

    // ---- mapping gesture → aksi ----
    val mapping = remember {
        mutableStateMapOf<GestureType, ActionType>().apply {
            GestureType.entries.forEach { put(it, settings.getAction(it)) }
        }
    }
    val appLabels = remember {
        mutableStateMapOf<GestureType, String>().apply {
            GestureType.entries.forEach { g -> settings.getAppLabel(g)?.let { put(g, it) } }
        }
    }
    var pickAppFor by remember { mutableStateOf<GestureType?>(null) }
    var airDrag by remember { mutableStateOf(settings.airDrag) }
    var twoFingerScroll by remember { mutableStateOf(settings.twoFingerScroll) }
    var pointerMode by remember { mutableStateOf(settings.pointerMode) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                Text("GestureTab", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Kontrol tablet pakai gesture tangan, jalan di background.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ------------------------------------------------------------ Izin
        item {
            SectionCard("1. Izin & setup") {
                SetupRow(
                    "Kamera", "Wajib, buat lihat tangan kamu", cameraGranted, "Izinkan"
                ) {
                    val perms = buildList {
                        add(Manifest.permission.CAMERA)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    permissionLauncher.launch(perms.toTypedArray())
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    SetupRow("Notifikasi", "Buat tombol Jeda/Stop di notifikasi", notifGranted, "Izinkan") {
                        permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    }
                }
                SetupRow(
                    "Accessibility",
                    "Wajib buat aksi back/home/scroll/screenshot/buka app",
                    accessibilityOn, "Buka setelan"
                ) {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                SetupRow(
                    "Tanpa batasan baterai",
                    "Biar service nggak dibunuh sistem",
                    batteryUnrestricted, "Atur"
                ) { context.requestIgnoreBatteryOptimization() }
            }
        }

        // ------------------------------------------------------------ Kontrol
        item {
            SectionCard("2. Deteksi") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(
                        when {
                            !running -> Color.Gray
                            paused -> Color(0xFFFFA000)
                            handVisible -> Color(0xFF2E7D32)
                            else -> Color(0xFF1565C0)
                        }
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when {
                            !running -> "Mati"
                            paused -> "Dijeda"
                            handVisible -> "Aktif · tangan kelihatan"
                            else -> "Aktif · nunggu tangan"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (running) {
                    Text("Label model: $liveLabel", style = MaterialTheme.typography.bodySmall)
                }
                lastEvent?.let { Text("Terakhir: $it", style = MaterialTheme.typography.bodyMedium) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Spacer(Modifier.size(8.dp))
                if (!running) {
                    Button(
                        enabled = cameraGranted,
                        onClick = {
                            DetectionState.error.value = null
                            ContextCompat.startForegroundService(
                                context,
                                Intent(context, GestureDetectionService::class.java)
                                    .setAction(GestureDetectionService.ACTION_START)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (cameraGranted) "Mulai deteksi" else "Izinkan kamera dulu") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = {
                                context.startService(
                                    Intent(context, GestureDetectionService::class.java)
                                        .setAction(GestureDetectionService.ACTION_TOGGLE_PAUSE)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (paused) "Lanjut" else "Jeda") }
                        Button(
                            onClick = { context.stopService(Intent(context, GestureDetectionService::class.java)) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f)
                        ) { Text("Stop") }
                    }
                }
            }
        }

        // ------------------------------------------------------------ Gerakan
        item {
            SectionCard("3. Gerakan (layar ngikutin tangan)") {
                if (!accessibilityOn) {
                    Text("Butuh Accessibility aktif", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                SwitchRow("✌️ Scroll 2 jari: gerak ke atas, kanan = scroll atas, kiri = scroll bawah", twoFingerScroll) {
                    twoFingerScroll = it; settings.twoFingerScroll = it
                }
                if (twoFingerScroll) {
                    Text(
                        "Angkat 2 jari (peace), terus gerakin ke atas kayak swipe. Tangan turun buat ngulang " +
                            "nggak dihitung, jadi bisa swipe-swipe-swipe. Kibas cepat = konten meluncur.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    var swap by remember { mutableStateOf(settings.swapHands) }
                    SwitchRow("Tukar kanan/kiri (kalau arahnya kebalik)", swap) {
                        swap = it; settings.swapHands = it
                    }
                }
                SwitchRow("🖐️ Telapak geser kiri/kanan = swipe halaman beneran", airDrag) {
                    airDrag = it; settings.airDrag = it
                }
                if (!airDrag) {
                    Text(
                        "Mode klasik: satu kibasan telapak = satu aksi (atur di bagian Gesture → Aksi).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (twoFingerScroll || airDrag) {
                    var gain by remember { mutableFloatStateOf(settings.dragGain) }
                    LabeledSlider(
                        "Jarak geser: ${"%.1f".format(gain)}x (gede = tangan gerak dikit, layar geser jauh)",
                        gain, 0.5f..4f, 6
                    ) {
                        gain = (it * 2).roundToInt() / 2f
                        settings.dragGain = gain
                    }
                    var invert by remember { mutableStateOf(settings.dragInvert) }
                    SwitchRow("Balik arah geser", invert) {
                        invert = it; settings.dragInvert = it
                    }
                }
            }
        }

        // ------------------------------------------------------------ Pointer
        item {
            SectionCard("4. Pointer telunjuk") {
                SwitchRow("☝️ Telunjuk jadi kursor, jempol ketemu jari tengah = klik", pointerMode) {
                    pointerMode = it; settings.pointerMode = it
                }
                if (pointerMode) {
                    Text(
                        "Cara pakai: angkat telunjuk aja (jari lain dilipat), kursor bulat muncul dan ngikutin " +
                            "ujung telunjuk. Buat klik, telunjuk tetap nunjuk, terus temuin ujung jempol " +
                            "sama ujung jari tengah, lalu pisahin lagi. Kursor berubah hijau = klik.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Tips akurat: tangan agak jauh dari kamera (±50 cm), cahaya terang dari depan, " +
                            "dan diamin kursor sebentar sebelum klik.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    var area by remember { mutableFloatStateOf(settings.pointerArea) }
                    LabeledSlider(
                        "Area gerak telunjuk: ${(area * 100).roundToInt()}% (kecil = gerak dikit, kursor jauh)",
                        area, 0.4f..1f, 5
                    ) {
                        area = (it * 10).roundToInt() / 10f
                        settings.pointerArea = area
                    }
                }
            }
        }

        // ------------------------------------------------------------ Mapping
        item {
            SectionCard("5. Gesture → Aksi") {
                Text(
                    "Pose ditahan ±setengah detik. Gesture yang lagi dipakai buat gerakan/pointer " +
                        "(✌️, ☝️, swipe telapak) disembunyiin dari sini.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                GestureKind.entries.forEach { kind ->
                    Spacer(Modifier.size(8.dp))
                    Text(
                        if (kind == GestureKind.STATIC) "Pose tangan" else "Gerakan",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    GestureType.entries.filter { g ->
                        g.kind == kind &&
                            !(airDrag && g.name.startsWith("SWIPE_")) &&
                            !(twoFingerScroll && g == GestureType.VICTORY) &&
                            !(pointerMode && g == GestureType.POINTING_UP)
                    }.forEach { g ->
                        val action = mapping[g] ?: ActionType.NONE
                        MappingRow(
                            gesture = g,
                            action = action,
                            appLabel = appLabels[g],
                            warnAccessibility = action.needsAccessibility && !accessibilityOn,
                            onSelect = { a ->
                                mapping[g] = a
                                settings.setAction(g, a)
                                if (a == ActionType.OPEN_APP) pickAppFor = g
                            },
                            onPickApp = { pickAppFor = g }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }

        // ------------------------------------------------------------ Sensitivitas
        item {
            SectionCard("6. Sensitivitas & feedback") {
                var hold by remember { mutableIntStateOf(settings.holdMs) }
                LabeledSlider("Lama tahan pose: ${hold} ms", hold.toFloat(), 250f..1500f, 24) {
                    hold = (it / 50).roundToInt() * 50
                    settings.holdMs = hold
                }
                var cooldown by remember { mutableIntStateOf(settings.cooldownMs) }
                LabeledSlider("Jeda antar gesture: ${cooldown} ms", cooldown.toFloat(), 300f..2000f, 16) {
                    cooldown = (it / 100).roundToInt() * 100
                    settings.cooldownMs = cooldown
                }
                var swipe by remember { mutableFloatStateOf(settings.swipeDistance) }
                if (!airDrag) LabeledSlider(
                    "Jarak swipe: ${(swipe * 100).roundToInt()}% lebar frame (kecil = lebih sensitif)",
                    swipe, 0.10f..0.45f, 6
                ) {
                    swipe = (it * 20).roundToInt() / 20f
                    settings.swipeDistance = swipe
                }
                var fps by remember { mutableIntStateOf(settings.fps) }
                LabeledSlider("FPS (Frames Per Second) proses: $fps (kecil = hemat baterai)", fps.toFloat(), 5f..30f, 4) {
                    fps = (it / 5).roundToInt() * 5
                    settings.fps = fps
                }
                var repeat by remember { mutableStateOf(settings.repeatWhileHeld) }
                SwitchRow("Ulangi aksi kalau pose terus ditahan (enak buat volume)", repeat) {
                    repeat = it; settings.repeatWhileHeld = it
                }
                var toast by remember { mutableStateOf(settings.showToast) }
                SwitchRow("Tampilkan toast tiap gesture", toast) { toast = it; settings.showToast = it }
                var vib by remember { mutableStateOf(settings.vibrate) }
                SwitchRow("Getar tiap gesture", vib) { vib = it; settings.vibrate = it }
            }
        }
    }

    pickAppFor?.let { g ->
        AppPickerDialog(
            onDismiss = { pickAppFor = null },
            onPicked = { app ->
                settings.setAppPackage(g, app.packageName, app.label)
                appLabels[g] = app.label
                pickAppFor = null
            }
        )
    }
}

// ============================================================================
// Komponen kecil
// ============================================================================

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.size(4.dp))
            content()
        }
    }
}

@Composable
private fun SetupRow(title: String, subtitle: String, ok: Boolean, button: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✅" else "⚠️")
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!ok) TextButton(onClick = onClick) { Text(button) }
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(14.dp).background(color, CircleShape))
}

@Composable
private fun MappingRow(
    gesture: GestureType,
    action: ActionType,
    appLabel: String?,
    warnAccessibility: Boolean,
    onSelect: (ActionType) -> Unit,
    onPickApp: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(gesture.emoji, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(gesture.label, style = MaterialTheme.typography.bodyLarge)
            if (action == ActionType.OPEN_APP) {
                Text(
                    appLabel ?: "Tap buat pilih aplikasi",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onPickApp)
                )
            }
            if (warnAccessibility) {
                Text("Butuh Accessibility aktif", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
        }
        Box {
            OutlinedButton(onClick = { expanded = true }) { Text(action.label, maxLines = 1) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                ActionType.entries.filter { it.isSupported }.forEach { a ->
                    DropdownMenuItem(
                        text = { Text(a.label) },
                        onClick = {
                            expanded = false
                            onSelect(a)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private data class AppEntry(val label: String, val packageName: String)

@Composable
private fun AppPickerDialog(onDismiss: () -> Unit, onPicked: (AppEntry) -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { context.loadLaunchableApps() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
        title = { Text("Pilih aplikasi") },
        text = {
            val list = apps
            if (list == null) {
                Text("Memuat daftar aplikasi…")
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it.packageName }) { app ->
                        Text(
                            app.label,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPicked(app) }
                                .padding(vertical = 12.dp)
                        )
                    }
                }
            }
        }
    )
}

// ============================================================================
// Helper
// ============================================================================

private fun Context.hasPermission(p: String) =
    ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

@SuppressLint("BatteryLife")
private fun Context.requestIgnoreBatteryOptimization() {
    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
    runCatching { startActivity(intent) }.onFailure {
        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
}

private fun Context.loadLaunchableApps(): List<AppEntry> {
    val pm = packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .filter { it.packageName != packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}
