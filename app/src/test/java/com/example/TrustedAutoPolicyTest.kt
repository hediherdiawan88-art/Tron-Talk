package com.example

import com.example.core.crypto.RoomCrypto
import com.example.core.hybrid.TrustedAutoPolicy
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TrustedAutoPolicyTest {
    @Test fun onlyExplicitForegroundOrApprovedServiceAndIdleCanReconnect() {
        assertTrue(TrustedAutoPolicy.mayWork(true, true, false, true, true))
        assertTrue(TrustedAutoPolicy.mayWork(true, false, true, true, true))
        assertFalse(TrustedAutoPolicy.mayWork(false, true, true, true, true))
        assertFalse(TrustedAutoPolicy.mayWork(true, false, false, true, true))
        assertFalse(TrustedAutoPolicy.mayWork(true, true, true, false, true))
        assertFalse(TrustedAutoPolicy.mayWork(true, true, true, true, false))
    }

    @Test fun backoffNeverExceedsOneMinute() {
        assertEquals(3000L, TrustedAutoPolicy.retryDelayMs(0))
        assertEquals(6000L, TrustedAutoPolicy.retryDelayMs(1))
        assertEquals(60000L, TrustedAutoPolicy.retryDelayMs(99))
    }

    @Test fun boundedRelayAttemptsRequireUpstreamAndPermission() {
        assertTrue(TrustedAutoPolicy.relayAllowed(0, true, true))
        assertTrue(TrustedAutoPolicy.relayAllowed(1, true, true))
        assertFalse(TrustedAutoPolicy.relayAllowed(2, true, true))
        assertFalse(TrustedAutoPolicy.relayAllowed(0, false, true))
        assertFalse(TrustedAutoPolicy.relayAllowed(0, true, false))
    }

    @Test fun proofPinsExactRunningRootAndFreshJoinNonce() {
        val root = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        val nonce = RoomCrypto.generateNonceHex()
        val clientNonce = RoomCrypto.generateNonceHex()
        val code = "ROOM812"
        val proof = RoomCrypto.hostProof(code, root, nonce, clientNonce, "client-1")
        assertTrue(RoomCrypto.verifyHostProof(code, root, nonce, proof, clientNonce, "client-1"))
        assertFalse(RoomCrypto.verifyHostProof(code, root, nonce, proof, RoomCrypto.generateNonceHex(), "client-1"))
        assertFalse(RoomCrypto.verifyHostProof(code, other, nonce, proof, clientNonce, "client-1"))
        assertFalse(RoomCrypto.verifyHostProof("WRONG", root, nonce, proof, clientNonce, "client-1"))
        assertFalse(RoomCrypto.verifyHostProof(code, root, nonce, proof, clientNonce, "client-2"))
        assertFalse(TrustedAutoPolicy.sameRoot(root, other, true))
        assertFalse(TrustedAutoPolicy.sameRoot(root, root, false))
        assertTrue(TrustedAutoPolicy.sameRoot(root, root, true))
    }
}
