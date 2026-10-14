/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.LabelPrinterDriver
import io.github.macrosv.openlabelprint.driver.UsbId

/**
 * The drivers this build of the app carries, and which of them handles a
 * given USB device.
 *
 * The list is passed in rather than written here so that tests can register
 * a fake driver, and so that the one production list lives in a single place
 * ([io.github.macrosv.openlabelprint.INSTALLED_DRIVERS]) that a new driver's
 * pull request edits (the user, 2026-10-14, wants drivers as modules in one
 * repo).
 *
 * @throws IllegalArgumentException if two drivers share an id or claim the
 *   same USB device, since the app could then not say which one prints.
 */
class DriverRegistry(val drivers: List<LabelPrinterDriver>) {

    private val byUsbId: Map<UsbId, LabelPrinterDriver>

    init {
        val ids = drivers.map { it.id }
        require(ids.size == ids.toSet().size) { "two drivers share an id: $ids" }
        val claims = HashMap<UsbId, LabelPrinterDriver>()
        for (driver in drivers) {
            for (usbId in driver.usbIds) {
                val earlier = claims.put(usbId, driver)
                require(earlier == null) { "$usbId is claimed by both ${earlier?.id} and ${driver.id}" }
            }
        }
        byUsbId = claims
    }

    /** The driver for the device [usbId], or `null` when no driver handles it. */
    fun driverFor(usbId: UsbId): LabelPrinterDriver? = byUsbId[usbId]

    /** Every USB device some driver handles; the USB device filter must list them all. */
    val allUsbIds: Set<UsbId> get() = byUsbId.keys
}
