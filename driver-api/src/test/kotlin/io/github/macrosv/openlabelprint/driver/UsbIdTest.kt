/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

import org.junit.Assert.assertEquals
import org.junit.Test

/** USB ids are 16-bit; one outside that range is a typo in a driver. */
class UsbIdTest {

    @Test(expected = IllegalArgumentException::class)
    fun rejectsVendorIdWiderThan16Bits() {
        UsbId(0x1_0000, 0x0020)
    }

    /** Printed as lsusb prints it, so a log line can be compared with lsusb. */
    @Test
    fun printsLikeLsusb() {
        assertEquals("0922:0020", UsbId(0x0922, 0x0020).toString())
    }
}
