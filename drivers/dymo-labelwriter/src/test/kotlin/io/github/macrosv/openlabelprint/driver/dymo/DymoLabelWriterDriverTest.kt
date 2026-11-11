/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver.dymo

import io.github.macrosv.openlabelprint.driver.MonochromeImage
import io.github.macrosv.openlabelprint.driver.UsbId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Pins [DymoLabelWriterDriver.encode] to the exact bytes
 * `DymoRasterEncoder.kt` (Lotkeeper, pre-move) produced for the same rows,
 * so moving the code out of Lotkeeper changed nothing a printer can see.
 */
class DymoLabelWriterDriverTest {

    private val media = DymoLabelWriterDriver.media.first()

    private fun blankRow(bytesPerRow: Int = 84) = ByteArray(bytesPerRow)

    /** A row with one black pixel — enough to make it non-blank. */
    private fun dataRow(bytesPerRow: Int = 84): ByteArray {
        val row = ByteArray(bytesPerRow)
        row[0] = 0x80.toByte()
        return row
    }

    @Test
    fun encodesStartDocBlanksAndDataRowsByteForByte() {
        val rows = listOf(blankRow()) +
            listOf(dataRow()) +
            List(300) { blankRow() } +
            listOf(dataRow()) +
            listOf(blankRow())
        val label = MonochromeImage(width = 672, height = rows.size, bytesPerRow = 84, rows = rows)

        val actual = DymoLabelWriterDriver.encode(label, media)

        val expected = ByteArrayOutputStream().apply {
            // StartDoc: 156 × ESC, then the tail (line tab, dot tab, quality, density).
            write(ByteArray(156) { 0x1B })
            write(byteArrayOf(0x1B, 'Q'.code.toByte(), 0x00, 0x00))
            write(byteArrayOf(0x1B, 'B'.code.toByte(), 0x00))
            write(byteArrayOf(0x1B, 'h'.code.toByte()))
            write(byteArrayOf(0x1B, 'e'.code.toByte()))
            // StartPage: continuous media.
            write(byteArrayOf(0x1B, 'L'.code.toByte(), 0xFF.toByte(), 0xFF.toByte()))
            // Row 0: one leading blank line.
            write(byteArrayOf(0x1B, 'f'.code.toByte(), 0x01, 1))
            // Row 1: the first data row — ESC D 84 once, then ESC B 0, SYN, 84 bytes.
            write(byteArrayOf(0x1B, 'D'.code.toByte(), 84))
            write(byteArrayOf(0x1B, 'B'.code.toByte(), 0x00))
            write(0x16)
            write(dataRow())
            // Rows 2..301: 300 blank lines, split 255 + 45 (ESC D not repeated).
            write(byteArrayOf(0x1B, 'f'.code.toByte(), 0x01, 255.toByte()))
            write(byteArrayOf(0x1B, 'f'.code.toByte(), 0x01, 45))
            // Row 302: the second data row.
            write(byteArrayOf(0x1B, 'B'.code.toByte(), 0x00))
            write(0x16)
            write(dataRow())
            // Row 303: the trailing blank row is fed, so the bottom margin prints.
            write(byteArrayOf(0x1B, 'f'.code.toByte(), 0x01, 1))
            // EndPage: form feed / eject.
            write(byteArrayOf(0x1B, 'E'.code.toByte()))
        }.toByteArray()

        assertArrayEquals(expected, actual)
    }

    @Test
    fun padsAnImageNarrowerThanThePrintHeadWithWhiteOnTheRight() {
        val row = ByteArray(2)
        row[0] = 0xFF.toByte() // the leftmost 8 of 16 pixels are black
        val label = MonochromeImage(width = 16, height = 1, bytesPerRow = 2, rows = listOf(row))

        val actual = DymoLabelWriterDriver.encode(label, media)

        val synIndex = actual.indexOfFirst { it == 0x16.toByte() }
        assertTrue("the data row's SYN marker must be present", synIndex >= 0)
        val raster = actual.copyOfRange(synIndex + 1, synIndex + 1 + 84)

        assertEquals("the image's own byte is unchanged", 0xFF.toByte(), raster[0])
        assertTrue(
            "every byte past the image's own 2 is padding and must stay white",
            raster.drop(1).all { it == 0.toByte() },
        )
    }

    @Test
    fun probeBytesIs156Escapes() {
        val probe = DymoLabelWriterDriver.probeBytes()
        assertEquals(156, probe?.size)
        assertTrue(probe!!.all { it == 0x1B.toByte() })
    }

    @Test
    fun describesTheLabelWriter450() {
        assertEquals("dymo-labelwriter-450", DymoLabelWriterDriver.id)
        assertEquals(setOf(UsbId(0x0922, 0x0020)), DymoLabelWriterDriver.usbIds)
        assertEquals(300, DymoLabelWriterDriver.dpi)
        assertEquals(672, DymoLabelWriterDriver.printableWidthDots)
        assertEquals(1, DymoLabelWriterDriver.media.size)
        assertTrue(DymoLabelWriterDriver.media.first().isContinuous)
    }
}
