# Tron Talk 2.0 — Hybrid Radio

> **Status terkini: 2.0.0-rc1.** Catatan alpha di bawah adalah riwayat pengembangan, bukan status rilis saat ini. Aplikasi belum teruji pada semua perangkat nyata; fitur komunikasi keselamatan tidak dijamin.

Tujuan: mempertahankan UI HT 1.0 dan komunikasi lokal mandiri, sekaligus membuka jalur internet bila pengguna memilihnya. Ini kandidat rilis, bukan rilis stabil dan belum merupakan hasil uji komunikasi fisik.

| Fitur | Status implementasi |
| --- | --- |
| Hotspot lokal v1 | Dipertahankan; soket LAN dibatasi ke IPv4 privat/antarmuka yang dipilih. |
| Extended LAN (router/repeater/mesh Wi-Fi fisik) | Host pada Wi-Fi yang telah tersambung, tanpa membuat AP baru. Bergabung IP/QR. |
| Wi-Fi Direct | Adapter Android createGroup / join terpilih melalui izin OS, IP group owner diteruskan ke host/client LAN. Uji hardware masih diperlukan. |
| Wi-Fi Aware (NAN) & BLE | Discovery real, capability checks, timeout 90 detik, identitas sementara, opt-in. **Belum data path/audio NAN atau BLE.** |
| Relay suara multi-hop (alpha03) | B tetap Client terautentikasi upstream dan membuka AP downstream. Setiap anggota mendapat sesi TCP/UDP upstream tersendiri, cipher audio diteruskan tanpa decode ulang, floor tetap di Host akar. Maksimal 4 relay/hop, 8 anggota downstream langsung per relay. Perlu perangkat yang mampu Wi-Fi STA+AP bersamaan; bukan mesh BLE/NAN otomatis. |
| Hybrid otomatis | Lokal dahulu, fallback ke WSS yang dikonfigurasi setelah Host hilang dan internet tervalidasi. Kembali ke Host lokal saat idle setelah probe, atau manual; autentikasi ulang. Tidak menyatukan dua ruangan yang berbeda secara diam-diam. |
| Online (WebSocket relay) | Server Node + adapter Android; ruangan dengan token random 32-byte, kontrol PTT, channel, koneksi ulang, audio AES-GCM dan autentikasi. TLS/WSS wajib untuk klien. Server belum dideploy. |
| Codec native Opus | Platform MediaCodec 48 kHz/24 kbps, untuk ruang online yang secara eksplisit ditetapkan Opus; JOIN_OK harus cocok. ADPCM tetap default/kompatibel dengan 1.0. Tidak mencampur format paket. Perlu uji perangkat. |
| Adaptive jitter buffer | Reordering, dedup, batas antrean/delay, concealment loss, reset saat stream berubah. |
| Foreground service | Opt-in dari UI dengan izin mic/notifikasi; notifikasi aktif dan tombol putus/hentikan. Tujuannya RX saat layar terkunci; tidak auto-start reboot. Mik tetap nonaktif saat tidak PTT, TX dihentikan saat fokus hilang. Uji Android fisik diperlukan. |
| Tombol PTT fisik | Volume+ dan event headset kompatibel hanya saat Radio terbuka/fokus; tidak membajak tombol volume sistem pada layar terkunci. PTT timeout dan pembatalan release mencegah grant lama. |
| Peta/lokasi opsional | Radar anggota pada channel yang sama, lokasi perkiraan opt-in dan terenkripsi; bekerja secara offline. Peta eksternal dibuka hanya atas tindakan pengguna. Lihat [Member Maps](MEMBER_MAPS.md). |
| Private room, 16 channel, CALL & chat | Ruangan online berundang, kontrol floor per-channel; tidak ada kanal anonim publik atau panggilan pribadi point-to-point pada alpha ini. |

## Cara uji

1. Buka **Koneksi / Setelan → HYBRID RADIO 2.0**.
2. Lokal: dua ponsel dengan data seluler mati, hotspot atau router yang sama. Buat Host, gabungkan Client, pilih channel; uji tombol PTT, tab lain, tekan-lepas cepat, dan putus koneksi. Extended LAN tidak menambah jangkauan perangkat keras, tetapi memanfaatkan cakupan AP/repeater/mesh.
3. Direct: hentikan hotspot, pilih Buat grup Wi-Fi Direct, di ponsel kedua cari Direct dan pilih peer yang benar. Masukkan kode ruangan yang ditampilkan Host. Terima dialog sambungan Android jika diminta. Uji terpisah dari SoftAP; tidak semua radio mendukung kombinasi NAN/P2P/SoftAP.
4. Nearby: pilih BLE atau NAN, periksa status dukungan dan izin perangkat. Discovery bukan koneksi suara.
5. Online: ikuti [server/README.md](../server/README.md) untuk server pribadi dengan WSS. Masukkan endpoint `wss://.../radio`, ID ruangan, token random, codec yang dipin pada server. Jangan ekspos port LAN 45677–45679 ke internet. Bila memakai Cloudflare Tunnel gunakan endpoint HTTPS/WSS yang diteruskan ke server private; tidak boleh menganggap domain sudah dikonfigurasi. Uji dengan dua HP pada jaringan berbeda.
6. AUTO: konfigurasi ruang online lalu gabung Host lokal. Putus Host tanpa menutup ruangan sengaja, periksa fallback hanya jika ada internet valid. Coba Host lokal kembali ketika PTT idle.
7. Layanan foreground: nyalakan dari aplikasi terbuka, beri izin notifikasi/mik; matikan layar dan uji RX, lalu gunakan notifikasi untuk menghentikan. Jangan berharap tombol volume latar bekerja pada semua HP.
8. Lokasi: buka Anggota → Peta Anggota, aktifkan Bagikan lokasi jika setuju. Pastikan penanda hanya muncul pada channel yang sama, menghilang setelah berhenti/pindah channel/putus koneksi, dan tidak disimpan sebagai riwayat lokasi.
9. Lakukan pengukuran packet-loss, delay, battery usage, dan uji headset. Jangan gunakan untuk keadaan darurat sebelum validasi menyeluruh.

## Keamanan dan privasi

- Tidak ada kredensial atau server produksi yang dibundel. Token relay di memori, tidak disimpan ke disk; backup Android dimatikan. Kode LAN lama tidak lagi disimpan di preferensi.
- Pisahkan server relay dari data sekolah. Jangan memasang ke server produksi tanpa persetujuan, autentikasi, firewall dan isolasi.
- Server relay mengenal token/room key, sehingga bukan E2EE. Mode LAN lama hanya untuk jaringan tepercaya; kode enam digit tidak setara rahasia kuat.
- Tidak merekam suara secara otomatis. Data audio dan daftar anggota sementara; pesan/lokasi yang dibagikan bisa dilihat anggota channel. Jangan mengirim data pribadi sensitif pada jaringan yang belum diaudit.
- Bila hardware tidak mendukung, tampilkan status nyata atau gunakan jalur yang tersedia. Tidak ada klaim menambah daya pancar/frekuensi HP.

## Build

Proyek menggunakan SDK 37, Gradle 9.3.1, AGP 9.1.1 dan JDK 21. Plugin cloud yang tidak digunakan dilepas; proyek memakai JDK lokal. Debug memakai keystore debug standar. Release memakai key milik pengembang jika empat variabel signing disediakan; tanpa itu build release unsigned. Jangan commit signing key. Pemeriksaan unit, loopback dan build tidak menggantikan uji perangkat.

## Catatan awal pemeriksaan 26 Desember 2026 (alpha01)

- Uji relay Node lokal: **3/3 lulus** (auth, floor/channel/room, replay dan codec).
- Kompilasi inti Kotlin/Java terhadap Android SDK 37 dengan stub khusus untuk bagian AndroidX lifecycle/preferences: **lulus**, mencakup transport/crypto/audio, ViewModel dan layanan. Ini bukan build UI/APK lengkap.
- Uji JVM codec/protocol, jitter, mesh control dan kebijakan fallback: **14/14 lulus**.
- Build penuh lokal terhambat konfigurasi direktori Android SDK/AGP pada lingkungan build; belum ada APK yang diklaim berhasil.
- Workflow CI branch ini mencoba pengujian SDK dan build debug tanpa deploy/server produksi atau signing key release. Cek status di Actions.

### Perbaikan CI alpha
Run pertama 51932761357 berhenti sebelum kompilasi Android karena `sdkmanager` belum tersedia. Workflow now bootstraps command-line tools, verifies SDK 37.0, enables the already declared OkHttp dependency for the relay adapter, and verifies the packaged APK identity and certificate. Debug alpha memakai application ID `com.aistudio.trontalk.rtxqvk.hybrid` dan label `TRON TALK 2.0 UJI` agar tidak menimpa aplikasi 1.0. Debug signing bersifat uji dan dapat berbeda pada runner yang baru; tidak ada release keystore yang disimpan.


### Alpha02 IP: pemilihan antarmuka hotspot

- Host tidak lagi memilih alamat hanya karena privat (termasuk 10.x.x.x) atau berakhir .1. Antarmuka seluler/VPN dan Wi-Fi upstream dikecualikan; tunggu sampai antarmuka AP nyata tersedia. Jika ambigu atau tidak terbaca, Host menampilkan pesan, bukan IP palsu. Alamat 10.x dapat tetap benar jika memang milik AP.
- Untuk hotspot bawaan HP: hentikan Host, hidupkan hotspot dari pengaturan Android, lalu Hybrid → Mulai Host hotspot manual. Untuk kedua HP pada router yang sama: Hybrid → Mulai Host pada Wi-Fi sekarang.
- Uji dengan data seluler aktif lalu mati, dua HP, dan bandingkan IP Host dengan gateway Wi-Fi pada HP anggota. Uji dua arah PTT. OEM tertentu mungkin menyembunyikan antarmuka AP; deteksi nyata masih perlu uji perangkat.
- APK alpha02-IP memakai ID debug terpisah `.hybridfix` agar tidak menghapus APK alpha01 atau versi awal.


### Alpha03 Relay suara nyata: A → B → C (uji)

1. A: buat Host Wi-Fi lokal biasa, catat kode ruang. B: bergabung ke Wi-Fi/AP A dan JOIN dengan IP/kode A. Pastikan B berstatus terhubung.
2. B: pada **Hybrid → Relay suara multi-hop → Aktifkan relay & hotspot**. Jika HP sudah mempunyai hotspot manual yang berjalan bersamaan dengan upstream Wi-Fi, pilih *Relay via hotspot manual aktif*. Aplikasi tidak membuka room kedua. Jika upstream hilang / IP bertumpuk, relay menolak aktif.
3. B menampilkan **RELAY AKTIF**, alamat upstream/downstream, SSID/sandi (jika AP aplikasi), kode ruang asli, hop dan jumlah anggota yang benar-benar JOIN.
4. C: sambung Wi-Fi hotspot B, masukkan IP Host downstream yang ditampilkan B, port **45678**, kode ruang A yang sama. C muncul sebagai peer sendiri di roster A. PTT, chat, CALL dan 16 channel tetap dikendalikan Host akar.
5. Uji PTT A→C, C→A, B→C (radio B tetap Client), tombol PTT serentak (satu floor), salah kode, pindah channel, putus upstream dan hentikan relay. D dapat menjadi relay lanjutan bila perangkat mendukung; batas 4 relay pada satu rute.
6. Uji radio dengan data seluler mati. Bila merek HP memutus Wi-Fi saat hotspot aktif, gunakan router/repeater/mesh fisik atau HP yang mendukung STA+AP bersamaan. BLE/Wi-Fi Aware masih discovery; tidak menjanjikan jangkauan atau roaming otomatis. Jangan gunakan aplikasi sebagai satu-satunya jalur keselamatan/darurat.

Kontrol TCP HMAC JOIN/CALL/PTT asli diteruskan, audio AES-GCM diteruskan apa adanya; relay hanya menerjemahkan port UDP per sesi. Root menolak spoof endpoint, duplikat identitas/endpoint, tabrakan sender hash dan audio GCM tidak valid sebelum forwarding. Batas sesi dan hop membatasi loop; paket audio duplikat dalam window dibuang. Kode ruangan pendek tetap bukan keamanan kelas VPN/E2EE modern; khusus jaringan lokal tepercaya. Relay tidak meneruskan lalu lintas IP umum, bukan VPN. Wi-Fi STA/AP, termal, latar belakang, OEM dan kualitas audio perlu pengujian 3 HP sungguhan. APK menggunakan ID debug terpisah .hybridrelay dan dapat hidup berdampingan dengan versi sebelumnya.


### Alpha04 Connect & Forget (uji)

1. Gunakan APK Alpha04 pada Host dan HP anggota. Gabung sekali dengan kode ruang via koneksi Wi-Fi yang sudah dipilih (manual IP / QR / discovery), lalu buka Hybrid dan aktifkan **Connect & Forget**. Tidak diperlukan perubahan UI radio utama.
2. Host membuat ID sesi acak dan membuktikan pengetahuan kode ruang dengan HMAC pada challenge dan JOIN_OK (nonce anggota baru, ID anggota). Root proof diteruskan tanpa diubah oleh relay. Host Alpha03 masih dapat digunakan manual; fitur otomatis tidak tersedia dengan Host lama.
3. Saat tautan lokal hilang, aplikasi mencoba alamat terakhir atau gateway IPv4 Wi-Fi yang aktif, bukan memindai jaringan umum. Kandidat wajib punya ID sesi root yang sama dan proof HMAC cocok sebelum mengirim JOIN. Reconnect memakai objek Network Wi-Fi/LAN yang sekarang, bukan handle jaringan lama. Backoff eksponensial maksimum 60 detik (+ jitter kecil). Host yang sengaja menghentikan room/menyalakan ulang room membutuhkan pairing manual kembali. Tidak ada PTT otomatis.
4. Bila memilih Hybrid AUTO dan ruang online WSS sudah dikonfigurasi secara eksplisit, fallback online tetap tersedia; kembali lokal hanya ketika idle dan root terverifikasi. Token online tetap di RAM.
5. **Relay otomatis** adalah opt-in terpisah. Jika upstream lokal terverifikasi, izin tersedia, dan HP tidak TX/RX, aplikasi mencoba menyalakan relay. Jika STA/AP tidak kompatibel, subnet bentrok, atau paket izin Android ditolak, maksimum dua upaya sebelum relay dijeda. Reconnect lokal tetap aktif. Aktifkan ulang secara manual jika sudah memperbaiki jalur. Relay aktif stabil dapat dipulihkan setelah kehilangan koneksi sementara.
6. STOP/penutupan sesi membatalkan otomatisasi. Otomatisasi baru hanya berjalan saat UI aktif atau layanan radio foreground yang diaktifkan pengguna sedang berjalan; tidak menghidupkan layanan mikrofon diam-diam. Tidak ada Android boot autostart atau penyimpanan kode ruang/token/Wi-Fi ke disk. HP harus memilih jaringan Wi-Fi/SSID awal melalui mekanisme Android; tidak melakukan roaming Wi-Fi diam-diam atau autojoin jaringan yang tidak dipercaya.
7. Proof mengikat sesi root dan kode ruang, bukan sertifikat perangkat; kode singkat tetap hanya untuk LAN tepercaya, bukan setara VPN. Pengembangan ini orisinal berdasarkan prinsip desain umum, tidak menyalin kode repo pihak ketiga.
8. Uji 3 HP: aktifkan otomatis pada B, putuskan upstream B lalu pulihkan Wi-Fi; periksa koneksi hanya kembali ke sesi root A. Pastikan B tidak melakukan PTT sendiri dan relay otomatis kembali jika didukung. Uji STOP, kode/Host lain, Host restart, izin ditolak, dan kasus HP tanpa STA+AP. APK debug terpisah `.hybridauto` agar tidak menggantikan alpha03.


### Alpha05 LAN-first

- Tombol utama **Mulai Host Wi-Fi / LAN** kini memprioritaskan alamat yang benar-benar terkait transport Wi-Fi/Ethernet menurut ConnectivityManager, meskipun jaringan seluler adalah jaringan aktif untuk internet. Tidak membuat AP baru ketika LAN tersedia. Jika tidak ada LAN, gunakan hotspot manual yang terdeteksi atau buat AP lokal. Tombol **Buat hotspot baru (opsional)** tersedia untuk pilihan eksplisit.
- IP seluler/VPN tidak boleh dipilih untuk server hotspot walaupun alamatnya privat atau nama antarmuka terlihat seperti Wi-Fi. AP nyata masih boleh memakai 10.x bila memang itu subnet AP. IP LAN dan IP AP ditampilkan dengan label berbeda; jangan gunakan IP LAN rumah sebagai gateway hotspot yang berbeda.
- Uji reproduksi: Host tersambung ke Wi-Fi rumah 192.168.50.5 dan SIM aktif 10.1.2.3, tombol utama seharusnya memakai 192.168.1.5; anggota bergabung Wi-Fi rumah yang sama. Uji terpisah dengan hotspot baru, cek gateway anggota; tidak menjanjikan bahwa semua vendor mengekspos IP AP ke aplikasi. Alpha05 tetap membawa fitur Connect & Forget dan relay; ID debug `.hybridlan` terpisah.


### Alpha06 Smart Pairing (uji)

- Dua tombol utama: **BUAT RUANG** (LAN-first) dan **KONEK** (ruang terverifikasi terakhir, atau Room Radar). Scan mDNS/UDP otomatis saat tab koneksi dibuka; scan UDP dibatasi ke jaringan Wi-Fi/Ethernet, bukan SIM/VPN.
- Smart QR/Nearby membawa alamat, port, dan kode undangan. Undangan hotspot memuat SSID/PSK sementara; aplikasi meminta koneksi AP spesifik via WifiNetworkSpecifier Android 10+, dengan dialog persetujuan OS, lalu socket hanya menggunakan Network yang diminta. Undangan WPA2; bila firmware memakai mode keamanan lain/API lama, gunakan pengaturan Wi-Fi dan koneksi manual. STOP melepaskan NetworkCallback. QR/Nearby hanya memicu Connect & Forget setelah proof Host terverifikasi; tidak menyimpan password/token di disk. Tidak berpindah jaringan diam-diam.
- Nearby opsional (Google Play Services): Host / relay aktif membuka Bagikan undangan Nearby dan mulai advertising; anggota membuka Nearby Connect, memilih nama, kedua HP membandingkan token dan setujui, baru undangan lewat payload byte terenkripsi Nearby. Audio tetap memakai TCP/UDP radio yang sudah ada. Ini bukan direct audio Nearby. SSID, kode dan PSK tidak disiarkan di beacon. SDK Google dapat mengambil diagnostik sesuai pengaturan perangkat. QR/LAN tetap tersedia jika GMS atau izin tidak tersedia.
- Uji perangkat nyata: Host LAN → KONEK/Radar; Host AP → QR/Nearby dan dialog OS; verifikasi ID Host, PTT, hentikan/STOP; uji membatalkan izin, APK lama, Android perangkat tidak cocok dan SSID berubah. Debug ID .hybridsmart terpisah.


### Kandidat rilis 2.0.0-rc1

- ID aplikasi final: `id.my.hediherdiawan.trontalk`, label **TRON TALK**, versionCode 8. Debug memakai `id.my.hediherdiawan.trontalk.debug` dan label **TRON TALK (UJI)**. Ini instalasi berbeda dari alpha lama; Android tidak memigrasi otomatis data aplikasi antar-package.
- Namespace kode internal `com.example` tidak sama dengan application ID, dan kelas Android tetap memakai namespace tersebut. Protokol QR/LAN tetap kompatibel dengan fitur versi yang sama; Nearby undangan menggunakan ID layanan final `id.my.hediherdiawan.trontalk.invite.v1`, sama untuk debug dan release. Nearby dari alpha lama tidak muncul di layanan baru; QR/LAN tetap tersedia.
- Build CI menjalankan unit/integrasi Node dan Android serta verifikasi APK debug bertanda tangan uji dan release unsigned. Release memerlukan tanda tangan distribusi dari pengembang. Tidak ada key rilis dalam repo. Sediakan `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_ALIAS` dan `KEY_PASSWORD` di lingkungan build tepercaya, seluruhnya atau tidak satu pun. Tanpa keempatnya, `:app:assembleRelease` menghasilkan APK unsigned yang tidak dapat dipasang langsung. Jangan membagikan, membuat commit, atau menyimpan key/password di log.
- Keystore debug CI berbeda antar runner; jangan anggap APK debug berikutnya bisa menjadi update langsung. Jika perlu uji update yang konsisten, sign di mesin tepercaya menggunakan key uji yang tetap, atau pindah ke rilis resmi yang ditandatangani key rilis yang sama. Uji pada beberapa HP sebelum deklarasi rilis stabil.
