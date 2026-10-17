# Changelog

## 1.1.0 (versionCode 5)

### Tab Melayang
- 6 gaya panel: Daftar, Bar, Kartu, Cincin, Grafik, Mini (`Prefs.ovStyle`). Pil FPS dan pil rekam ikut gayanya.
- Panel digambar satu `PanelView` (Canvas), tanpa child view dan tanpa layout pass: lebih ringan dari TextView.
- Tab Melayang punya pratinjau di atas "layar game" dengan angka asli HP, pemilih FPS/Info/Rekam, thumbnail tiap gaya.
- Bar yang lebih lebar dari layar otomatis mengecil, tidak terpotong.

### Tab FPS
- Ringkasan (jumlah, rata-rata, tertinggi), filter per game, kartu per rekaman (cincin FPS, badge stabil, garis mini).
- Detail: cincin besar, grafik area yang bisa disentuh untuk baca nilai, 1% / 5% low, patah-patah, momen paling lambat.
- Persen stabil = berapa persen sampel di atas 90% rata-rata (dihitung di aplikasi).

### GPU semua chipset
- `gpu.sh` dua tahap: nama jelas (gpu, mali, kgsl, g3d, sgpu, powervr, adreno, xclipse, mfg) lalu fallback untuk node
  yang namanya cuma angka (contoh `24000000.xyz`), dengan daftar kecualian (ddr, bus, kamera, storage, npu, bw).
- File beban dicari di devfreq, kgsl, mali, ged (MediaTek), folder platform. Pembacaan angka toleran: "35 %", "1 0 800000".
- Tanpa file beban, beban diperkirakan dari posisi kecepatan antara min dan max, ditandai `~`.
- Kecepatan GPU ditahan 3 tick saat GPU tidur sebentar.

### Bug "FPS 0", "--", ".."
- Nilai FPS 0 atau kosong tepat setelah nilai bagus dianggap kedip, nilai bagus ditahan 4 sampel.
- Rekaman tidak pernah menulis nol palsu: pakai FPS terakhir yang valid, dan menunggu FPS pertama.
- Tidak ada lagi `--`: baris tanpa data dihilangkan di panel, di layar lain tampil `N/A`.
- Suhu chip dan daya tidak lagi berkedip kosong saat satu pembacaan gagal.
- Batas wajar FPS (maks 480) dan pengaman NaN.

### Lainnya
- `tools/test_gpu.sh`: tes deteksi GPU dengan folder /sys palsu.
- APK lama dihapus dari paket (build baru dari GitHub Actions).
