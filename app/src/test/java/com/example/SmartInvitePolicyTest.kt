package com.example
import com.example.core.network.SmartInvitePolicy
import org.junit.Assert.*
import org.junit.Test
class SmartInvitePolicyTest {
    @Test fun privateOnly() {
        for (ip in listOf("192.168.50.20","10.1.2.3","172.16.0.1","169.254.10.3")) assertTrue(SmartInvitePolicy.validAddress(ip))
        for (ip in listOf("8.8.8.8","example.com","127.0.0.1","192.168.1.999","192.168.1.-1")) assertFalse(SmartInvitePolicy.validAddress(ip))
    }
    @Test fun codeBounded() {
        assertTrue(SmartInvitePolicy.validRoomCode("ABC123"))
        assertFalse(SmartInvitePolicy.validRoomCode("")); assertFalse(SmartInvitePolicy.validRoomCode("123456789")); assertFalse(SmartInvitePolicy.validRoomCode("test!"))
    }
    @Test fun exactWifiValidated() {
        assertTrue(SmartInvitePolicy.validWifi("AndroidShare_123","Secret123"))
        assertFalse(SmartInvitePolicy.validWifi("","secret123"))
        assertFalse(SmartInvitePolicy.validWifi("wifi","short"))
    }
    @Test fun wifiLimitsAndControlSymbols() {
        assertFalse(SmartInvitePolicy.validWifi("x".repeat(33),"secret123"))
        assertFalse(SmartInvitePolicy.validWifi("ssid","x".repeat(64)))
        assertFalse(SmartInvitePolicy.validWifi("ssid\n","secret123"))
    }
}
