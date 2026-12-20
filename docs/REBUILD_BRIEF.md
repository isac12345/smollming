# Smollming rebuild brief

Status: persiapan. Repo sudah sinkron dengan `origin/main` (`c06a784`).
Aset tema ada di `app/src/main/assets/themes/suoming/`.
Coding dikerjakan Claude. Build wajib GitHub Actions, bukan HP/Arch.

## Tujuan

Rombak total UI dan mesin Smollming menjadi monitor Android ala PC:

- FPS real-time, frametime, rata-rata, 1% low, 0.1% low, grafik, refresh rate.
- App depan, CPU/GPU/RAM/baterai/suhu.
- Overlay floating read-only, recording.
- Ringan, responsif, akurat, cepat, stabil.
- Tidak ada angka palsu atau placeholder. Data tidak tersedia = sembunyikan
  atau tampilkan `N/A`.

## Arsitektur

Rust dominan, Kotlin tipis untuk glue Android.

- `rust/smollming-core`: model data, sampling, FPS math, statistik, ring
  buffer, tema, motion token.
- `rust/smollmingd`: daemon read-only satu thread prioritas background.
  Dukung root, Shizuku, dan basic. Watchdog, layar mati, fallback shell
  transparan.
- Kotlin tipis: MainActivity, Compose shell, OverlayService, izin, file
  picker, pemutar voice.
- Logika sampling dan statistik tidak boleh pindah ke Kotlin.

## Tema Suoming

Aset: `app/src/main/assets/themes/suoming/`

- `wallpaper.webp` 3840x2160
- `card.webp` 2160x3840
- `splash.webp` 1936x2048
- `header.webp` 1920x1080
- `icon.webp` 256x256
- `voice/self_intro.ogg`, `idle_01.ogg`, `join_team_01.ogg`,
  `favorite_food.ogg`
- `CREDITS.txt`

Credit Kuro Games / Wuthering Waves wajib tampil di Settings atau About.
Tema harus modular: tiap repo bisa punya tema karakter berbeda tanpa ubah
mesin.

## Animasi

- Animasi di semua aspek: buka app/splash, transisi halaman, tap/ripple,
  tombol, panel overlay, loading, notifikasi.
- Pakai clock animasi sendiri (Choreographer/withFrameNanos atau timestamp
  Rust). Animasi tetap jalan walau animator scale Android 0.
- Animasi murah: Canvas/GPU sederhana, target 60fps, tanpa blur berat,
  tanpa loop mahal, tidak boros baterai.
- Responsive semua ukuran layar, rotasi, dark/light, aksesibilitas dasar.

## FPS dan akurasi

- Sumber utama: SurfaceFlinger frame counter.
- Per-app layer latency jika tersedia; fallback harus jujur.
- Frametime dan low percentile dihitung dari sampel nyata.
- Uji akurasi terhadap counter sistem; catat metode dan batasannya.

## Build dan verifikasi

- Wajib GitHub Actions. Jangan build lokal di HP/Arch.
- CI: `cargo fmt --check`, `cargo clippy -- -D warnings`, `cargo test`,
  `cargo build --release`, `gradle assembleRelease`.
- Jangan tambah dependensi tanpa alasan kuat.
- Pertahankan fallback tanpa root/Shizuku.

## Definisi selesai

- CI hijau.
- APK terpasang dan jalan.
- Animasi tetap jalan saat animator scale 0.
- FPS akurat dibanding counter sistem.
- Overlay tidak membebani: ukur CPU/RAM/baterai sebelum-sesudah.
- Tidak ada fitur lama yang hilang diam-diam.

## Catatan

`AGENTS.md` repo lama masih melarang looping animation. Aturan itu harus
disesuaikan dengan kebutuhan animasi baru.
