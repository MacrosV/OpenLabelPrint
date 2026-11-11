/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.Media
import io.github.macrosv.openlabelprint.driver.dymo.DymoLabelWriterDriver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Sprint 124 decisions 3 and 4: a page from the Print dialog fills the
 * printer's width, and the dialog offers only sizes the driver can print.
 */
class PageScalingTest {

    /**
     * The acceptance criterion: a 2.25 × 4 in page (162 × 288 PDF points)
     * on the LabelWriter's 672 dots keeps its shape, 4 in at 298.7 dpi.
     */
    @Test
    fun aReceiptPageFourInchesLongMapsTo672DotsWide() {
        val dots = PageScaling.dotsFor(pageWidth = 162, pageHeight = 288, printableWidthDots = 672)
        assertEquals(LabelDots(672, 1195), dots)
    }

    /** A page wider than the head is scaled down, not cropped. */
    @Test
    fun aLetterPageIsScaledDownToTheHead() {
        assertEquals(LabelDots(672, 870), PageScaling.dotsFor(612, 792, 672))
    }

    /** A sliver of a page still prints one row rather than nothing. */
    @Test
    fun theHeightIsNeverZero() {
        assertEquals(LabelDots(672, 1), PageScaling.dotsFor(10_000, 1, 672))
    }

    @Test(expected = IllegalArgumentException::class)
    fun anEmptyPageIsRefused() {
        PageScaling.dotsFor(0, 288, 672)
    }

    /** The LabelWriter's one continuous roll is offered at 4, 6 and 11 in, 4 the default. */
    @Test
    fun aContinuousRollIsOfferedAtThreeLengths() {
        val sizes = LabelSizes.of(DymoLabelWriterDriver)
        assertEquals(
            listOf(
                LabelSize("receipt-2-25in@4in", "Receipt 2.25 × 4 in", 2244, 4000, "receipt-2-25in", true),
                LabelSize("receipt-2-25in@6in", "Receipt 2.25 × 6 in", 2244, 6000, "receipt-2-25in", false),
                LabelSize("receipt-2-25in@11in", "Receipt 2.25 × 11 in", 2244, 11000, "receipt-2-25in", false),
            ),
            sizes,
        )
    }

    /** A die-cut label is offered once, at its own size, and only the first size is the default. */
    @Test
    fun aDieCutLabelIsOfferedAtItsOwnSize() {
        val sizes = LabelSizes.of(FakeDriver())
        assertEquals(4, sizes.size)
        assertEquals(LabelSize("small", "Small 25 × 25 mm", 984, 984, "small", false), sizes.last())
        assertEquals("only one default", listOf(true, false, false, false), sizes.map { it.isDefault })
    }

    /** A medium whose name states no width after a comma keeps its whole name. */
    @Test
    fun aNameWithoutACommaIsKeptWhole() {
        val driver = object : io.github.macrosv.openlabelprint.driver.LabelPrinterDriver by FakeDriver() {
            override val media = listOf(Media("roll", "Continuous", 62, Media.CONTINUOUS))
        }
        assertEquals("Continuous 2.5 × 4 in", LabelSizes.of(driver).first().name)
    }

    /** The size picked in the dialog names the driver medium, and an unknown one leaves the default. */
    @Test
    fun aSizeMapsBackToItsMedium() {
        val driver = FakeDriver()
        assertEquals("roll", LabelSizes.mediaIdFor(driver, "roll@6in"))
        assertEquals("small", LabelSizes.mediaIdFor(driver, "small"))
        assertNull(LabelSizes.mediaIdFor(driver, "ISO_A4"))
        assertNull(LabelSizes.mediaIdFor(driver, null))
    }
}
