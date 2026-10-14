/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

/**
 * A USB vendor and product id pair that a driver claims.
 *
 * The app matches attached devices against every driver's ids to pick the
 * driver, and lists them all in its USB device filter so Android offers
 * OpenLabelPrint when a supported printer is plugged in (design note,
 * decision 9, 2026-10-14).
 *
 * @property vendorId the 16-bit USB vendor id, such as 0x0922 for DYMO.
 * @property productId the 16-bit USB product id.
 */
data class UsbId(val vendorId: Int, val productId: Int) {
    init {
        require(vendorId in 0..0xFFFF) { "vendor id $vendorId is not 16-bit" }
        require(productId in 0..0xFFFF) { "product id $productId is not 16-bit" }
    }

    override fun toString(): String = "%04x:%04x".format(vendorId, productId)
}
