package com.omegas.prohub.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbPoliciesTest {
    @Test
    fun `somente a identidade USB Omegas e aceita`() {
        assertTrue(OmegasUsbIdentity.matches(0x10C4, 0xEA60))
        assertFalse(OmegasUsbIdentity.matches(0x10C4, 0x0001))
        assertFalse(OmegasUsbIdentity.matches(0x1A86, 0x7523))
        assertFalse(OmegasUsbIdentity.matches(0x0403, 0x6001))
        assertFalse(OmegasUsbIdentity.matches(0x067B, 0x2303))
    }
}
