package com.example

import com.example.core.hybrid.HybridMode
import com.example.core.hybrid.HybridPolicy
import org.junit.Assert.*
import org.junit.Test

class HybridPolicyTest {
    @Test fun fallbackRequiresExplicitOptInAndValidatedInternet() {
        assertTrue(HybridPolicy.shouldFallback(HybridMode.AUTO, true, true, false))
        assertFalse(HybridPolicy.shouldFallback(HybridMode.LOCAL_ONLY, true, true, false))
        assertFalse(HybridPolicy.shouldFallback(HybridMode.AUTO, false, true, false))
        assertFalse(HybridPolicy.shouldFallback(HybridMode.AUTO, true, false, false))
        assertFalse(HybridPolicy.shouldFallback(HybridMode.AUTO, true, true, true))
    }
}
