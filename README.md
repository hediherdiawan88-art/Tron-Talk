# TRON TALK 📻

**Walkie-talkie Android berbasis jaringan lokal, gratis untuk penggunaan nonkomersial.**

TRON TALK menghadirkan pengalaman HT digital dengan Push-to-Talk (PTT) melalui Wi-Fi, hotspot ponsel, atau router/repeater. Komunikasi lokal tidak membutuhkan internet, akun cloud atau paket data. Jalur internet privat bersifat pilihan dan memerlukan server yang dioperasikan sendiri.

> **Status 2.0.0-rc1 (release candidate):** prarilis untuk uji komunitas, bukan aplikasi keselamatan tersertifikasi. Pengujian otomatis dan build Alpha06 sebelumnya berhasil; status build RC dapat diperiksa di [GitHub Actions](https://github.com/hediherdiawan88-art/Tron-Talk/actions). Koneksi nyata 2–3 HP, perangkat dengan dua antarmuka Wi-Fi, Nearby, lokasi dan layar terkunci masih membutuhkan pengujian langsung. Belum tersedia server online produksi atau rilis Android bertanda tangan produksi.

| Identitas | Nilai |
|---|---|
| Nama aplikasi | TRON TALK |
| Application ID final (release) | `id.my.hediherdiawan.trontalk` |
| Application ID uji debug | `id.my.hediherdiawan.trontalk.debug` |
| Versi | `2.0.0-rc1` · versionCode 8 |
| Android | minimum API 24 (Android 7); compile/target SDK 37 |
| Pengembang | Hedi Herdiawan |
| Lisensi kode asli | [PolyForm Noncommercial 1.0.0](LICENSE) — source-available, nonkomersial |

## Tampilan

<p align="center">
  <img src="docs/screenshots/tron-talk-radio.jpg" alt="TRON TALK pada kondisi offline, layar LCD, channel 01, dan tombol PTT" width="320" />
</p>

*Tangkapan layar versi awal dari pengembang, kondisi offline/standby; bukan bukti koneksi radio aktif atau tampilan seluruh fitur RC.*

LCD, knob volume, speaker grille, haptic, indikator TX/RX, 16 channel, CALL, tombol PTT besar serta menu Radio, Koneksi, Anggota dan Setelan meniru pengalaman HT. Angka MHz hanya label visual; TRON TALK **tidak memancarkan frekuensi UHF/PMR/446 MHz**, tidak menambah daya pancar ponsel secara fisik, dan bukan pengganti radio darurat tersertifikasi.

## Fitur dan status

| Fitur | Implementasi dan batas penggunaan |
|---|---|
| **BUAT RUANG & KONEK** | Ruangan lokal, LAN-first: utamakan IPv4 Wi-Fi/Ethernet yang benar, bukan alamat SIM/VPN. Bila perlu pilih pembuatan hotspot baru atau hotspot manual. |
| **Room Radar** | Penemuan ruangan melalui mDNS/UDP yang dibatasi ke jaringan Wi-Fi/Ethernet. Pilih Host dari daftar; IPv4, port dan kode manual tetap tersedia. |
| **Smart QR** | Undangan membawa alamat/port/kode. Untuk hotspot WPA2, Android 10+ dapat meminta sambungan Wi-Fi spesifik dengan persetujuan pengguna. Pada perangkat/konfigurasi lain gunakan Wi-Fi manual. Jangan unggah QR undangan aktif. |
| **Nearby Connect (opsional)** | Google Play Services Nearby Connections bertukar undangan setelah pengguna membandingkan token dan menyetujui koneksi. Audio tetap TCP/UDP, bukan audio langsung melalui Nearby. QR/LAN tersedia tanpa Nearby. |
| **Connect & Forget** | Opt-in untuk mencoba kembali sesi root yang sebelumnya diverifikasi dan jaringan lokal yang relevan, dengan backoff. Saat Host memulai sesi baru perlu pairing ulang. Tidak menyimpan sandi hotspot atau token undangan ke disk. |
| **Wi-Fi Direct** | Buat/join grup melalui API Android, lalu gunakan transport LAN yang ada. Dukungan dan kombinasi hardware berbeda antarperangkat. |
| **BLE / Wi-Fi Aware (NAN)** | Discovery eksperimental, bukan jalur audio atau mesh BLE/NAN otomatis. |
| **Relay suara multi-hop** | Ponsel Client dapat menjadi relay dengan AP downstream. Maksimum 4 relay dalam satu rute, 8 anggota downstream langsung per relay. Perlu perangkat STA+AP bersamaan dan subnet berbeda. Host akar tetap mengatur 16 channel dan giliran PTT. |
| **Relay otomatis** | Opt-in terpisah dari Connect & Forget; percobaan terbatas, izin/hardware divalidasi. STOP membatalkan otomatisasi. Tidak ada PTT atau roaming Wi-Fi diam-diam. |
| **Mode Internet / Hybrid** | Relay WSS privat, dengan token kuat per ruangan. Mode AUTO mencoba lokal terlebih dahulu, fallback online saat dikonfigurasi dan internet tersedia; kembali lokal ketika idle. Server belum di-hosting, bukan layanan publik bawaan atau VPN. |
| **Audio** | AudioRecord/AudioTrack, ADPCM 16 kHz mono default, native Opus melalui MediaCodec pada ruang online yang mendukung dan mencocokkan codec; adaptive jitter buffer, noise suppression bila tersedia, pilihan output, volume, sensitivitas, nada radio. |
| **PTT, CALL dan chat** | Half-duplex; tahan tombol untuk bicara. Host mengontrol floor per channel. Pesan lokal, roster dan CALL tersedia. Tombol Volume+ / headset PTT pada tab Radio saat fokus, bukan penjamin operasi layar terkunci. |
| **Foreground radio** | Opt-in dengan izin mikrofon dan notifikasi untuk uji penerimaan saat layar terkunci. Tidak otomatis hidup saat boot; transmisi dihentikan saat kehilangan fokus dan mikrofon tidak aktif di luar PTT. |
| **Peta Anggota / Radar Lokasi** | Lokasi perkiraan anggota satu channel, opt-in dan ditampilkan sebagai radar relatif offline. Koordinat dibulatkan sekitar 1 km; marker kedaluwarsa setelah 90 detik tanpa pembaruan. Membuka aplikasi Maps eksternal merupakan pilihan eksplisit, bukan peta jalan offline bawaan. |
| **Mode simulasi** | Untuk demonstrasi antarmuka saja. Indikator simulasi bukan bukti anggota nyata terhubung. |

Belum ada integrasi Telegram; VPN mandiri (mis. jaringan privat melalui WireGuard) hanya rencana, bukan fitur aplikasi yang telah diterapkan.

## Panduan cepat

### A. Dua HP pada Wi-Fi yang sama (tanpa internet)

1. Instal versi yang sama pada kedua HP. Nyalakan Wi-Fi dan hubungkan keduanya ke router lokal yang sama, atau pilih hotspot jika tidak ada router.
2. HP utama: buka **Koneksi → BUAT RUANG**. Izinkan akses jaringan lokal jika Android meminta.
3. HP anggota: buka **KONEK** dan pilih ruang pada Room Radar, atau gunakan QR/Nearby undangan Host. Opsi IP/port/kode tersedia jika discovery tidak berhasil.
4. Pilih **channel yang sama**. Tahan PTT untuk berbicara, lepaskan untuk mendengarkan. Uji dari kedua arah.
5. Matikan data seluler untuk membuktikan koneksi lokal jika Wi-Fi tetap terhubung.

Tombol membuat hotspot baru terpisah dari Host Wi-Fi/LAN. IP AP dapat berbeda dari IP Wi-Fi router. Periksa gateway anggota jika koneksi hotspot bermasalah. Jangan memaksa alamat 192.x; subnet 10.x dapat menjadi AP yang sah apabila benar-benar berasal dari antarmuka lokal.

### B. Pairing tanpa mengetik

- **QR**: tampilkan kode undangan Host, anggota pindai di menu Koneksi. Bila AP sudah tersambung, koneksi LAN diteruskan. Bila perlu, Android akan meminta persetujuan Wi-Fi; gunakan pengaturan Wi-Fi manual jika dialog/perangkat tidak kompatibel.
- **Nearby**: Host/relay pilih bagikan undangan Nearby, anggota pilih Nearby Connect, pilih nama perangkat yang benar dan cocokkan token di kedua layar. Setelah kedua pihak menyetujui, undangan dikirim; jalur suara masih jaringan IP.
- **Connect & Forget**: setelah Host terverifikasi, aktifkan otomatisasi bila diinginkan. STOP atau sesi root baru memerlukan pairing sesuai kondisi. Jangan otomatis percaya Host lain hanya karena nama ruangan sama.

### C. Tiga HP dengan relay offline

```text
HP A (Root Host) <-- Wi-Fi/subnet A --> HP B (Client + Relay)
                                          |
                                     hotspot/subnet B
                                          |
                                     HP C (Client)
```

1. B bergabung ke A terlebih dahulu. Di B buka menu **Hybrid → relay suara multi-hop**, aktifkan relay dan hotspot/downstream manual sesuai dukungan HP.
2. B menunjukkan IP downstream, SSID/kredensial bila relevan, kode ruang asli, hop dan jumlah anggota. C sambung ke hotspot B, lalu gunakan undangan atau IP downstream B dan kode ruang A.
3. Uji PTT A→C, C→A, B→C, PTT serentak dan channel berbeda. Putuskan upstream atau hentikan relay, lalu periksa pemulihan koneksi.
4. Bila Wi-Fi STA+AP tidak dapat menyala bersamaan atau subnet bertumpuk, gunakan router/repeater fisik atau HP lain. Relay ini bukan routing umum IP atau mesh otomatis bebas-topologi.

### D. Lokasi anggota

Masuk ruangan nyata, buka **Anggota → Peta Anggota/Radar Lokasi**, kemudian aktifkan berbagi lokasi Anda dan izinkan akses perkiraan bila dikehendaki. Anggota aktif pada channel yang sama dapat melihat posisi perkiraan, arah dan jarak. Tidak ada marker jika belum mendapatkan lokasi segar; penyedia lokasi Android mungkin tidak tersedia offline.

Berbagi dihentikan saat keluar ruangan, ganti channel, aplikasi tidak aktif atau pengguna menonaktifkan fitur. Tidak ada riwayat lokasi. Gunakan tombol membuka peta eksternal hanya jika Anda ingin menyerahkan koordinat kepada aplikasi peta tersebut. [Rincian peta dan privasi](docs/MEMBER_MAPS.md).

### E. Internet dan server privat

Mode online tidak otomatis berfungsi hanya karena internet tersedia. Operator perlu menjalankan server Node.js, mengatur ruangan dengan token random 32-byte, serta menyediakan WSS dengan sertifikat TLS tepercaya. Operator membagikan endpoint/ID/token secara privat, kode PIN LAN **bukan** token online. Gunakan petunjuk [server/README.md](server/README.md), jangan membuka port LAN 45677–45679 ke internet.

Tidak ada server produksi yang dibundel atau dideploy. Gunakan server/VPS pribadi yang terisolasi, bukan data atau jaringan sekolah. Bila perlu layanan privat lewat VPN/TLS, atur sendiri otorisasi jaringan; TRON TALK bukan aplikasi VPN.

## Arsitektur

- Android native Kotlin/Java dengan Jetpack Compose Material 3.
- `HotspotManager`, `LocalAddressSelector`, `LocalDiscovery`, `SmartWifiJoin`, `Protocol`: pemilihan jaringan, undangan dan discovery.
- `WalkieHostServer`, `WalkieClient`, `VoiceRelayBridge`: kontrol TCP, relay UDP audio, floor PTT dan relay per anggota. Host akar tetap otoritas channel.
- `InternetRelayClient` dan `server/`: adapter Android / Node.js WSS privat.
- `PttAudioEngine`, `AudioCodec`, `AndroidOpusCodec`, `AdaptiveJitterBuffer`: pipeline audio.
- `RoomCrypto`, `MemberLocation`: HMAC-SHA256, AES-GCM dan payload lokasi terautentikasi.
- `MemberMapsController`, `MemberMapDialog`: radar lokasi dan persetujuan pengguna.
- `TrustedAutoPolicy`, `HybridPolicy`: reconnect/fallback dan batas otomatisasi.

## Privasi, keamanan, dan izin

- Gunakan LAN tepercaya. PIN enam digit memiliki entropi terbatas; autentikasi dan AES-GCM audio/lokasi **bukan jaminan E2EE** terhadap Host, operator relay atau peserta yang memiliki kunci ruangan. Kontrol/chat LAN juga tidak setara kanal TLS terautentikasi end-to-end. WSS menyediakan enkripsi transport bila operator dikonfigurasi benar.
- Jangan bagikan undangan, SSID/sandi hotspot, kode/token privat, peta lokasi anggota, screenshot sesi aktif atau kredensial ke publik.
- Mikrofon untuk PTT; kamera untuk QR. Izin Wi-Fi, jaringan lokal, perangkat sekitar/Bluetooth dapat diperlukan sesuai mode dan versi Android. Lokasi untuk pairing versi Android tertentu serta fitur Peta Anggota opt-in; tidak meminta lokasi background. Notifikasi/foreground service diminta ketika pengguna mengaktifkan layanan radio.
- Tidak ada akun cloud aplikasi, rekaman percakapan otomatis atau penyimpanan riwayat lokasi. Roster, suara dan chat server relay bersifat sementara. Android backup dinonaktifkan. Aplikasi menyimpan preferensi biasa, bukan token/kode privat.
- Google Nearby adalah fitur opsional; Google Play Services dapat mengumpulkan diagnostik penggunaan/performa berdasarkan pengaturan perangkat pengguna ([penjelasan Google](https://developers.google.com/nearby/connections/overview)). Fitur LAN/QR tidak bergantung pada Nearby.
- Tidak ada klaim jangkauan dalam kilometer/meter atau kompatibilitas semua perangkat; interferensi, kemampuan radio Wi-Fi, termal/baterai, firmware dan jaringan dapat mengubah hasil. Jangan menggunakan RC sebagai satu-satunya komunikasi darurat.

## Build dari source

**Prasyarat:** JDK 21, Android SDK 37.0, Build Tools 37.0.0, Android Gradle Plugin 9.1.1, Gradle Wrapper 9.3.1. Untuk relay privat, Node.js 22+.

```bash
git clone https://github.com/hediherdiawan88-art/Tron-Talk.git
cd Tron-Talk
chmod +x gradlew
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleDebug
```

Buka direktori proyek melalui Android Studio. Pengguna Windows dapat menggunakan Git Bash/terminal kompatibel Gradle Wrapper dari source. APK debug berada di `app/build/outputs/apk/debug/`; paket debug terpisah, berlabel **TRON TALK (UJI)**. Tanda tangan debug hanya untuk pengujian dan tidak ditujukan untuk rilis publik berkelanjutan.

Rilis produksi memakai ID final tanpa suffix. Tanpa konfigurasi private signing, build release menghasilkan APK unsigned untuk validasi, bukan installer produksi siap distribusi. Pengembang harus mengelola kunci penandatanganan miliknya secara aman dan hanya memasok `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_ALIAS`, serta `KEY_PASSWORD` melalui environment yang aman; jangan commit keystore atau nilai rahasia.

```bash
./gradlew --no-daemon :app:assembleRelease
# Relay opsional:
cd server
npm ci --ignore-scripts
npm test
```

ID final baru tidak menggantikan paket Alpha/AI Studio secara langsung; instalasi release bersih dan migrasi preferensi perlu dipertimbangkan. Semua HP pengujian sebaiknya memakai build RC yang sama. Nearby RC menggunakan ID layanan stabil yang baru, sehingga penemuan Nearby dengan Alpha lama tidak kompatibel; LAN/QR tetap menggunakan protokol sebelumnya.

## Verifikasi dan uji lapangan

Build Alpha06 di [Actions](https://github.com/hediherdiawan88-art/Tron-Talk/actions/runs/51961656379) berhasil, termasuk uji kebijakan SmartInvite, LAN-first, TrustedAuto, relay TCP/UDP satu/dua hop dan lokasi terautentikasi, serta relay Node. Build RC dan validasi identitas aplikasi dapat dilihat pada [Actions terbaru](https://github.com/hediherdiawan88-art/Tron-Talk/actions).

Skenario yang masih harus diuji pada perangkat fisik: PTT dua arah, channel dan kode salah, jaringan tanpa internet, hotspot pada beberapa merek ponsel, GPS/lokasi offline, QR/Nearby dengan izin ditolak, perangkat tanpa Google Play Services, reconnect dan stop, STA/AP serta relay tiga HP, audio Opus, latensi, baterai, screen-lock dan foreground service. Keberhasilan CI bukan bukti hasil uji perangkat.

## Dokumentasi dan referensi

- [Hybrid 2.0, evolusi fitur dan skenario pengujian](docs/HYBRID_2_0.md)
- [Peta anggota dan privasi lokasi](docs/MEMBER_MAPS.md)
- [Server relay Internet](server/README.md)
- [Audit tujuh repositori referensi](docs/REFERENCE_AUDIT.md) — ide desain ditinjau tanpa menyalin kode pihak ketiga.
- [Third-party notices](THIRD_PARTY_NOTICES.md) — lisensi dan atribusi komponen eksternal.

## Izin penggunaan dan modifikasi

Hak cipta © 2026 Hedi Herdiawan. Rilis RC ini melisensikan kode/dokumentasi asli yang dimiliki pengembang dengan **PolyForm Noncommercial License 1.0.0** (`PolyForm-Noncommercial-1.0.0`). Penggunaan, pembelajaran, eksperimen, modifikasi dan distribusi untuk tujuan yang diizinkan lisensi dapat dilakukan dengan mempertahankan lisensi serta Required Notice. Untuk kegiatan komersial yang tidak dicakup, minta izin terpisah kepada pemegang hak.

Lisensi ini **source-available** dengan batasan nonkomersial, bukan lisensi open-source OSI. Teks [LICENSE](LICENSE) dan [lisensi resmi](https://polyformproject.org/licenses/noncommercial/1.0.0) adalah ketentuan lengkap. Versi/komit yang sebelumnya diberikan dengan MIT tetap tunduk pada pemberian izin terdahulu; perubahan lisensi RC tidak mengambil kembali hak yang sudah diberikan. Riwayat lama dapat memuat lisensi MIT, metadata penulis dan contoh jaringan lama; tinjau sebelum mengubah visibilitas repo.

Font OFL, dependency Apache/MIT dan komponen eksternal lainnya tidak berubah lisensi. Aset visual atau merek yang bukan milik pengembang tidak otomatis dilisensikan ulang. Pastikan hak seluruh aset dan pemberitahuan lisensi dependency terpenuhi sebelum redistribusi APK. Lihat [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Perangkat lunak diberikan apa adanya, tanpa jaminan.

---

**Hedi Herdiawan · TRON TALK © 2026**
