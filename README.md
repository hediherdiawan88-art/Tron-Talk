# TRON TALK 📻

> **Branch uji Hybrid Radio 2.0 Alpha 01.** Lihat [rincian fitur, status implementasi, keterbatasan dan skenario uji 2.0](docs/HYBRID_2_0.md) serta [server relay Internet](server/README.md). Belum ada endpoint produksi atau hasil pengujian dua HP. Cabang `main` tetap versi awal 1.0.

**Offline Walkie-Talkie untuk Android**

TRON TALK mengusung pengalaman menggunakan HT digital dengan komunikasi Push-to-Talk melalui jaringan Wi-Fi lokal. Satu ponsel bertindak sebagai Host/AP; perangkat lain bergabung sebagai Client pada jaringan tersebut. Tujuannya adalah komunikasi suara langsung tanpa membutuhkan layanan internet, server eksternal, akun, atau paket data.

> **Status:** Proyek Android native versi awal 1.0 dari AI Studio. Source tersimpan lengkap; build ulang, pengujian izin Android, jangkauan dan komunikasi antardua atau lebih HP belum diverifikasi. Screenshot menampilkan kondisi **offline/standby**, bukan bukti koneksi radio yang aktif.

## Tampilan aplikasi

<p align="center">
  <img src="docs/screenshots/tron-talk-radio.jpg" alt="TRON TALK: layar LCD hijau, channel 01, tombol PTT, Host/Gabung dan navigasi bawah" width="320" />
</p>

*Tangkapan layar disediakan oleh pengembang, Hedi Herdiawan (26 Desember 2026).*

Desain menyerupai HT profesional: layar LCD digital hijau/amber, knob volume, speaker grille, indikator TX/RX, pilihan channel, CALL, PTT besar, dan menu Radio, Koneksi, Anggota, serta Setelan.

## Rancangan fitur

- **Offline Wi-Fi:** LocalOnlyHotspot pada perangkat yang mendukung, dengan pilihan hotspot manual.
- **Host dan Client:** pencarian Host di jaringan lokal, QR code, alamat IP dan kode ruangan sebagai alternatif.
- **Push-to-Talk half-duplex:** tahan untuk bicara, lepas untuk mendengarkan; Host mengatur giliran dan status channel.
- **16 channel logis:** call sign, daftar anggota, status koneksi dan pilihan channel.
- **Audio:** AudioRecord/AudioTrack, IMA-ADPCM 4:1 (16 kHz mono), pengaturan volume, sensitivitas, noise suppression sesuai dukungan perangkat, speaker/earpiece, haptic dan nada radio.
- **Komunikasi tambahan:** pesan teks lokal, CALL, auto-reconnect serta mode simulasi yang dibedakan dari koneksi nyata.
- **Privasi:** source memuat autentikasi kode ruangan berbasis HMAC-SHA256 dan enkripsi audio lokal AES-GCM. Mekanisme ini masih perlu audit dan uji; kode enam digit bukan jaminan keamanan tinggi atau enkripsi end-to-end.

Angka frekuensi MHz di LCD adalah label visual kanal yang meniru HT. Aplikasi **tidak** memancarkan radio UHF/PMR, tidak menggunakan frekuensi 446 MHz, dan jangkauannya mengikuti jaringan Wi-Fi perangkat. Bukan pengganti alat komunikasi keselamatan atau darurat yang tersertifikasi.

## Cara penggunaan (alur yang dirancang)

1. Instal APK versi uji yang telah dibangun dari source ini pada dua atau lebih HP Android.
2. Pada HP utama, buka **Koneksi**, pilih **Host**, dan izinkan akses yang diperlukan. Gunakan hotspot lokal atau fallback hotspot manual yang dilindungi sandi.
3. Sambungkan HP kedua ke Wi-Fi Host dan pilih **Gabung**. Pindai QR atau masukkan IP Host/kode ruangan.
4. Pilih channel yang sama, lalu tahan **PUSH TO TALK** untuk berbicara dan lepaskan untuk mendengarkan.
5. Uji tanpa internet dengan data seluler dimatikan, Wi-Fi aktif, dan koneksi lokal tetap terhubung. Pastikan layar terbuka saat uji awal.
6. Uji dengan giliran berbicara, channel berbeda, gangguan koneksi, pengakhiran transmisi, dan perangkat yang keluar-masuk.

Mode simulasi hanya untuk mendemonstrasikan UI; jangan dianggap bukti bahwa perangkat lain terhubung.

## Arsitektur teknis

```text
    HP Client A ---- Wi-Fi lokal ----+
                                    |
                           HP Host / Access Point
                         Kontrol TCP + relay UDP audio
                                    |
    HP Client B ---- Wi-Fi lokal ----+
```

- Kotlin, Android native, Jetpack Compose/Material 3.
- Modul jaringan: `HotspotManager`, `LocalDiscovery`, `WalkieHostServer`, `WalkieClient`, `Protocol`.
- Modul audio: `PttAudioEngine`, `AudioCodec`, `RadioToneSynthesizer`.
- Modul keamanan: `RoomCrypto`; pengaturan dan preferensi lokal; pemindai QR berbasis CameraX/ZXing.
- Unit test awal tersedia untuk codec, autentikasi/enkripsi dan format paket.

## Build & pengembangan

Source awal menggunakan Android SDK 37 (compile/target SDK 37, minimum SDK 24), Gradle Wrapper 9.3.1, dan Android Gradle Plugin 9.1.1. LocalOnlyHotspot memerlukan Android 8/API 26 atau lebih baru; pada perangkat lama gunakan hotspot manual.

1. Clone repo ini lalu buka direktori proyek melalui Android Studio dengan SDK dan JDK yang kompatibel.
2. Sinkronkan dependency Gradle; jangan memasukkan API key, kredensial atau keystore ke GitHub.
3. Konfigurasi signing awal AI Studio menunjuk ke keystore lokal yang tidak disertakan. Siapkan konfigurasi debug lokal yang sesuai sebelum build; release membutuhkan signing key milik pengembang.
4. Setelah konfigurasi dan izin jaringan/mikrofon divalidasi, jalankan `./gradlew testDebugUnitTest assembleDebug` (di Windows gunakan shell yang mendukung Gradle Wrapper atau wrapper Windows yang sesuai).
5. Uji pada HP fisik. Android baru dapat memerlukan izin jaringan lokal tambahan; pengoperasian saat layar terkunci/background belum diverifikasi.

## Izin penggunaan

Kode asli dan dokumentasi proyek yang dimiliki pengembang dilisensikan dengan **MIT License**, lihat [LICENSE](LICENSE). Pengguna boleh memakai, mempelajari, mengubah, dan mendistribusikan kode tersebut, termasuk untuk tujuan komersial, dengan mempertahankan pemberitahuan hak cipta dan teks lisensi. Perangkat lunak disediakan tanpa jaminan.

Font, dependency, Gradle Wrapper dan aset pihak ketiga tetap tunduk pada lisensi masing-masing. Lihat [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Lisensi MIT tidak mengalihkan hak merek dagang, dan tidak otomatis melisensikan ulang aset yang asalnya belum diverifikasi.

**Pengembang:** Hedi Herdiawan · TRON TALK © 2026


### Uji Hybrid 2.0

Versi alpha mencakup Host/Client offline, Wi-Fi Direct, relay suara terarah antar-subnet (alpha03), dan opsi server relay WSS. Lihat [panduan dan batas pengujian](docs/HYBRID_2_0.md). Multi-hop Wi-Fi membutuhkan perangkat STA+AP bersamaan, bukan mesh otomatis BLE/NAN.

## Connect & Forget research

See [the seven-repository reference audit](docs/REFERENCE_AUDIT.md) for design decisions, licensing and limitations. For pairing, reconnect, automatic relay and three-device test steps see [Hybrid 2.0](docs/HYBRID_2_0.md#alpha04-connect--forget-uji).

## Smart Connect and member radar (Alpha06)

See [Smart Connect](docs/HYBRID_2_0.md) for QR/Nearby invitation pairing, and [member maps](docs/MEMBER_MAPS.md) for optional encrypted approximate location and offline relative radar. Neither feature requires a paid map service. Device permission and real multi-phone compatibility must be tested.
