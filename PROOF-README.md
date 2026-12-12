# Muse Slot Proof

APK bukti isolasi sesi multi-akun Muse: dua slot WebView, masing-masing
dengan Profile AndroidX WebKit terpisah (`slot1` / `slot2`), keduanya
membuka https://muse.ai.

## Cara tes

1. Instal APK debug dari artifact GitHub Actions.
2. Cek teks status di atas: harus `MULTI_PROFILE: supported`.
   Kalau `NOT supported`, isolasi tidak terjamin di HP itu — berhenti,
   jangan lanjut.
3. Slot 1: login akun Muse A.
4. Slot 2: login akun Muse B.
5. Tutup aplikasi sepenuhnya (swipe dari recent), buka lagi.
6. Pastikan Slot 1 tetap akun A dan Slot 2 tetap akun B.
   Kalau tertukar / salah satu logout, isolasi gagal.

Tidak ada kredensial di kode; user login sendiri di tiap slot.

## Build

Push ke GitHub, workflow `.github/workflows/build.yml` menjalankan
`gradle assembleDebug` (JDK 17 Temurin) dan mengupload APK sebagai
artifact `muse-slot-proof-debug`.
