# MetaMuse

> Nama tampil baru sejak v3.0 (sebelumnya Musenatix). Nama repo tetap `musenatix`; `applicationId` tetap `id.moodbyte.slotproof` supaya update menimpa instalasi lama dan sesi slot tidak hilang.

![MetaMuse](musenatix.jpg)

Semua akun Muse dalam satu tempat.

MetaMuse adalah aplikasi Android untuk mengelola beberapa akun Muse dari satu aplikasi. Setiap akun punya slot sendiri, lengkap dengan Broadcast untuk mengirim pesan ke semua akun sekaligus dan Monitor untuk memantau pemakaian akun.

## Fitur

- Multiaccount Muse dengan slot terpisah
- Broadcast ke semua akun
- Monitor pemakaian akun
- Avatar khusus per slot
- Halaman Akun, Monitor, Sesi, dan Pengaturan

## Update yang Ada di MetaMuse Free

MetaMuse Free di repo ini adalah versi multiaccount. Update yang ada di dalamnya:

- Pilihan bahasa Indonesia dan Inggris di Pengaturan
- Tanda akun sedang bekerja
- Mode jaga slot tetap hidup
- Tombol Fitur Versi Pro di halaman Muse Talk yang terkunci
- Menu Jaringan terkunci di Pengaturan, baris VPN & Cek IP dan Proxy terlihat dari luar saja

Fitur berikut terkunci di MetaMuse Free dan ada di versi Pro:

- Muse Talk tim
- Ruangan divisi
- Mention @nama
- Polling
- Approval Izin
- Stok Konten
- Transfer Skill
- Daftar Skill
- Statistik aktivitas tim
- Proxy manual per akun dan semua akun
- VPN dan Cek IP
- Update langsung dari aplikasi

## v3.0 (31 Des 2026)

Upgrade dari referensi Musenatix Free v1.1.4 + perbaikan bug browser/unduhan:

- **Dashboard Akun**: header METAMUSE, tombol Broadcast + Muse Talk,
  kartu akun grid/list (pengaturan), kartu Tambahkan Akun, titik status,
  indikator tab hangat. Ketuk kartu membuka slot, tahan untuk kelola.
- **Navigasi bawah**: Akun, Monitor, Sesi, Pengaturan. Halaman slot punya
  tombol kembali, tab slot, reload, dan bar alamat (URL saat ini, salin link,
  buka eksternal, home).
- **Monitor**: ringkasan sesi (profil, tab hangat, total dibuka), grafik
  aktivitas 7 hari dari event lokal, toggle notifikasi slot selesai,
  log unduhan, statistik lokal, dan Mode Auto Approve.
- **Sesi**: daftar tab hangat di RAM (tutup tab tanpa menghapus cookie),
  profil cookie tersimpan per slot, hapus data per slot.
- **Pengaturan**: bahasa Indonesia/English, grid/list, wallpaper gradien
  (Aurora, Fajar Tenang, Sirkuit Neon, Sutra, Bulan, Kota Malam, Prisma,
  Obsidian, Smooth), tema Smooth/Aurora/Obsidian + cerah/gelap, jaga slot
  tetap hidup, pembebasan optimasi baterai + status, proxy per slot,
  status VPN + cek IP publik, token KontenHub, cek update GitHub Release
  dengan unduh asset APK langsung bila ada, tentang/versi.
- **Log unduhan** persisten: waktu, slot, nama file, status, sebab gagal,
  URL. Ketuk entri untuk salin link langsung, buka eksternal, atau coba lagi
  (http/https).
- Fitur lama tetap: isolasi sesi per slot, broadcast, Muse Talk
  (diskusi, mention, ruangan divisi, polling), daftar approval,
  stok KontenHub read-only, transfer teks/skill, keep-alive.

### Perbaikan bug browser & unduhan

Kasus: slot (mis. Teddai) membuka browser/link dan user tidak bisa
mengaksesnya, unduhan file gagal dan harus pakai direct link. Penyebab lama
dan perbaikannya:

1. `shouldOverrideUrlLoading` melempar semua host non-internal ke browser
   sistem, sesi login slot hilang. **Sekarang http/https selalu tetap di
   dalam slot asal**; buka eksternal hanya lewat bar alamat atau tekan lama.
2. Tidak ada `onCreateWindow`, popup `target=_blank`/`window.open` hilang.
   **Sekarang popup diarahkan masuk ke slot asal yang sama.**
3. Unduhan memakai cookie slot *aktif*, bukan slot asal, tanpa Referer.
   **Sekarang pengunduh internal memakai cookie profile slot asal +
   User-Agent + Referer**, mengikuti redirect dengan cookie diperbarui.
4. `blob:`/`data:` gagal total di DownloadManager. **Sekarang diambil dari
   dalam halaman (kredensial sesi ikut) lewat bridge JS**, base64 berpotong,
   batas 64 MB, kegagalan tercatat jujur di log.
5. Hasil unduhan ke `Download/MetaMuse` via MediaStore (Android 10+),
   fallback folder publik + media scan (Android 9 ke bawah), dengan
   notifikasi progres/selesai dan log persisten.
6. Tekan lama link: buka di slot, salin link, buka eksternal, unduh.
   File chooser upload tetap bekerja.

### Mode Auto Approve

Diperbolehkan user 31 Des 2026. Toggle per kategori **dan** per slot:
baca file, tulis/edit file, jalankan perintah, jaringan/browser, kirim pesan.
**Default semua mati.**

Pagar keras yang **tidak bisa diaktifkan**: kartu izin yang mengandung kata
pembayaran, hapus data, password, OTP (dan kata terkait: checkout, transfer
dana, kode verifikasi, dll) tidak pernah disetujui otomatis. Kategori yang
tidak jelas juga tidak pernah disetujui otomatis. Setiap auto-approve
tercatat di log lokal (waktu, slot, kategori, ringkasan kartu) dan ada tombol
Matikan Semua di Monitor.

Klasifikasi kategori dari teks kartu bersifat heuristik DOM muse.ai; kalau
Meta mengubah UI, deteksi bisa meleset — pagar keras dan default mati adalah
pengaman utamanya. Tetap tanpa auto-login dan tanpa simpan password.

### Proxy per slot (jujur teknis)

Konfigurasi proxy disimpan per slot agen: host, port, tipe HTTP/SOCKS5,
username/password opsional (password terenkripsi AES-GCM AndroidKeyStore),
toggle aktif, preset/import daftar proxy user (paste banyak baris:
`host:port`, `host:port:user:pass`, `socks5://user:pass@host:port`),
tombol tes per slot (IP keluar + latensi dari kode native), status
sehat/gagal terakhir.

**Batasan jujur:** AndroidX `ProxyController` itu **global** untuk semua
WebView; tidak ada API proxy per WebView/profile. Jadi konfigurasi tiap slot
diterapkan sebagai **proxy global aktif mengikuti slot yang sedang dibuka**,
bukan per-slot simultan. Slot latar (broadcast/diskusi) ikut proxy slot aktif
saat itu. Ini diberi label persis begitu di UI.

Tidak ada daftar proxy publik bawaan: mengarahkan sesi login Muse lewat
server orang asing tidak aman dan cepat mati. Isi/import proxy milik sendiri,
tes dulu sebelum dipakai. Catatan: WebView tidak mendukung
username/password proxy, jadi proxy berpassword mungkin gagal di WebView
walau tes native lolos; proxy whitelist IP paling aman.

### Smooth & mobile friendly

Target sentuh minimal 48dp, layout responsif portrait/landscape dan layar
kecil (grid 2 kolom muat di 360dp, teks ellipsize, tanpa overflow horizontal),
navigasi bawah mudah dijangkau jempol, transisi halaman fade ringan,
polling monitor 5 detik hanya untuk slot hangat dan berhenti saat aplikasi
di-pause, scan Auto Approve hanya untuk slot yang kategorinya aktif,
WebView slot non-aktif GONE (tidak dirender, tidak reload saat pindah tab,
JS tetap hidup), indikator loading + banner error per slot, keyboard tidak
menutupi composer (inset IME), dialog bisa scroll, kontras tema terang/gelap
dijaga lewat palet.

## Batasan jujur

- Pembungkus muse.ai, bukan Muse baru. Fitur yang menyentuh DOM
  (broadcast, diskusi, monitor, auto-approve) bisa rusak kalau Meta mengubah UI.
- HP tanpa `MULTI_PROFILE` tidak menjamin isolasi sesi; aplikasi memberi
  peringatan besar di dashboard.
- Banyak WebView hangat memakai RAM/baterai; tutup tab RAM di halaman Sesi
  bila perlu, cookie tetap tersimpan.
- Update dari Release hanya mengunduh APK; instal tetap manual oleh user.

## Unduh

Unduh APK terbaru dari halaman Releases repo ini, lalu pasang di Android. Android mungkin meminta izin memasang aplikasi dari sumber ini, izinkan untuk melanjutkan.

## Catatan

MetaMuse membuka muse.ai di dalam slot akun masing-masing. Akun Muse disiapkan oleh pengguna sendiri.

### Tambahan proper, refactor, dan penjagaan race (v3.0)

- **Papan stok KontenHub**: job dikelompokkan Menunggu ACC / Siap tayang /
  Sudah tayang / Status lain dari status yang benar-benar terbaca; status
  tak dikenal tidak dikarang.
- **Transfer Skill sebagai file**: pilih file dari HP; file teks ≤200 KB
  isinya dikirim sebagai teks ke composer tujuan (bukan lampiran asli —
  composer tidak bisa dilampiri otomatis), file biner/besar disimpan ke
  `Download/MetaMuse` + instruksi lampir manual. Registry lokal tercatat.
- **Statistik tim**: per slot terkirim, auto-approve, unduh sukses/gagal,
  terakhir aktif; total broadcast/diskusi/polling + aktivitas 7 hari.
- **Approval terpusat**: Setuju/Tolak mengklik di slot asal hanya atas tap
  user, satu klik per slot, tercatat di log.
- **Broadcast**: mention `@Nama` membatasi tujuan; ruangan divisi bisa dipakai.
- **Notifikasi slot selesai** deep-link langsung ke slotnya.
- **Backup/restore JSON**: metadata slot tanpa cookie/password, ruangan,
  tema, proxy tanpa password, setting Auto Approve. Token tidak ikut.
- **Pencarian cepat slot**, urutan naik/turun, avatar inisial berwarna.
- **Mode hemat RAM**: batas tab hangat 2/3/4/tanpa batas; tab tertua
  ditutup otomatis, cookie tetap, indikator di halaman Sesi.
- **Refactor**: satu file satu tanggung jawab (MainActivity hanya shell +
  navigasi; DashboardPage, MonitorPage/Engine, SessionPage, SettingsPage,
  SlotPage, SlotWebViewFactory, DownloadEngine, AutoApproveEngine,
  ProxyUi, BroadcastTalk, ApprovalsStockTransfer, SlotManager, UiTheme,
  BackupConfig, SlotStore, ProxySlot, Downloads, JsSnippets).
- **Race condition dijaga**: pool unduhan terbatas 2 thread; log/statistik
  `SlotStore` disinkronkan (thread unduhan vs UI); satu scan + satu klik
  approval per slot (anti klik ganda); broadcast tidak bisa dobel jalan;
  callback sesudah Activity destroy tidak menyentuh UI; slot tertutup saat
  operasi jalan dibatalkan aman; executor proxy memakai pool bersama
  (tidak bocor per apply); monitor berhenti saat pause/destroy.
- **Ikon baru** adaptive (tiga slot agen berwarna + titik kepala) dan nama
  tampil **MetaMuse** di launcher/header/notifikasi/artifact APK.

Sengaja TIDAK dibuat: proxy per-slot simultan (AndroidX ProxyController
global — konfigurasi per slot diterapkan mengikuti slot yang dibuka,
diberi label persis begitu), daftar proxy publik gratis bawaan (trafik
login lewat server asing tidak aman), auto-login/simpan password, dan
fitur yang butuh backend baru/mengarang data.
