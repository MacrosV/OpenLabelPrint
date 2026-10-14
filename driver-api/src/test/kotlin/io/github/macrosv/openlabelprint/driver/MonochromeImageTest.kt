/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A [MonochromeImage] whose rows disagree with its dimensions would make a
 * driver read past a row or print garbage, so it refuses to exist.
 */
class MonochromeImageTest {

    /** The row count must equal the height. */
    @Test(expected = IllegalArgumentException::class)
    fun rejectsWrongRowCount() {
        MonochromeImage(8, 2, 1, listOf(ByteArray(1)))
    }

    /** Every row must be exactly bytesPerRow long. */
    @Test(expected = IllegalArgumentException::class)
    fun rejectsRowOfWrongLength() {
        MonochromeImage(8, 2, 1, listOf(ByteArray(1), ByteArray(2)))
    }

    /** bytesPerRow must hold every pixel of the width. */
    @Test(expected = IllegalArgumentException::class)
    fun rejectsTooFewBytesPerRow() {
        MonochromeImage(9, 1, 1, listOf(ByteArray(1)))
    }

    /**
     * A driver may pad rows to its print head's byte width, so bytesPerRow
     * larger than the width needs is allowed.
     */
    @Test
    fun allowsWiderRowsThanTheWidthNeeds() {
        val image = MonochromeImage(9, 1, 4, listOf(ByteArray(4)))
        assertEquals(4, image.bytesPerRow)
    }

    /**
     * The image copies its rows, so a caller changing its arrays afterwards
     * cannot change a label already handed to a driver.
     */
    @Test
    fun rowsAreCopiedOnConstruction() {
        val row = byteArrayOf(0)
        val image = MonochromeImage(8, 1, 1, listOf(row))
        row[0] = 0xFF.toByte()
        assertEquals("a later change to the caller's array is not seen", 0.toByte(), image.rows[0][0])
    }
}
