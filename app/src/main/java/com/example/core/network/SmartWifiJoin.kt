package com.example.core.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.InetAddress

/**
 * An explicitly invited exact AP, using the Android confirmation dialog.
 * The request belongs to this session and is released on STOP; never bind the process.
 */
class SmartWifiJoin(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var serial = 0
    var network: Network? = null
        private set

    @SuppressLint("MissingPermission")
    fun request(ssid: String, psk: String, hostIp: String, onReady: (Network) -> Unit, onFailure: (String) -> Unit) {
        close()
        if (Build.VERSION.SDK_INT < 29 || !SmartInvitePolicy.validWifi(ssid, psk)) {
            onFailure("Pilih Wi-Fi undangan secara manual, lalu pindai QR kembali.")
            return
        }
        val ticket = serial
        val request = runCatching {
            val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).setWpa2Passphrase(psk).build()
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(spec).build()
        }.getOrElse { onFailure("Undangan Wi-Fi tidak didukung HP ini. Gabung manual dan scan ulang."); return }
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var delivered = false
            override fun onAvailable(net: Network) = Unit
            override fun onLinkPropertiesChanged(net: Network, properties: LinkProperties) {
                if (ticket != serial || delivered || !matchesHost(properties, hostIp)) return
                delivered = true
                network = net
                main.removeCallbacksAndMessages(null)
                onReady(net)
            }
            override fun onUnavailable() {
                if (ticket != serial) return
                close()
                onFailure("Wi-Fi undangan tidak tersedia atau izin ditolak. Pilih Wi-Fi manual / scan QR ulang.")
            }
            override fun onLost(net: Network) {
                if (ticket != serial || network != net) return
                network = null
                close()
                onFailure("Wi-Fi undangan terputus. Scan QR ulang jika Android belum tersambung kembali.")
            }
        }
        callback = cb
        runCatching {
            manager.requestNetwork(request, cb, main, 30000)
            main.postDelayed({
                if (ticket == serial && network == null) {
                    close()
                    onFailure("Waktu koneksi Wi-Fi habis. Silakan coba lagi.")
                }
            }, 32000)
        }.onFailure {
            close()
            onFailure("Android memerlukan izin Wi-Fi/Lokasi. Aktifkan izin, lalu scan ulang.")
        }
    }
    fun hasRoute(net: Network, hostIp: String): Boolean =
        runCatching { manager.getLinkProperties(net)?.let { matchesHost(it, hostIp) } == true }.getOrDefault(false)

    private fun matchesHost(properties: LinkProperties, hostIp: String): Boolean {
        if (!SmartInvitePolicy.validAddress(hostIp)) return false
        val target = runCatching { InetAddress.getByName(hostIp).address }.getOrNull() ?: return false
        return target.size == 4 && properties.linkAddresses.any {
            val bytes = (it.address as? Inet4Address)?.address ?: return@any false
            val bits = it.prefixLength
            bits in 1..32 && (0 until bits).all { bit ->
                val mask = 1 shl (7 - bit % 8)
                (bytes[bit / 8].toInt() and mask) == (target[bit / 8].toInt() and mask)
            }
        }
    }
    fun close() {
        serial++
        main.removeCallbacksAndMessages(null)
        callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
        callback = null
        network = null
    }
}
