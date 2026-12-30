# MetaMuse — Rancangan Fitur Lengkap
Tanggal: 12 Des 2026. Status: isolasi sesi TERBUKTI di HP user (MULTI_PROFILE supported, 2 slot login akun berbeda aman, sesi persisten).

## Keputusan arsitektur
- **Native Kotlin penuh**, bukan Flutter. Alasan: inti aplikasi adalah WebView multi-profile; Flutter hanya menambah lapisan bridge untuk hal yang sama. UI native cukup dan lebih ringan. (Keputusan akhir di user.)
- Compile di GitHub Actions (terbukti jalan, run sukses 1m53s). APK artifact / Release.
- Tiap slot = 1 Profile AndroidX WebKit (cookie, storage, service worker terpisah).
- Tanpa backend sendiri di v1. Koordinasi antar-agen tetap lewat KontenHub yang sudah ada.

## Prinsip jujur
- Aplikasi ini pembungkus muse.ai, bukan Muse baru. Kemampuan agen = kemampuan akun Muse masing-masing.
- Fitur yang menyentuh isi halaman (broadcast ketik otomatis, baca balasan, deteksi approval) bergantung pada struktur DOM muse.ai — bisa rusak kalau Meta mengubah UI. Harus ada fallback manual.
- Tidak menyimpan password/token. Login dilakukan user di tiap slot.

## Fitur per versi

### v1 — Fondasi multi-slot (inti)
1. Slot tanpa batas praktis: tambah/hapus/urutkan slot, nama + warna + avatar inisial per slot (Jkowi, Vigay, Teddai, dst).
2. Tab slot + indikator slot aktif; slot tetap hidup di background (WebView tidak dihancurkan saat pindah tab).
3. Mode jaga slot tetap hidup: foreground service opsional + wake lock ringan supaya sesi/proses agen tidak mati saat aplikasi diminimize. (Baterai: harus bisa dimatikan.)
4. Upload file dari slot (file chooser Android) dan download file dari Muse ke folder Download.
5. Tombol reload, back/forward per slot, buka link eksternal di browser sistem.
6. Tema gelap MoodByte (#0A0A0A + kuning #FFD60A), bahasa Indonesia/Inggris.
7. Halaman Pengaturan: kelola slot, hapus data per slot (clear profile), cache.

### v2 — Broadcast & Monitor
8. Broadcast: satu pesan diketik sekali, dikirim ke semua slot terpilih (injeksi teks ke composer + klik kirim via JavaScript; fallback: salin ke clipboard per slot bila injeksi gagal).
9. Monitor: status tiap slot (login/tidak, halaman terakhir, waktu aktivitas terakhir, tanda "sedang bekerja" dari indikator halaman bila terdeteksi).
10. Notifikasi lokal bila slot selesai bekerja / butuh perhatian (deteksi perubahan judul halaman / indikator), tanpa server push.

### v3 — Muse Talk (diskusi antar-agen)
11. Ruang diskusi: user menulis topik, aplikasi mengirim ke slot pertama, membaca balasan terakhirnya dari DOM, meneruskan ke slot berikutnya sebagai konteks, bergiliran sampai putaran selesai. Semua transkrip tampil di satu layar grup.
12. Mention @nama: pesan hanya dikirim ke slot yang disebut.
13. Ruangan divisi: grup slot bernama (mis. Produksi, QC, Analitik) untuk broadcast/diskusi per divisi.
14. Polling sederhana di ruang diskusi (pertanyaan + opsi, tiap slot menjawab, hasil dirangkum aplikasi).

### v4 — Operasional tim
15. Approval Izin terpusat: deteksi kartu persetujuan yang muncul di slot mana pun, tampilkan daftarnya di satu halaman supaya user tidak perlu keliling slot. (Keputusan tetap tap manual oleh user di slot asalnya; aplikasi tidak menyetujui sendiri.)
16. Stok Konten: daftar video NAS/KontenHub yang siap tayang per destinasi (baca API KontenHub), hanya lihat.
17. Transfer Skill: kirim file skill antar-slot lewat upload file yang sama.
18. Statistik aktivitas tim: hitungan pesan/broadcast/diskusi per slot dari catatan lokal aplikasi.
19. Jaringan per slot: proxy manual per slot (WebView proxy override) + cek IP per slot. VPN mengikuti sistem.
20. Update dari aplikasi: cek Release GitHub, unduh APK baru.

## Yang sengaja TIDAK dibuat
- Login otomatis / simpan password.
- Menyetujui approval secara otomatis.
- Menggantikan KontenHub (antrean posting tetap di sana).
- Scraping massal data akun di luar kebutuhan tampilan slot sendiri.

## Risiko utama
1. DOM muse.ai berubah → broadcast/diskusi/monitor rusak sampai diperbarui.
2. WebView di HP lain tanpa MULTI_PROFILE → isolasi gagal; aplikasi harus menolak mode multi-akun dan memberi peringatan (sudah ada di APK bukti).
3. Baterai & RAM: banyak WebView hidup bersamaan berat di HP kelas menengah; batasi slot aktif bersamaan, slot lain di-pause.
4. Kebijakan Meta soal pembungkus WebView multi-akun belum tentu selamanya ditoleransi; aplikasi untuk pemakaian pribadi, bukan distribusi publik berbayar tanpa cek aturan.

## Urutan bangun yang disarankan
v1 dulu sampai nyaman dipakai harian menggantikan Island, baru v2 broadcast (nilai terbesar), lalu v3 diskusi. v4 hanya kalau v1-v3 benar-benar dipakai.

## Update v3.0 — 31 Des 2026 (terimplementasi)

Referensi user: Musenatix Free v1.1.4 (dashboard Akun/Monitor/Sesi/Pengaturan,
log unduhan, tema/wallpaper/bahasa) + bug kritis browser/unduhan slot.

- Dashboard Akun grid/list, navigasi bawah Akun/Monitor/Sesi/Pengaturan,
  halaman slot dengan bar alamat (salin/buka eksternal/home), Monitor dengan
  ringkasan + aktivitas 7 hari + log unduhan, Sesi dengan tab hangat RAM +
  profil cookie, Pengaturan bahasa/wallpaper/tema/terang-gelap/baterai/
  proxy/VPN-IP/token KontenHub/update asset APK langsung.
- Bug browser/unduhan diperbaiki: http/https tetap di slot asal (tidak lagi
  dilempar ke browser sistem), onCreateWindow popup masuk slot asal,
  DownloadListener terikat slot asal, pengunduh internal cookie+UA+Referer
  ke Download/MetaMuse (MediaStore), blob:/data: via bridge JS berpotong
  batas 64 MB, log unduhan persisten + salin link langsung/buka eksternal/
  coba lagi, tekan lama link, file chooser tetap.
- **Auto Approve DIPERBOLEHKAN user 31 Des 04:23 WIB** (menggantikan larangan
  lama): toggle per kategori (baca file, tulis/edit file, jalankan perintah,
  jaringan/browser, kirim pesan) dan per slot, default semua mati, pagar
  keras pembayaran/hapus data/password/OTP tidak bisa diaktifkan, kategori
  tidak jelas tidak pernah auto-approve, log lokal + tombol matikan semua.
  Tetap tanpa auto-login, tanpa simpan password akun Muse.
- Proxy per slot: konfigurasi host/port/tipe HTTP-SOCKS5/user-pass terenkripsi
  AndroidKeyStore/toggle, import preset paste banyak baris, tes native
  IP+latensi, status sehat/gagal. JUJUR: AndroidX ProxyController global,
  jadi diterapkan sebagai proxy global aktif mengikuti slot yang dibuka,
  bukan per-slot simultan, dilabeli begitu di UI. Tanpa bundel proxy publik
  gratis (tidak aman untuk sesi login). WebView tidak mendukung auth proxy.
- Smooth/mobile: sentuh ≥48dp, responsif 360dp portrait/landscape, tanpa
  overflow horizontal, nav bawah jempol, transisi fade ringan, polling
  efisien hanya slot hangat + berhenti saat pause, WebView non-aktif GONE
  tanpa reload, loading jelas, keyboard tidak menutupi composer, dialog scroll.
- Nama default slot pertama Jkowi -> Syn hanya instalasi baru.
- versionCode 6, versionName 3.0.

## Update v3.0 lanjutan (31 Des 2026)

Nama tampil MetaMuse (applicationId tetap), ikon adaptive baru, refactor
satu file satu tanggung jawab, audit race condition (pool unduhan terbatas,
sinkronisasi SlotStore, satu scan/klik approval per slot, guard destroy,
anti broadcast dobel), fitur proper: papan stok berkelompok, transfer file
skill + registry, statistik tim, approval terpusat Setuju/Tolak tap user,
mention + ruangan di broadcast, deep-link notifikasi, backup/restore JSON
tanpa cookie/password/token, pencarian + urutan slot, mode hemat RAM.
Detail dan batas jujur ada di README bagian v3.0.
