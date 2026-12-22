# Changelog

## 1.1.0 (versionCode 5)

Rilis pertama. Bagian "Rombak" berisi semua perubahan yang masuk lewat PR #1; bagian setelahnya
adalah catatan awal 1.1.0, sebagian sudah digantikan oleh rombakan.

### Rombak (PR #1)

**Mesin dan tampilan**
- Mesin sampling dan statistik ditulis ulang dalam Rust (`smollming-core`, daemon `smollmingd` yang hanya membaca); Kotlin tinggal UI dan service.
- Tema Suoming dengan kredit di Pengaturan > Tentang; animasi memakai jam sendiri sehingga tetap jalan saat skala animator 0.
- FPS asli dari SurfaceFlinger: frame time, rata-rata, 1% low, 0.1% low; angka basi tidak ditampilkan, dan penghitung sistem berhenti dicoba setelah 3 kali gagal.

**Fitur**
- Efek suara Jepang dengan sakelar dan pilihan Standar / Campuran; suara acak pada logo dihapus.
- Halaman sensor suhu, detail baterai, spesifikasi HP; baris net dan refresh rate di panel.
- Urutan dan pilihan baris panel, warna aksen, panel suhu dan panel aplikasi terberat.
- Rekaman menyimpan 1% / 0.1% low, statistik thread, dan peringatan suhu / GPU.

**Perbaikan**
- Panel tidak lagi tumpang tindih di portrait maupun landscape; panel yang belum digeser disusun menurut ukurannya.
- Rotasi: posisi dihitung ulang sesuai orientasi baru, dan posisi simpanan terpisah per orientasi.
- Drag, tahan untuk sembunyikan, dan tombol Tampilkan di notifikasi diuji ulang di HP.
- Rekaman dengan root diuji di HP (izin root harus diberikan dulu di KernelSU).
- Sakelar yang macet, target sentuh 48 dp, pemakaian cache bitmap, jumlah siklus baterai yang tidak masuk akal (> 5000) menjadi N/A.

**Alat dan build**
- `tools/retest.sh`: uji ulang di HP dengan satu perintah root (mode `notif` hanya untuk tombol notifikasi).
- `tools/fps_accuracy.sh` dan `tools/overlay_cost.sh`.
- CI: fmt, clippy, test, cek JNI, cek isi APK; tag `v*` membuat rilis otomatis.

**Belum dicakup**
- Shizuku dan HP lain belum diuji. Penilaian suara tap bersifat subjektif.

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
