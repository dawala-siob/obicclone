# ObiClone

**ObiClone** adalah aplikasi Android dari **mrobis Studio** untuk membuat dan
mengelola salinan aplikasi yang sudah terpasang, langsung dari ponsel, tanpa
root dan tanpa komputer.

ObiClone dirancang untuk kebutuhan nyata seperti menjalankan satu aplikasi
POS untuk beberapa unit usaha: tiap clone punya nama, package, ikon, warna
penanda, dan data sendiri, dan semuanya bisa diperbarui sekaligus saat
aplikasi master-nya update.

## Unduh

APK terbaru selalu tersedia di release `terbaru`:

- [Unduh ObiClone.apk](https://github.com/dawala-siob/obicclone/releases/download/terbaru/ObiClone.apk)
- [Semua release](https://github.com/dawala-siob/obicclone/releases)

Pasang sekali, lalu pembaruan berikutnya bisa diperiksa dan dipasang dari
dalam aplikasi (Pengaturan → Periksa pembaruan). Android tetap meminta satu
konfirmasi pasang untuk setiap pembaruan.

Syarat: Android 8.0 (API 26) atau lebih baru, dan izin
**Pasang aplikasi tak dikenal** untuk ObiClone.

## Fitur

- **Clone satu aplikasi** dengan nama dan package yang bisa diedit.
- **Batch per unit usaha**: isi daftar nama unit (satu per baris, bisa
  paste, maksimal 20). Nama clone dibuat dari template `{app} {unit}`,
  package dibuat otomatis dari nama unit, warna penanda ikon berputar
  otomatis, dan badge huruf awal unit digambar pada ikon.
- **Ikon per clone bisa diganti**: ketuk ikon pratinjau atau tombol
  **Ganti Ikon** untuk memilih gambar galeri untuk clone itu saja, dan
  **Hapus Ikon Custom** untuk kembali ke ikon aplikasi master. Berlaku untuk
  clone tunggal, tiap baris batch unit, dan clone yang sudah ada di
  Riwayat. Gambar dinormalisasi menjadi persegi yang layak launcher, dan
  pratinjau menampilkan hasil akhir termasuk penanda warna dan badge.
- **Penanda warna dan badge**: cincin warna plus badge huruf/nomor pada
  ikon supaya clone antar-unit gampang dibedakan di home screen.
- **Edit identitas clone**: dari Riwayat, ubah nama, ikon, warna, atau badge
  clone yang sudah terpasang. APK dibuat ulang dengan package dan kunci
  tanda tangan yang sama lalu dipasang menimpa, jadi data clone tidak hilang.
- **Update semua clone**: ObiClone mendeteksi clone yang ketinggalan versi
  dari aplikasi master-nya dan membuat ulang semuanya dari master terbaru
  dengan identitas yang sama persis, berurutan, dalam satu tombol.
- **Split APK digabung** menjadi satu APK clone yang bisa dipasang.
- **Kunci penandatangan sendiri**: satu kunci PKCS#12 dibuat di penyimpanan
  privat aplikasi dan dipakai untuk semua clone, sehingga clone bisa
  diperbarui menimpa instalasi lama. Kunci bisa diekspor dan diimpor
  sebagai cadangan berkas `.p12` berpassword dari Pengaturan.
- **Update otomatis dalam aplikasi** dari release `terbaru` di repo ini,
  dengan verifikasi SHA-256 sebelum pemasangan.
- Mode kompatibilitas untuk aplikasi kompleks: referensi authority, izin,
  dan tipe akun di DEX disesuaikan ke package clone.
- Opsi menghapus izin Advertising ID dari clone.
- Tanpa akun, tanpa iklan, tanpa server. Internet hanya dipakai untuk
  memeriksa dan mengunduh pembaruan ObiClone dari GitHub; fungsi clone
  sepenuhnya offline.

## Cara pakai singkat

1. Pilih aplikasi master dari daftar aplikasi terpasang.
2. Atur nama, package, ikon, dan penanda warna clone — atau isi daftar
   nama unit untuk batch per unit usaha dan periksa pratinjau tiap baris.
3. Ketuk **Buat Clone**, tunggu prosesnya, lalu pasang hasilnya.
4. Bila aplikasi master update, buka **Riwayat** dan ketuk
   **Update Semua Clone**.

## Batasan yang perlu diketahui

Clone adalah APK yang dikemas ulang dengan package dan tanda tangan baru,
jadi beberapa hal memang tidak bisa ikut:

- Login Google tidak bekerja di dalam clone, karena package dan sertifikat
  clone tidak terdaftar di proyek Google/Firebase pembuat aplikasi asli.
- Aplikasi yang memeriksa sertifikat tanda tangan, Play Integrity, atau
  anti-tampering (misalnya aplikasi perbankan) bisa menolak berjalan.
- Data dan sesi login aplikasi asli tidak ikut tersalin; clone mulai kosong.
- Clone tidak menerima update dari Play Store. Perbarui lewat
  **Update Semua Clone** setelah aplikasi master-nya update.
- Izin bertingkat signature dari aplikasi asli tidak lagi berlaku.
- Android meminta konfirmasi pasang untuk tiap clone dan tiap update.

## Kunci penandatangan

ObiClone membuat satu keystore PKCS#12 (`obicclone-keystore.p12`) di
penyimpanan privat aplikasi pada pemakaian pertama dan memakai kunci yang
sama untuk semua clone. Kata sandi internalnya acak dan hanya disimpan di
SharedPreferences privat.

Kunci ini menentukan apakah clone lama bisa diperbarui menimpa instalasi
yang ada. **Ekspor cadangan kunci dari Pengaturan dan simpan berkas `.p12`
beserta kata sandinya di tempat aman.** Tanpa kunci yang sama, clone yang
sudah terpasang hanya bisa dipasang ulang dan datanya hilang.

## Membangun dari source

```bash
git clone https://github.com/dawala-siob/obicclone.git
cd obicclone
./gradlew testDebugUnitTest lintDebug assembleDebug
```

APK debug ada di `app/build/outputs/apk/debug/`.

Untuk build release bertanda tangan, sediakan `signing.properties` di root
proyek:

```properties
storeFile=/path/ke/keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

atau variabel lingkungan `OBICLONE_KEYSTORE`, `OBICLONE_KEYSTORE_PASSWORD`,
`OBICLONE_KEY_ALIAS`, dan `OBICLONE_KEY_PASSWORD`. Tanpa keduanya,
`assembleRelease` tetap berjalan tetapi menghasilkan APK tanpa tanda tangan.

GitHub Actions menjalankan unit test, Android lint, dan build pada push ke
`main` dan pada pull request. Push ke `main` menerbitkan release `terbaru`
berisi `ObiClone.apk` dan `version.json` untuk update otomatis dalam
aplikasi.

## Struktur proyek

```text
obicclone/
├── app/src/main/java/id/mrobis/obicclone/
│   ├── MainActivity.kt          # daftar aplikasi terpasang
│   ├── CloneConfigActivity.kt   # atur nama/package/ikon/batch unit
│   ├── CloneEngine.kt           # pipeline pengemasan ulang APK
│   ├── CloneProgressActivity.kt # proses clone dan hasil
│   ├── HistoryActivity.kt       # riwayat, edit identitas, update semua
│   ├── KeystoreManager.kt       # kunci penandatangan clone
│   ├── AppUpdater.kt            # update otomatis dari GitHub
│   └── SettingsActivity.kt      # pengaturan dan cadangan kunci
├── app/src/test/java/id/mrobis/obicclone/
├── apk/README.md                # catatan rilis APK
└── .github/workflows/build.yml  # CI dan release terbaru
```

Teknologi: Kotlin, Views + ViewBinding, Material 3, REAndroid ARSCLib untuk
manifest/resource biner, apksig dari AOSP untuk penandatanganan V2/V3, dan
Bouncy Castle untuk sertifikat kunci clone.

## Lisensi

ObiClone diterbitkan dengan lisensi MIT. Pemberitahuan copyright dan izin
MIT yang wajib dipertahankan ada di berkas [LICENSE](LICENSE).

Copyright (c) 2026 Nabil Deja.
