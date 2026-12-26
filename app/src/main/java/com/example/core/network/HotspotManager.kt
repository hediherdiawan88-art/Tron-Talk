package com.example.core.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Wraps Android LocalOnlyHotspot (API 26+) with clean manual-hotspot fallback
 * when OEM/OS restrictions or permissions prevent automatic AP creation.
 */
class HotspotManager(private val context: Context) {

    data class HotspotResult(
        val success: Boolean,
        val isLocalOnlyHotspot: Boolean = false,
        val ssid: String = "",
        val passphrase: String = "",
        val hostIp: String = "",
        val fallbackNote: String? = null,
    )

    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    @SuppressLint("MissingPermission")
    fun startHotspot(
        onStarted: (HotspotResult) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onStarted(
                HotspotResult(
                    success = true,
                    isLocalOnlyHotspot = false,
                    hostIp = Protocol.getPrimaryLocalIp(),
                    fallbackNote = "Android < 8.0: aktifkan Hotspot Seluler secara manual di Pengaturan HP.",
                ),
            )
            return
        }

        stopHotspot()

        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                reservation = res
                val (ssid, pass) = extractCredentials(res)
                // Give AP interface a brief moment to acquire IPv4 address
                Handler(Looper.getMainLooper()).postDelayed({
                    val ip = Protocol.getPrimaryLocalIp()
                    onStarted(
                        HotspotResult(
                            success = true,
                            isLocalOnlyHotspot = true,
                            ssid = ssid,
                            passphrase = pass,
                            hostIp = ip,
                            fallbackNote = if (ip.isBlank()) {
                                "Hotspot aktif. Menunggu alamat IP antarmuka lokal..."
                            } else {
                                null
                            },
                        ),
                    )
                }, 450L)
            }

            override fun onStopped() {
                reservation = null
            }

            override fun onFailed(reason: Int) {
                val reasonText = when (reason) {
                    ERROR_NO_CHANNEL -> "Channel Wi-Fi sibuk"
                    ERROR_GENERIC -> "Gagal memulai hotspot lokal"
                    ERROR_INCOMPATIBLE_MODE -> "Mode Wi-Fi tidak kompatibel (matikan hotspot/tethering lain)"
                    ERROR_TETHERING_DISALLOWED -> "Hotspot dibatasi sistem"
                    else -> "Error #$reason"
                }
                val detectedIp = Protocol.getPrimaryLocalIp()
                onStarted(
                    HotspotResult(
                        success = true,
                        isLocalOnlyHotspot = false,
                        hostIp = detectedIp,
                        fallbackNote = "$reasonText. Mode cadangan aktif: nyalakan Hotspot manual di HP ini atau hubungkan semua HP ke router Wi-Fi lokal tanpa internet.",
                    ),
                )
            }
        }

        try {
            wifiManager.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
        } catch (se: SecurityException) {
            onStarted(
                HotspotResult(
                    success = true,
                    isLocalOnlyHotspot = false,
                    hostIp = Protocol.getPrimaryLocalIp(),
                    fallbackNote = "Izin Wi-Fi/Lokasi belum diberikan. Mode cadangan aktif — nyalakan Hotspot manual.",
                ),
            )
        } catch (e: Exception) {
            onStarted(
                HotspotResult(
                    success = true,
                    isLocalOnlyHotspot = false,
                    hostIp = Protocol.getPrimaryLocalIp(),
                    fallbackNote = "LocalOnlyHotspot tidak didukung perangkat (${e.javaClass.simpleName}). Gunakan Hotspot manual.",
                ),
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun extractCredentials(res: WifiManager.LocalOnlyHotspotReservation): Pair<String, String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val softAp = res.softApConfiguration
            val ssid = softAp.ssid.orEmpty()
            val psk = softAp.passphrase.orEmpty()
            ssid to psk
        } else {
            val config = res.wifiConfiguration
            val ssid = config?.SSID.orEmpty().trim('"')
            val psk = config?.preSharedKey.orEmpty().trim('"')
            ssid to psk
        }
    }

    fun stopHotspot() {
        runCatching { reservation?.close() }
        reservation = null
    }
}
