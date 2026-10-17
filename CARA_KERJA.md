# CARA KERJA PAKET INI

Paket ini berisi source **Smollming v1.1.0 (versionCode 5)**, aplikasi monitor HP Android yang
**hanya baca** (tidak mengubah setting atau tweak sistem apa pun).

```
Smollming/
├── app/                    source lengkap (Kotlin + Jetpack Compose)
├── tools/test_gpu.sh       tes deteksi GPU pakai folder /sys palsu (tanpa HP)
├── .github/workflows/      build otomatis GitHub Actions
├── PROMPT_BUILD.md         prompt siap tempel untuk opencode / agent build
├── CHANGELOG.md            apa saja yang berubah dari v1.0.3
├── AGENTS.md               aturan untuk AI agent (dibaca otomatis oleh opencode)
└── README.md               deskripsi aplikasi
```

## Cara build (sekali jalan)

1. Buat repo GitHub baru, upload isi folder `Smollming/` (file `.github/` harus ikut).
2. Buka tab **Actions**, workflow **Build APK** jalan otomatis saat push. Atau tekan **Run workflow**.
3. Setelah hijau, unduh artifact **Smollming-apk** (isinya `Smollming.apk`).
4. Kalau merah: buka `PROMPT_BUILD.md`, tempel isinya ke opencode, lalu tempel log error dari Actions.

## Aturan main (WAJIB)

1. **Jangan tambah library baru.** Tetap Kotlin + Compose + AndroidX yang sudah ada.
2. **Build di GitHub Actions**, bukan di HP.
3. **Naikkan `versionCode` setiap rilis** (`app/build.gradle.kts`), kalau tidak HP menolak update.
4. **Jangan ganti tanda tangan** (masih debug key), supaya update dari versi lama tetap bisa.
5. **APK harus tetap kecil (< ~8 MB)** dan ringan: app dipakai sambil main game.
6. **Hanya boleh baca.** Tidak boleh menulis setting sistem atau mengirim data keluar.
7. Semua teks UI ada di DUA file: `res/values/strings.xml` dan `res/values-in/strings.xml`.

## File yang paling sering diubah

| File | Isi |
|---|---|
| `overlay/PanelView.kt` | menggambar panel melayang, 6 gaya (list, bar, grid, ring, spark, mini) |
| `overlay/OverlayManager.kt` | jendela overlay, geser, tap, sembunyi/tampil |
| `overlay/OverlayText.kt` | isi baris panel (`panelRows`), teks thread |
| `ui/FloatingScreen.kt` | tab Melayang + pratinjau + pilihan gaya |
| `ui/RecordsScreen.kt` | tab FPS (daftar kartu + detail) |
| `ui/Widgets.kt` | Segmented, StatTile, FpsRing, MiniLine, ScrubChart |
| `data/Sampler.kt` | pembacaan CPU/GPU/FPS/baterai |
| `assets/sh/gpu.sh`, `assets/sh/base.sh` | deteksi dan pembacaan GPU |
| `core/Prefs.kt` | semua pengaturan tersimpan |
