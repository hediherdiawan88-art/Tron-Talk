package com.example.core.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0

    private fun networkInterfaces(includeWifi: Boolean): Set<String> = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.mapNotNull { network ->
            val cap = cm.getNetworkCapabilities(network)
            val wifi = cap?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            if (includeWifi || !wifi) cm.getLinkProperties(network)?.interfaceName else null
        }.toSet()
    }.getOrDefault(emptySet())

    fun manualHotspot(): HotspotResult {
        val address = LocalAddressSelector.hotspot(Protocol.interfaceAddresses(), emptySet(), networkInterfaces(true), true, ConnectedLanNetworks.unsafeIps(context))
        return HotspotResult(success = address != null, hostIp = address?.ip.orEmpty(),
            fallbackNote = if (address == null) "Alamat hotspot belum terdeteksi. Nyalakan hotspot manual, atau gunakan Host pada Wi-Fi sekarang." else "Hotspot manual aktif; anggota masuk ke SSID hotspot HP ini.")
    }

    @SuppressLint("MissingPermission")
    fun startHotspot(
        onStarted: (HotspotResult) -> Unit,
    ) {
        stopHotspot()
        val epoch = generation
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onStarted(manualHotspot())
            return
        }
        val before = Protocol.interfaceAddresses().toSet()
        val upstream = networkInterfaces(true)
        val upstreamIps = ConnectedLanNetworks.ips(context).toSet()
        var delivered = false
        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                if (epoch != generation) { res.close(); return }
                reservation = res
                val (ssid, pass) = extractCredentials(res)
                fun poll(attempt: Int) {
                    if (epoch != generation || reservation !== res) return
                    val address = LocalAddressSelector.hotspot(
                        Protocol.interfaceAddresses(), before, upstream.intersect(networkInterfaces(true)) + networkInterfaces(false), false,
                        ConnectedLanNetworks.unsafeIps(context) + upstreamIps.intersect(ConnectedLanNetworks.ips(context).toSet()))
                    if (address != null) {
                        delivered = true
                        onStarted(HotspotResult(true, true, ssid, pass, address.ip))
                    } else if (attempt < 20) {
                        handler.postDelayed({ poll(attempt + 1) }, 400L)
                    } else {
                        stopHotspot()
                        onStarted(HotspotResult(false, fallbackNote =
                            "IP hotspot belum ditemukan. Nyalakan hotspot manual atau gunakan Host pada Wi-Fi sekarang."))
                    }
                }
                handler.postDelayed({ poll(0) }, 400L)
            }

            override fun onStopped() {
                if (epoch == generation) {
                    reservation = null
                    if (!delivered) onStarted(HotspotResult(false, fallbackNote = "Hotspot dihentikan Android sebelum IP siap."))
                }
            }

            override fun onFailed(reason: Int) {
                val reasonText = when (reason) {
                    ERROR_NO_CHANNEL -> "Channel Wi-Fi sibuk"
                    ERROR_GENERIC -> "Gagal memulai hotspot lokal"
                    ERROR_INCOMPATIBLE_MODE -> "Mode Wi-Fi tidak kompatibel (matikan hotspot/tethering lain)"
                    ERROR_TETHERING_DISALLOWED -> "Hotspot dibatasi sistem"
                    else -> "Error #$reason"
                }
                if (epoch != generation) return
                val manual = manualHotspot()
                onStarted(manual.copy(fallbackNote = "$reasonText. " + manual.fallbackNote.orEmpty()))
            }
        }

        try {
            wifiManager.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            if (epoch == generation) onStarted(manualHotspot())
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
        generation++
        handler.removeCallbacksAndMessages(null)
        runCatching { reservation?.close() }
        reservation = null
    }
}
