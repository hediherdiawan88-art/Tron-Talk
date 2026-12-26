package com.example.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.example.domain.DiscoveredHost
import com.example.domain.HotspotInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Inet4Address
import java.net.SocketTimeoutException

/**
 * Dual offline discovery engine:
 * 1) Android NsdManager (mDNS) for _trontalk._udp.
 * 2) Direct UDP broadcast beacon (port 45677) for hotspots that block mDNS.
 */
class LocalDiscovery(private val context: Context) {

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var scanJob: Job? = null
    @Volatile private var scanGeneration = 0

    private val serviceType = "_trontalk._udp."

    fun registerHostService(roomName: String, controlPort: Int) {
        unregisterHostService()
        val info = NsdServiceInfo().apply {
            serviceName = "TronTalk-${roomName.take(16)}"
            serviceType = this@LocalDiscovery.serviceType
            port = controlPort
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching {
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun unregisterHostService() {
        registrationListener?.let { listener ->
            runCatching { nsdManager.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun startScanning(
        onHostFound: (DiscoveredHost) -> Unit,
        onFinished: () -> Unit,
    ) {
        stopScanning()
        val generation = scanGeneration
        acquireMulticastLock()
        val found: (DiscoveredHost) -> Unit = { host -> if (generation == scanGeneration) onHostFound(host) }
        startNsdDiscovery(found)
        scanJob = scope.launch {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val networks = runCatching { cm.allNetworks.filter { net ->
                val cap = cm.getNetworkCapabilities(net)
                cap != null && (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                    !cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }.take(3) }.getOrDefault(emptyList())
            val jobs = networks.map { net -> launch { runUdpBroadcastDiscovery(net, found) } }
            delay(4000)
            jobs.forEach { it.cancel() }
            if (generation == scanGeneration) {
                stopScanning()
                onFinished()
            }
        }
    }

    private fun startNsdDiscovery(onHostFound: (DiscoveredHost) -> Unit) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("trontalk")) return
                runCatching {
                    @Suppress("DEPRECATION")
                    nsdManager.resolveService(
                        service,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val hostIp = info.host?.hostAddress ?: return
                                onHostFound(
                                    DiscoveredHost(
                                        id = "$hostIp:${info.port}",
                                        name = info.serviceName.removePrefix("TronTalk-"),
                                        ip = hostIp,
                                        controlPort = info.port,
                                        audioPort = HotspotInfo.DEFAULT_AUDIO_PORT,
                                        memberCount = 1,
                                        source = "mDNS",
                                    ),
                                )
                            }
                        },
                    )
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private suspend fun CoroutineScope.runUdpBroadcastDiscovery(
        network: Network,
        onHostFound: (DiscoveredHost) -> Unit,
    ) {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                network.bindSocket(this)
                broadcast = true
                soTimeout = 450
            }
            val payload = Protocol.DISCOVER_REQUEST.toByteArray(Charsets.UTF_8)
            val targets = buildBroadcastTargets(network)
            val recvBuf = ByteArray(1024)
            val endTime = System.currentTimeMillis() + 3600L

            while (isActive && System.currentTimeMillis() < endTime) {
                for (ip in targets) {
                    runCatching {
                        val addr = InetAddress.getByName(ip)
                        socket.send(
                            DatagramPacket(payload, payload.size, addr, HotspotInfo.DEFAULT_DISCOVERY_PORT),
                        )
                    }
                }
                val listenUntil = System.currentTimeMillis() + 900L
                while (isActive && System.currentTimeMillis() < listenUntil) {
                    try {
                        val pkt = DatagramPacket(recvBuf, recvBuf.size)
                        socket.receive(pkt)
                        val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        if (text.startsWith(Protocol.DISCOVER_REPLY_PREFIX)) {
                            val parts = text.removePrefix(Protocol.DISCOVER_REPLY_PREFIX).split("|")
                            if (parts.size >= 4) {
                                val hostIp = pkt.address.hostAddress ?: continue
                                val name = parts[0]
                                val cp = parts[1].toIntOrNull() ?: HotspotInfo.DEFAULT_CONTROL_PORT
                                val ap = parts[2].toIntOrNull() ?: HotspotInfo.DEFAULT_AUDIO_PORT
                                val count = parts[3].toIntOrNull() ?: 1
                                onHostFound(
                                    DiscoveredHost(
                                        id = "$hostIp:$cp",
                                        name = name,
                                        ip = hostIp,
                                        controlPort = cp,
                                        audioPort = ap,
                                        memberCount = count,
                                        source = "UDP LAN",
                                    ),
                                )
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // continue listening window
                    }
                }
                delay(150L)
            }
        } catch (_: Exception) {
            // network unavailable
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun buildBroadcastTargets(network: Network): List<String> {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val props = cm.getLinkProperties(network) ?: return emptyList()
        val list = mutableListOf("255.255.255.255")
        props.linkAddresses.forEach { link ->
            val ip = (link.address as? Inet4Address)?.address ?: return@forEach
            val bits = link.prefixLength
            if (bits !in 1..30) return@forEach
            val broadcast = ip.copyOf()
            for (bit in bits until 32) {
                val idx = bit / 8
                broadcast[idx] = (broadcast[idx].toInt() or (1 shl (7 - bit % 8))).toByte()
            }
            list.add(InetAddress.getByAddress(broadcast).hostAddress.orEmpty())
        }
        props.routes.filter { it.isDefaultRoute }.mapNotNull { (it.gateway as? Inet4Address)?.hostAddress }
            .filter { SmartInvitePolicy.validAddress(it) }.forEach { list.add(it) }
        return list.filter { it.isNotBlank() }.distinct()
    }

    fun stopScanning() {
        scanGeneration++
        scanJob?.cancel()
        scanJob = null
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        releaseMulticastLock()
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                multicastLock = wifiManager.createMulticastLock("TronTalkNsd").apply {
                    setReferenceCounted(false)
                }
            }
            multicastLock?.acquire()
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
    }

    fun release() {
        stopScanning()
        unregisterHostService()
    }
}
