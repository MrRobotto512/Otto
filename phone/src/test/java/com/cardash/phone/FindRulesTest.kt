package com.cardash.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindRulesTest {
    @Test fun `only the phone's own private network is searched`() {
        val n = FindRules.neighbours("192.168.43.1")
        assertEquals(253, n.size); assertFalse("192.168.43.1" in n); assertTrue("192.168.43.2" in n); assertTrue("192.168.43.254" in n); assertFalse("192.168.43.255" in n)
        assertEquals(253, FindRules.neighbours("10.0.0.7").size); assertEquals(253, FindRules.neighbours("172.20.10.1").size)
        // a mobile-data or public address is never searched
        for (out in listOf("8.8.8.8", "100.64.1.2", "172.32.0.1", "192.169.1.1", "", "abc", "1.2.3", "300.1.1.1")) assertEquals(out, 0, FindRules.neighbours(out).size)
        assertEquals("Otto-0123456789abcdef", FindRules.serviceName("0123456789abcdef"))
    }

    @Test fun `mobile data is never searched, and the search slows down behind the screen`() {
        for (yes in listOf("wlan0", "wlan1", "swlan0", "ap0", "softap0", "wl0")) assertTrue(yes, FindRules.wifiLike(yes))
        for (no in listOf("rmnet_data0", "rmnet0", "ccmni1", "v4-rmnet_data2", "lo", "dummy0", "tun0", "eth0", "p2p0", "")) assertFalse(no, FindRules.wifiLike(no))
        assertTrue(FindRules.retryMs(true) < FindRules.retryMs(false)); assertTrue(FindRules.SWEEP_MS >= 60_000)
    }
}
