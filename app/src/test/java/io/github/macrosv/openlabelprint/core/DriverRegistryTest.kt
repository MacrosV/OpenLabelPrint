/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.INSTALLED_DRIVERS
import io.github.macrosv.openlabelprint.driver.UsbId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Looking up drivers by USB id, and the manifest's filter keeping up with them. */
class DriverRegistryTest {

    @Test
    fun findsTheDriverThatClaimsADevice() {
        val a = FakeDriver(id = "a", usbIds = setOf(UsbId(1, 1), UsbId(1, 2)))
        val b = FakeDriver(id = "b", usbIds = setOf(UsbId(2, 1)))
        val registry = DriverRegistry(listOf(a, b))
        assertSame(a, registry.driverFor(UsbId(1, 2)))
        assertSame(b, registry.driverFor(UsbId(2, 1)))
        assertNull("a device no driver claims is not a printer", registry.driverFor(UsbId(9, 9)))
        assertEquals(setOf(UsbId(1, 1), UsbId(1, 2), UsbId(2, 1)), registry.allUsbIds)
    }

    /** Two drivers claiming one device would leave the app guessing which prints. */
    @Test(expected = IllegalArgumentException::class)
    fun refusesTwoDriversForOneDevice() {
        DriverRegistry(listOf(FakeDriver(id = "a"), FakeDriver(id = "b")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesTwoDriversWithOneId() {
        DriverRegistry(listOf(FakeDriver(id = "a", usbIds = setOf(UsbId(1, 1))), FakeDriver(id = "a", usbIds = setOf(UsbId(2, 2)))))
    }

    /**
     * Android only offers OpenLabelPrint for a plugged-in printer that
     * `usb_device_filter.xml` lists (design note, decision 9). The filter is
     * static XML, so this test keeps it in step with the drivers: adding a
     * driver without listing its ids fails here. Unit tests run with the
     * module directory as the working directory.
     */
    @Test
    fun theUsbFilterListsEveryInstalledDriversDevices() {
        val xml = File("src/main/res/xml/usb_device_filter.xml").readText()
        val listed = Regex("""vendor-id="(\d+)"\s+product-id="(\d+)"""")
            .findAll(xml)
            .map { UsbId(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
            .toSet()
        assertTrue("the filter's entries parse, so an empty result is not mistaken for a pass", listed.isNotEmpty())
        val missing = DriverRegistry(INSTALLED_DRIVERS).allUsbIds - listed
        assertTrue("usb_device_filter.xml does not list $missing", missing.isEmpty())
    }
}
