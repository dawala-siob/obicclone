# Rilis APK ObiClone

Biner APK **tidak** disimpan di repo ini. Setiap build diterbitkan sebagai
GitHub Release supaya riwayat Git tetap kecil dan setiap unduhan bisa
dilacak ke versi dan commit-nya.

## Unduh

| Kebutuhan | Tautan |
| --- | --- |
| Versi terbaru untuk update otomatis | [ObiClone.apk di release `terbaru`](https://github.com/dawala-siob/obicclone/releases/download/terbaru/ObiClone.apk) |
| Semua release | [Releases](https://github.com/dawala-siob/obicclone/releases) |
| Build CI terakhir | Artifact `ObiClone-apk` pada [Actions run](https://github.com/dawala-siob/obicclone/actions) terbaru |

Release `terbaru` selalu berisi `ObiClone.apk` dan `version.json`.
`version.json` dibaca aplikasi untuk update otomatis dan berisi
`versionCode`, `versionName`, `apkUrl`, `sha256`, dan catatan rilis.

Pasang sekali dari tautan di atas. Pembaruan berikutnya bisa diperiksa dari
dalam aplikasi lewat Pengaturan → Periksa pembaruan; Android tetap meminta
satu konfirmasi pasang.

Syarat: Android 8.0 (API 26) atau lebih baru. Setelah terpasang, ObiClone
memerlukan izin **Pasang aplikasi tak dikenal** untuk memasang hasil clone.

## Build sendiri

```bash
git clone https://github.com/dawala-siob/obicclone.git
cd obicclone
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Untuk build release bertanda tangan, sediakan `signing.properties` di root
proyek atau variabel lingkungan `OBICLONE_KEYSTORE`,
`OBICLONE_KEYSTORE_PASSWORD`, `OBICLONE_KEY_ALIAS`, dan
`OBICLONE_KEY_PASSWORD`. Tanpa keduanya, `assembleRelease` menghasilkan APK
tanpa tanda tangan.

Kunci penandatangan rilis tidak disimpan di repo. Di CI, kunci disediakan
lewat secret repo `OBICLONE_KEYSTORE_BASE64`, `OBICLONE_KEYSTORE_PASSWORD`,
`OBICLONE_KEY_ALIAS`, dan `OBICLONE_KEY_PASSWORD`, atau dibuat dan disimpan
di cache Actions. Cache yang kedaluwarsa dapat mengganti kunci dan memutus
update menimpa instalasi lama, jadi secret repo adalah jalur jangka panjang
yang disarankan.

## Lisensi

ObiClone diterbitkan dengan lisensi MIT. Pemberitahuan copyright dan izin
MIT yang wajib dipertahankan ada di berkas [LICENSE](../LICENSE).

Copyright (c) 2026 Nabil Deja.
