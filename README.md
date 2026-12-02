# PDF Viewer (Android)

Aplikasi pembaca PDF ringan untuk Android, dengan kemaskini terus dalam app.

**Muat turun APK terkini:**
https://github.com/shadowakira88-lgtm/pdfviewer/releases/latest/download/pdfviewer.apk

## Ciri
- Buka PDF dari storan, atau terus dari app lain (WhatsApp, Fail, Gmail) melalui Open with
- Skrol menegak, cubit untuk zoom, ketik dua kali untuk zoom masuk/keluar
- Pergi ke halaman, ingat halaman terakhir dibaca, senarai fail terkini
- Mod malam (warna diterbalikkan)
- Kemaskini dalam app: app semak GitHub Releases dan pasang versi baharu

## Cara bina dan keluarkan versi baharu
Setiap `push` ke cawangan `main` menjalankan GitHub Actions yang membina APK bertandatangan
dan menerbitkannya sebagai Release `v1.0.N` (N = nombor run, juga `versionCode`).
App yang sudah dipasang akan nampak versi baharu bila dibuka atau melalui menu Semak kemaskini.

## Nota
- Kunci tandatangan (`pdfviewer.jks`) ada dalam repo supaya semua binaan boleh saling mengganti.
  Jangan tukar kunci ini, nanti app lama tidak boleh dikemaskini.
- PDF berkata laluan belum disokong (had `PdfRenderer` Android).
