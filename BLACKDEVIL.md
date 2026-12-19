# BLACKDEVIL V.1

Gabungan **PixelMeter** (meteran kecepatan jaringan, dasar aplikasi) dengan fitur **Click Scan**
dari ZR Click Monitor.

- `applicationId`: `com.blackdevil.meter` (bisa dipasang berdampingan dengan PixelMeter asli)
- Kode lama tetap di package `vip.mystery0.pixel.meter`; kode baru ada di `.../clicker/`
- Menu baru: Pengaturan > Click Scan. Panel scan muncul setelah layanan Aksesibilitas "BLACKDEVIL Click Scan" diaktifkan.

## Fitur Click Scan
- Hingga 12 titik klik, titik K / Back Android untuk kembali, pola Urut atau Acak #n
- Ukur lag dan data per titik, kesimpulan, peringkat, perbandingan dengan scan sebelumnya
- Rasio lonjakan per titik (kolom Rasio, tanda S)
- Deteksi lonjakan satu arah: Download saja atau Upload saja
- Lonjakan akibat tap dipisahkan dari lonjakan sendiri (default hanya tap dicatat)
- Buffer 30 detik terakhir disimpan sebagai laporan lonjakan (maks 10, yang lama otomatis dihapus)
- Grafik riwayat, export TXT/CSV/JSON, bagikan, simpan/muat/import/export konfigurasi
- Tile Quick Settings "Scan klik" dan notifikasi ringkasan setelah scan

Lonjakan tap hanya terdeteksi bila monitoring PixelMeter aktif. Agar lonjakan singkat tidak
terlewat, kecilkan interval sampling di Pengaturan > Umum (misalnya 500 ms).

## Lisensi dan atribusi
Berbasis PixelMeter (Pixel-Tailor-CN/PixelMeter, Apache License 2.0). File `LICENSE` dipertahankan.
File yang dimodifikasi dari PixelMeter: `NetworkRepository`, `NetworkMonitorService`, `AppModule`,
`SettingsPage`, `SettingsActivity`, `MainSettingsPage`, `AboutSettingsSection`, `AndroidManifest.xml`,
`app/build.gradle.kts`, `strings.xml`.
