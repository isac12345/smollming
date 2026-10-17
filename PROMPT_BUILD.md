# Prompt untuk opencode (tempel semuanya)

```
Kamu mengerjakan proyek Android "Smollming" v1.1.0 (Kotlin + Jetpack Compose) di repo ini.
Baca AGENTS.md dulu, semua aturannya wajib.

TUGAS: buat build GitHub Actions hijau dengan perubahan sekecil mungkin.

Catatan penting: kode versi ini TIDAK pernah dikompilasi sebelum dikirim (penulisnya tidak punya
Android SDK). Kalau ada error compile, itu hal wajar. Cara kerjamu:
1. Jalankan `gradle assembleRelease --stacktrace` (atau baca log run Actions yang gagal).
2. Ambil error PERTAMA, perbaiki di sumbernya dengan perubahan sekecil mungkin, ulangi sampai hijau.
3. JANGAN mendesain ulang, JANGAN menghapus fitur, JANGAN tambah library, JANGAN ganti versi Gradle/AGP/Kotlin.
4. Kalau repo ini sudah punya perbaikan compile dari sebelumnya, pertahankan (bandingkan dengan `git log`/`git diff`).

Area yang paling mungkin error (baru ditulis), cek ini dulu kalau build merah:
- app/src/main/java/com/smollming/monitor/overlay/PanelView.kt   (View + Canvas, tanpa Compose)
- app/src/main/java/com/smollming/monitor/ui/Widgets.kt          (Compose: Segmented, FpsRing, MiniLine, ScrubChart)
- app/src/main/java/com/smollming/monitor/ui/FloatingScreen.kt    (AndroidView + PanelView)
- app/src/main/java/com/smollming/monitor/ui/RecordsScreen.kt
- app/src/main/java/com/smollming/monitor/data/Sampler.kt         (blok GPU dan FPS)
Penyebab umum: import kurang, nama variabel bentrok (mis. `size` di DrawScope), smart cast pada `var`.

SETELAH BUILD HIJAU, cek (tanpa mengubah perilaku):
- `bash tools/test_gpu.sh` harus semua PASS.
- Semua string baru ada di values/strings.xml DAN values-in/strings.xml.
- Tidak ada teks "--" yang tampil ke pengguna.
- APK < 8 MB, `isMinifyEnabled` tetap false, tanda tangan tetap debug key.
- versionCode = 5, versionName = "1.1.0" (jangan dinaikkan lagi kecuali diminta).

ATURAN TETAP:
- App READ-ONLY: tidak boleh menulis ke /proc, /sys, setting, governor, zram.
- Ringan: tidak ada pekerjaan per-tick baru yang memanggil `cat`/`grep`/`dumpsys`; tidak ada animasi berulang;
  sampler tetap satu thread prioritas background.
- Tampilan tanpa placeholder: nilai tidak tersedia = baris dihilangkan atau "N/A", bukan "--" dan bukan 0 palsu.
- Jangan menaikkan versi ke 1.2 / menyebut rilis lain.

Di akhir, tulis ringkasan: file apa yang diubah dan kenapa (satu baris per file).
```

## Kalau build gagal dan kamu tidak mau pakai AI
Buka run yang merah di tab Actions, salin 30 baris error pertama, tempel ke opencode bersama prompt di atas.
