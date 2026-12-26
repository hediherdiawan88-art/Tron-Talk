package com.example

import com.example.core.network.LocalAddressSelector
import com.example.core.network.LocalAddressSelector.Address
import org.junit.Assert.*
import org.junit.Test

class HotspotAddressTest {
    private val cell = Address("rmnet_data0", "10.140.19.238")
    private val sta = Address("wlan0", "192.168.1.74")

    @Test fun cellularNotSelectedEvenIfOnlyPrivateIp() {
        assertNull(LocalAddressSelector.hotspot(listOf(cell), emptySet(), emptySet(), false))
        assertTrue(LocalAddressSelector.local(listOf(cell)).isEmpty())
    }
    @Test fun concurrentWifiCellularAndDynamicHotspot() {
        val ap = Address("wlan1", "192.168.43.27")
        assertEquals(ap, LocalAddressSelector.hotspot(listOf(cell,sta,ap), setOf(cell,sta), setOf("rmnet_data0","wlan0"), false))
    }
    @Test fun waitWhenApAddressNotYetAvailable() {
        assertNull(LocalAddressSelector.hotspot(listOf(cell,sta), setOf(cell,sta), setOf("wlan0"), false))
    }
    @Test fun manualSelectsReal10SubnetNotCellular() {
        val ap = Address("ap0","10.10.7.1")
        assertEquals(ap, LocalAddressSelector.hotspot(listOf(cell,sta,ap), emptySet(), setOf("wlan0"), true))
    }
    @Test fun ambiguityDoesNotGuess() {
        assertNull(LocalAddressSelector.hotspot(listOf(Address("wlan1","192.168.43.1"), Address("wlan2","192.168.44.1")), emptySet(), emptySet(), true))
    }
    @Test fun vpnAndWanExcluded() {
        assertTrue(LocalAddressSelector.local(listOf(Address("tun0","10.1.2.1"), Address("ccmni0","192.168.1.1"))).isEmpty())
    }
}
