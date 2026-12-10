# GestureTab 🖐️

Aplikasi Android yang jalan di background buat deteksi gesture tangan lewat kamera depan tablet, terus ngejalanin aksi yang bisa lu atur sendiri (gesture X → aksi Y).

- **Bahasa:** Kotlin, UI pakai Jetpack Compose
- **Deteksi tangan:** Google MediaPipe Gesture Recognizer (jalan offline di device)
- **Kamera:** CameraX, cuma analisis frame tanpa preview
- **Background:** Foreground Service tipe `camera`
- **Eksekutor aksi:** Accessibility Service

---

## 1. Cara build

1. Install **Android Studio** (versi terbaru aman).
2. `File → Open` → pilih folder `GestureTab`.
3. Tunggu Gradle sync selesai. Waktu build pertama, Gradle otomatis download model `gesture_recognizer.task` (±8 MB) ke `app/src/main/assets/`.
   - Kalau download gagal (misal kena proxy kantor), download manual dari
     `https://storage.googleapis.com/mediapipe-models/gesture_recognizer/gesture_recognizer/float16/1/gesture_recognizer.task`
     terus taruh di `app/src/main/assets/gesture_recognizer.task`.
4. Colok tablet (USB debugging nyala) → klik ▶ **Run**.
   Atau bikin APK: `Build → Build App Bundle(s) / APK(s) → Build APK(s)`, hasilnya ada di `app/build/outputs/apk/debug/app-debug.apk`.

Kalau Android Studio nawarin upgrade versi AGP (Android Gradle Plugin) atau Kotlin, boleh di-accept.

Jalanin unit test engine: `./gradlew test`

---

## 2. Setup di tablet (sekali aja)

Buka app GestureTab, ikutin bagian **"1. Izin & setup"**:

| Izin | Kenapa perlu |
|---|---|
| Kamera | Buat lihat tangan lu |
| Notifikasi (Android 13+) | Tombol Jeda/Stop di notifikasi |
| Accessibility | Buat aksi back, home, scroll, swipe halaman, screenshot, kunci layar, buka app |
| Tanpa batasan baterai | Biar service nggak dibunuh sistem |

### ⚠️ Accessibility di Android 13+ ke-grey-out / nggak bisa diaktifin?
Ini proteksi "Restricted settings" buat app yang di-install di luar Play Store. Caranya:
1. `Settings → Apps → GestureTab`
2. Tap menu titik tiga (⋮) di pojok kanan atas → **Allow restricted settings / Izinkan setelan terbatas**
3. Balik ke Accessibility → aktifkan **GestureTab – Eksekutor Aksi**

### Tablet Samsung / Xiaomi / Oppo / Vivo
Vendor ini suka agresif bunuh app background. Tambahan setting:
- **Samsung:** `Settings → Battery → Background usage limits` → keluarkan GestureTab dari "Sleeping apps", masukin ke "Never sleeping apps".
- **Xiaomi (MIUI/HyperOS):** `App info → Autostart` ON, `Battery saver` → **No restrictions**.
- Cek juga https://dontkillmyapp.com buat merk tablet lu.

---

## 3. Cara pakai

1. Tekan **Mulai deteksi**. Notifikasi "GestureTab aktif" bakal muncul, plus indikator kamera (titik hijau) di status bar. Itu normal.
2. Tutup app-nya, deteksi tetap jalan di background.
3. Hadapkan tangan ke kamera depan, jarak ±30–100 cm.
4. Kalau mau ngetes atau kalibrasi, buka app-nya: ada status live "Label model" dan "Terakhir" (gesture terakhir yang kedeteksi).

### Gesture yang didukung

| Gesture | Cara | Default aksi |
|---|---|---|
| ✋ Telapak terbuka | Tahan ±0,5 detik | – (dikosongin karena dipakai buat drag) |
| ✊ Kepalan | Tahan | Play / Pause |
| 👍 Jempol atas | Tahan | Volume naik |
| 👎 Jempol bawah | Tahan | Volume turun |
| ✌️ Peace | Gerak ke atas | **Scroll** (lihat di bawah). Jadi pose statis kalau scroll 2 jari dimatiin |
| ☝️ Telunjuk | Angkat telunjuk | **Kursor/pointer** (lihat di bawah). Jadi pose statis kalau pointer dimatiin |
| 🤟 I love you | Tahan | Screenshot |
| 3️⃣ Tiga jari | Tahan (telunjuk + tengah + manis) | – |
| 4️⃣ Empat jari | Tahan (jempol dilipat) | – |
| 👌 Pinch / tanda OK | Ujung jempol nempel ujung telunjuk, 3 jari lain lurus | Back |
| 🖐️ Telapak geser kiri/kanan | Gerakin telapak ke samping | Layar ikut geser kiri/kanan real-time (ganti halaman) |
| 👈👉👆👇 Swipe klasik | Kibas cepat (kalau geser telapak dimatiin) | Halaman berikut/sebelumnya, scroll |

Arah gerak udah di-mirror kayak cermin: tangan lu gerak ke kanan = "jari" di layar geser ke kanan.

### ✌️ Swipe 2 jari atas/bawah
- Angkat **telunjuk + jari tengah**, terus swipe **ke atas atau ke bawah**, persis kayak swipe di layar HP. Tangan kanan atau kiri sama aja.
- Jari virtual ngikutin arah tangan: tangan naik = konten naik (lihat yang di bawah), tangan turun = konten turun.
- **Tangan balik ke posisi awal nggak dihitung** (kayak ngangkat jari dari layar), jadi bisa swipe berulang ke arah yang sama.
- **Mau ganti arah?** Diamin tangan ±0,4 detik, baru swipe ke arah sebaliknya. (Sengaja agak lama biar tangan yang diturunin/ditahan bentar abis swipe nggak kebaca swipe kebalikannya.)
- **Anti kebalik:** swipe baru mulai kalau tangan gerak searah beberapa frame berturut-turut (titik tangan yang "loncat" 1 frame diabaikan), dan ancang-ancang kecil sebelum swipe nggak ngeblok arah yang dimaksud.
- Gerak pelan = scroll pelan ngikutin; kibas cepat = konten meluncur (fling) dengan momentum sesuai kecepatan tangan.
- Kalau kamera nge-blur waktu tangan gerak cepat, pose ✌️ tetap "diingat" ±0,35 detik biar scroll-nya nggak putus.
- **Kenapa mulus:** (1) yang dilacak ujung telunjuk, bagian yang paling banyak gerak waktu swipe; (2) posisinya dihaluskan *One Euro Filter* biar getaran tangan nggak kebawa; (3) jari virtual "ngejar" posisi tangan pakai gerak pegas tiap 24 ms, jadi nggak patah-patah walau kamera cuma 30 fps; (4) kamera diproses 30 fps waktu ada tangan, turun ke 8 fps waktu nggak ada tangan biar hemat baterai.

### 🖐️ Telapak geser kiri/kanan
Layar ngikutin tangan kayak ada jari nempel: gerak pelan = geser pelan, kibas lalu berhenti = fling, tangan diam ±0,25 detik atau keluar frame = jari diangkat, mentok tepi = diangkat lalu ditaruh lagi di tengah.

### ☝️ Pointer telunjuk
- Angkat **telunjuk aja** (jari lain dilipat). Kursor bulat muncul dan ngikutin ujung telunjuk.
- **Klik:** telunjuk tetap nunjuk, **temuin ujung jempol sama ujung jari tengah**, lalu pisahin. Kursor kedip hijau = klik.
- Biar akurat: kursor dihaluskan pakai *One Euro Filter* (anti goyang tapi tetap responsif), dan posisi klik diambil dari ~0,12 detik sebelum jari ketemu, jadi gerakan jari nggak bikin klik meleset.
- **Area gerak telunjuk**: kecilin kalau capek harus gerak lebar, gedein kalau kursor terlalu sensitif.
- Batas klik udah dikalibrasi ke tangan lu: angka "jempol-tengah" di status app **di bawah 0.11 = nempel**, **di atas 0.14 = lepas**.

### Aksi yang bisa dipilih
Back, Home, Recent apps, Buka notifikasi, Quick Settings, Scroll atas/bawah, Halaman berikut/sebelumnya, Tap tengah layar, Play/Pause, Next/Prev track, Volume naik/turun, Mute, Screenshot (Android 9+), Kunci layar (Android 9+), Senter, **Buka aplikasi apa aja**.

---

## 4. Tuning sensitivitas

| Setting | Efek |
|---|---|
| Lama tahan pose | Makin lama, makin jarang salah kepicu, tapi kerasa lebih lambat |
| Jeda antar gesture | Cooldown biar nggak dobel |
| Jarak swipe | Makin kecil, makin sensitif (tapi gampang kepicu nggak sengaja) |
| FPS (Frames Per Second) waktu ada tangan | Default 30 biar mulus; tanpa tangan otomatis turun ke 8 fps |
| Ulangi aksi kalau ditahan | Enak buat volume: tahan 👍 → volume naik terus |

---

## 5. Batasan yang perlu lu tau

- **Nggak bisa auto-start pas tablet dinyalain.** Android 14+ ngelarang service kamera di-start dari background (termasuk setelah boot). Jadi tiap restart tablet, buka app lalu tekan Mulai.
- **Kamera mati otomatis waktu layar mati** (biar hemat baterai), terus nyala lagi pas layar nyala.
- **Kalau app lain lagi pakai kamera** (video call, app kamera), GestureTab bakal kehilangan akses kamera sementara.
- **Baterai:** kamera + ML (Machine Learning) jalan terus itu lumayan makan baterai. Paling enak dipakai pas tablet lagi dicas atau buat sesi tertentu (baca resep, nonton, presentasi).
- **Cahaya:** di ruangan gelap atau backlight (jendela di belakang lu), deteksinya jauh lebih jelek.
- Deteksi 3 jari, 4 jari, dan pinch pakai heuristik geometri landmark (bukan model), jadi kalau posisi tangan miring banget bisa meleset.

---

## 6. Struktur kode

```
app/src/main/java/id/gesturetab/
├── engine/
│   ├── GestureType.kt          # daftar gesture
│   ├── GestureEngine.kt        # state machine: landmark → gesture/drag/pointer (pure Kotlin, ada unit test)
│   └── OneEuroFilter.kt        # penghalus posisi kursor
├── service/
│   ├── GestureDetectionService.kt  # foreground service: CameraX + MediaPipe + notifikasi
│   └── DetectionState.kt       # state live buat UI (StateFlow)
├── action/
│   ├── ActionType.kt           # daftar aksi
│   ├── ActionExecutor.kt       # eksekusi aksi (media, volume, senter, dll)
│   ├── AirDragController.kt    # "jari virtual" buat scroll/swipe beneran (stroke bersambung)
│   ├── PointerOverlay.kt       # kursor bulat di atas semua app
│   └── GestureActionService.kt # Accessibility Service: back/home/scroll/buka app
├── settings/
│   └── GestureSettings.kt      # mapping & setelan (SharedPreferences)
└── ui/
    └── MainActivity.kt         # UI Compose: izin, start/stop, mapping, slider
```

### Alur data
```
Kamera depan (CameraX, 640x480, ~15 fps)
   → rotate + mirror bitmap
   → MediaPipe GestureRecognizer (LIVE_STREAM, async)
   → HandFrame (label + 21 landmark)
   → GestureEngine (prioritas: Drag jalan → Pointer → Mulai drag → Swipe klasik → Pinch → Pose statis)
   ├─ pointer show/move/click → PointerOverlay + tap (dispatchGesture)
   ├─ drag start/move/end → AirDragController → dispatchGesture (continueStroke)
   └─ GestureType → GestureSettings.getAction() → ActionExecutor / GestureActionService
```

### Nambah gesture baru
1. Tambah entry di `GestureType`.
2. Tambah logika deteksinya di `GestureEngine` (misal di `classifyStatic()` buat pose, atau bikin detektor baru di `process()`).
3. Bikin unit test-nya di `GestureEngineTest`.

### Nambah aksi baru
1. Tambah entry di `ActionType`.
2. Implementasiin di `ActionExecutor.execute()`.

---

## 7. Troubleshooting

| Masalah | Solusi |
|---|---|
| "Model gesture gagal di-load" | File `gesture_recognizer.task` belum ada di `assets/`, download manual (lihat bagian 1) |
| Gesture kedeteksi tapi aksi nggak jalan | Cek Accessibility aktif (✅ di app). Kalau toast-nya bilang "Aktifkan Accessibility", berarti belum aktif |
| Service mati sendiri setelah beberapa menit | Matikan optimasi baterai + setting vendor (bagian 2) |
| "Gagal mulai service kamera" | Buka app dulu, baru tekan Mulai (Android 14+ wajib dari foreground) |
| Swipe sering kepicu nggak sengaja | Naikin "Jarak swipe" (mode klasik) |
| Swipe beneran kerasa kebanyakan/kurang jauh | Atur slider "Jarak geser" |
| Arah scroll kebalik | Nyalain "Balik arah geser" |
| Swipe balik ke arah sebaliknya nggak kebaca | Diamin tangan ±0,4 detik dulu sebelum ganti arah |
| Swipe kadang kebaca kebalik | Liat status "Terakhir" di app buat tau arah yang kebaca, mulai swipe dengan gerakan yang tegas |
| Klik pointer nggak kepicu | Cek angka "jempol-tengah" di status app, rapetin ujung jempol ke ujung jari tengah |
| Kursor/scroll goyang atau patah-patah | Tambah cahaya dari depan (di ruangan redup kamera otomatis turun FPS), pastiin FPS 30 |
| Pose telat kepicu | Turunin "Lama tahan pose" |
