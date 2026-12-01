package com.omegas.prohub.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdProtocolTest {
    @Test
    fun discoversOnlyPidsAdvertisedByTheirSupportPages() {
        val firstPage = ObdProtocol.bitmap(0, "41 00 00 10 00 01>")!!

        assertTrue(ObdProtocol.supports(firstPage, 0x0C))
        assertTrue(ObdProtocol.supports(firstPage, 0x20))
        assertFalse(ObdProtocol.supports(firstPage, 0x0D))
        assertTrue(ObdProtocol.canDiscover(0x20, mapOf(0 to firstPage)))
        assertFalse(ObdProtocol.canDiscover(0x40, mapOf(0 to firstPage, 0x20 to 0L)))
        assertNull(ObdProtocol.bitmap(0, "NO DATA>"))
    }

    @Test
    fun decodesLiveSignalsAndFuelReferences() {
        assertEquals(1726.0, ObdProtocol.decode(ObdPid.RPM, "7E8 04 41 0C 1A F8>")!!, 0.0)
        assertEquals(65.0, ObdProtocol.decode(ObdPid.SPEED, "41 0D 41>")!!, 0.0)
        assertEquals(-25.0, ObdProtocol.decode(ObdPid.STFT, "41 06 60>")!!, 0.0)
        assertEquals(25.0, ObdProtocol.decode(ObdPid.LTFT, "41 07 A0>")!!, 0.0)
        assertEquals(100.0, ObdProtocol.decode(ObdPid.ETHANOL_PERCENT, "41 52 FF>")!!, 0.0)
        assertEquals(25.0, ObdProtocol.decode(ObdPid.FUEL_RATE, "41 5E 01 F4>")!!, 0.0)
        assertNotNull(ObdProtocol.decode(ObdPid.FUEL_SYSTEM, "41 03 02 00>"))
        assertNull(ObdProtocol.decode(ObdPid.RPM, "NO DATA>"))
    }
}
