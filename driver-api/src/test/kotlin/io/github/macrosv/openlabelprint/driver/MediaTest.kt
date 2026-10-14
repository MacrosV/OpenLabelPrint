/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The protocol's `lengthMm` of 0 means continuous; [Media] says so by name. */
class MediaTest {

    @Test
    fun zeroLengthIsContinuous() {
        assertTrue(Media("roll57", "Continuous 57 mm", 57, Media.CONTINUOUS).isContinuous)
        assertFalse(Media("addr", "Address 28 × 89 mm", 28, 89).isContinuous)
    }

    /** A negative size is a driver bug, caught when the driver is built. */
    @Test(expected = IllegalArgumentException::class)
    fun negativeLengthIsRejected() {
        Media("bad", "Bad", 57, -1)
    }
}
