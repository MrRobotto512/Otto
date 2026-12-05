package com.cardash.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OttoSayTest {
    @Test fun `the route reply seen on the tablet is put in plain words`() {
        val raw = "Route started to LongHorn Steakhouse (12609 US Highway 290 E). DISTANCE = 2.4 miles. DRIVING TIME = 10 minutes. (When telling the driver, keep each number with its own unit: 2.4 miles is the distance, 10 minutes is the time.) The driving time includes 3 minutes of traffic delay. Gas for it is about \$0.52 (an estimate)."
        assertEquals("Route started to LongHorn Steakhouse (12609 US Highway 290 E). It is 2.4 miles, about 10 minutes. The driving time includes 3 minutes of traffic delay. Gas for it is about \$0.52 (an estimate).", OttoSay.plain(raw))
    }
    @Test fun `whole-number distances and hours survive`() =
        assertEquals("It is 212 miles, about 3 hours 5 minutes.", OttoSay.plain("DISTANCE = 212 miles. DRIVING TIME = 3 hours 5 minutes. (When telling the driver, keep each number with its own unit: 212 miles is the distance, 3 hours 5 minutes is the time.)"))
    @Test fun `a warning keeps its words and loses the stage direction`() {
        val p = OttoSay.plain("Route started to Waco. WARNING: the fuel left is estimated at about 40 miles of range, which may not cover this trip. Tell the driver.")
        assertEquals("Route started to Waco. Warning: the fuel left is estimated at about 40 miles of range, which may not cover this trip.", p)
    }
    @Test fun `labels in capitals are lowered, short names are left alone`() {
        val p = OttoSay.plain("LAST SEVEN DAYS in the Armada: 4 drives, DISTANCE = 61 miles, ENGINE TIME = 2 h 10 min of which 20 min stopped. WARNINGS: Coolant high. Near HEB on US 290 in TX.")
        assertEquals("Last seven days in the Armada: 4 drives, distance 61 miles, engine time 2 h 10 min of which 20 min stopped. Warnings: Coolant high. Near HEB on US 290 in TX.", p)
    }
    @Test fun `ordinary sentences are untouched`() {
        val s = "Starting route to Dairy Queen. It is 1.9 miles away, about a 7-minute drive. Want to hear deals for Dairy Queen?"
        assertEquals(s, OttoSay.plain(s)); assertFalse(OttoSay.plain(s).contains("  "))
    }
}
