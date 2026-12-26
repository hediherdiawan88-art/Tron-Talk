package com.example
import com.example.core.network.LocalAddressSelector as Selector
import com.example.core.network.LocalAddressSelector.Address
import com.example.core.network.LocalAddressSelector.Connected
import org.junit.Assert.*
import org.junit.Test

class LanFirstPolicyTest {
    private val cell = Connected("wlan_alias", "10.23.45.91", false, false, true, false, true, true)
    private val wifi = Connected("wlan0", "192.168.50.20", true, false, false, false, false, true)
    @Test fun wifiPreferredEvenWhenCellularIsActive() {
        assertEquals(listOf("192.168.50.20"), Selector.connectedLan(listOf(cell,wifi)))
        assertEquals(setOf("10.23.45.91"), Selector.nonLanIps(listOf(cell,wifi)))
    }
    @Test fun hotspotNeverUsesCellularIpDisguisedByWifiInterface() {
        assertNull(Selector.hotspot(listOf(Address("wlan1",cell.ip)), emptySet(), emptySet(), false, Selector.nonLanIps(listOf(cell))))
    }
    @Test fun validTenSubnetWifiAllowed() {
        assertEquals(listOf("10.5.4.3"), Selector.connectedLan(listOf(wifi.copy(ip="10.5.4.3"))))
    }
    @Test fun vpnAndCellOnlyCannotHostLan() {
        assertTrue(Selector.connectedLan(listOf(cell, wifi.copy(vpn=true))).isEmpty())
    }
    @Test fun actualNewApCanUsePrivateTenSubnet() {
        val ap=Address("ap0","10.9.8.1")
        assertEquals(ap, Selector.hotspot(listOf(ap,Address("wlan1",cell.ip)),emptySet(),emptySet(),false,Selector.nonLanIps(listOf(cell))))
    }
}
