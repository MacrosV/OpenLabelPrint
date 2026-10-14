/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Monochrome] is the one place an image becomes black and white, so every
 * driver prints the same picture from the same PNG (design note, decision 8,
 * 2026-10-14). These tests pin the threshold Lotkeeper's encoder used before
 * printing moved here, and the bit layout every driver reads.
 */
class MonochromeTest {

    /**
     * Luminance below 128 is black and 128 or above is white, the threshold
     * Lotkeeper's encoder used, so a receipt prints as it did before.
     */
    @Test
    fun luminanceBelow128IsBlack() {
        val image = Monochrome.fromLuminance(4, 1) { x, _ -> intArrayOf(0, 127, 128, 255)[x] }

        assertTrue("luminance 0 is black", image.isBlack(0, 0))
        assertTrue("luminance 127 is the lightest black", image.isBlack(1, 0))
        assertFalse("luminance 128 is the darkest white", image.isBlack(2, 0))
        assertFalse("luminance 255 is white", image.isBlack(3, 0))
    }

    /**
     * The leftmost pixel is bit 7 of the first byte and 1 means black, the
     * layout LabelWriter-style raster rows use, so a driver can send rows
     * as they are.
     */
    @Test
    fun rowsArePackedMostSignificantBitFirst() {
        // Black at x = 0, 2 and 7: 1010_0001.
        val black = setOf(0, 2, 7)
        val image = Monochrome.fromLuminance(8, 1) { x, _ -> if (x in black) 0 else 255 }

        assertEquals("eight pixels fit one byte", 1, image.bytesPerRow)
        assertArrayEquals(
            "bit 7 is the leftmost pixel, 1 is black",
            byteArrayOf(0b1010_0001.toByte()),
            image.rows[0],
        )
    }

    /**
     * A width that is not a multiple of 8 rounds up to whole bytes, and the
     * padding bits past the right edge are white, so a driver never prints a
     * stray black dot beyond the image.
     */
    @Test
    fun widthNotAMultipleOfEightPadsWithWhite() {
        val image = Monochrome.fromLuminance(10, 2) { _, _ -> 0 }

        assertEquals("ten pixels need two bytes", 2, image.bytesPerRow)
        assertEquals("one byte array per row", 2, image.rows.size)
        for (row in image.rows) {
            assertArrayEquals(
                "ten black pixels then six white padding bits",
                byteArrayOf(0xFF.toByte(), 0b1100_0000.toByte()),
                row,
            )
        }
    }

    /** Each row is computed from its own y, not copied from the first. */
    @Test
    fun eachRowReadsItsOwnLine() {
        val image = Monochrome.fromLuminance(1, 3) { _, y -> if (y == 1) 0 else 255 }

        assertFalse(image.isBlack(0, 0))
        assertTrue("only the middle row is black", image.isBlack(0, 1))
        assertFalse(image.isBlack(0, 2))
    }

    /**
     * Rec. 601 weights green most and blue least, so pure green is dark
     * enough to print and pure blue is too; this is the formula Lotkeeper's
     * encoder used.
     */
    @Test
    fun luminanceOfUsesRec601Weights() {
        assertEquals("black", 0, Monochrome.luminanceOf(0xFF000000.toInt()))
        assertEquals("white", 255, Monochrome.luminanceOf(0xFFFFFFFF.toInt()))
        assertEquals("pure red: 0.299 × 255", 76, Monochrome.luminanceOf(0xFFFF0000.toInt()))
        assertEquals("pure green: 0.587 × 255", 149, Monochrome.luminanceOf(0xFF00FF00.toInt()))
        assertEquals("pure blue: 0.114 × 255", 29, Monochrome.luminanceOf(0xFF0000FF.toInt()))
    }

    /**
     * A transparent pixel is white, so a PNG drawn on a clear background
     * prints only its ink rather than a black rectangle.
     */
    @Test
    fun transparentPixelsAreWhite() {
        assertEquals("transparent black", 255, Monochrome.luminanceOf(0x00000000))
        assertEquals("half-transparent black sits near mid-grey", 127, Monochrome.luminanceOf(0x80000000.toInt()))
    }

    /** An image with no pixels cannot be a label. */
    @Test(expected = IllegalArgumentException::class)
    fun emptyImageIsRejected() {
        Monochrome.fromLuminance(0, 5) { _, _ -> 0 }
    }
}
