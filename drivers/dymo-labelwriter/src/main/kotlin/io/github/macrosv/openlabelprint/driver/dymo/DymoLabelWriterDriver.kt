/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 *
 * The wire protocol encoded by [DymoLabelWriterDriver.encode] is adapted
 * from DYMO's dymo-cups-drivers source (LabelWriterDriver.cpp),
 * Copyright (C) 2008 Sanford L.P. See NOTICE at the repository root.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver.dymo

import io.github.macrosv.openlabelprint.driver.LabelPrinterDriver
import io.github.macrosv.openlabelprint.driver.Media
import io.github.macrosv.openlabelprint.driver.MonochromeImage
import io.github.macrosv.openlabelprint.driver.UsbId
import java.io.ByteArrayOutputStream

/**
 * Driver for the DYMO LabelWriter 450.
 *
 * This is the GPL-2.0 code that used to live inside Lotkeeper as
 * `DymoRasterEncoder.kt`, moved out so Lotkeeper itself need not carry the
 * GPL obligation (design note, decisions 1 and 2, 2026-10-14). The PDF
 * rendering that file did is gone: a client now hands over rows already
 * thresholded to black and white, so this module only turns those rows into
 * the printer's wire bytes — exactly the bytes the old encoder produced for
 * the same rows, proven byte for byte by this module's tests.
 */
object DymoLabelWriterDriver : LabelPrinterDriver {

    override val id: String = "dymo-labelwriter-450"
    override val displayName: String = "DYMO LabelWriter 450"
    override val usbIds: Set<UsbId> = setOf(UsbId(0x0922, 0x0020))
    override val dpi: Int = 300

    /** 84 bytes × 8 bits = the exact width of the LabelWriter 450 print head. */
    override val printableWidthDots: Int = 672

    /**
     * The 450 is a continuous-media printer; Lotkeeper's receipt is the only
     * stock exercised so far, so it is the one entry here (and therefore the
     * default, per [LabelPrinterDriver.media]).
     */
    override val media: List<Media> = listOf(
        Media(id = "receipt-2-25in", name = "Receipt, 2.25 in", widthMm = 57, lengthMm = Media.CONTINUOUS),
    )

    private const val BYTES_PER_ROW = 84 // printableWidthDots / 8

    // Protocol byte constants.
    private const val ESC: Byte = 0x1B
    private const val SYN: Byte = 0x16

    override fun encode(label: MonochromeImage, media: Media): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(startDocBytes())
        // StartPage: label length 0xFFFF = continuous (variable length).
        output.write(byteArrayOf(ESC, 'L'.code.toByte(), 0xFF.toByte(), 0xFF.toByte()))
        encodeRows(label, output)
        // EndPage: form feed / eject.
        output.write(byteArrayOf(ESC, 'E'.code.toByte()))
        return output.toByteArray()
    }

    /**
     * 156 × ESC, the DYMO CUPS source's own status probe: the printer answers
     * with a status block this interface does not yet parse (driver-api's
     * [LabelPrinterDriver.probeBytes] doc comment).
     */
    override fun probeBytes(): ByteArray = ByteArray(156) { ESC }

    /** Builds the StartDoc command sequence. */
    private fun startDocBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(156) { ESC })                           // reset
        out.write(byteArrayOf(ESC, 'Q'.code.toByte(), 0x00, 0x00))  // line tab = 0
        out.write(byteArrayOf(ESC, 'B'.code.toByte(), 0x00))        // dot tab = 0
        out.write(byteArrayOf(ESC, 'h'.code.toByte()))              // quality = text
        out.write(byteArrayOf(ESC, 'e'.code.toByte()))              // density = normal
        return out.toByteArray()
    }

    /** Encodes every row of [label] into [output] using the Dymo wire protocol. */
    private fun encodeRows(label: MonochromeImage, output: ByteArrayOutputStream) {
        var emptyLines = 0
        var lastBytesPerLine = -1 // sentinel — triggers ESC D on the first data row

        for (y in 0 until label.height) {
            val row = wireRow(label, y)

            if (row.all { it == 0.toByte() }) {
                emptyLines++
            } else {
                // Flush any accumulated blank lines before this data row.
                if (emptyLines > 0) {
                    flushSkipLines(emptyLines, output)
                    emptyLines = 0
                }

                // ESC D n — set bytes-per-line (only when it changes; stays 84 here).
                if (lastBytesPerLine != BYTES_PER_ROW) {
                    output.write(byteArrayOf(ESC, 'D'.code.toByte(), BYTES_PER_ROW.toByte()))
                    lastBytesPerLine = BYTES_PER_ROW
                }

                // ESC B 0 — dot tab (left margin offset; always 0 for full-width rows).
                output.write(byteArrayOf(ESC, 'B'.code.toByte(), 0x00))

                // SYN + 84 bytes of raster data.
                output.write(SYN.toInt())
                output.write(row)
            }
        }
        // Blank rows at the bottom are fed, not dropped. The CUPS driver this
        // adapts dropped them, so a receipt ended right at its last line of
        // text; the image is the label, and its bottom margin is the app's
        // to choose (user, 2026-11-11: about 1/4" below the footer).
        if (emptyLines > 0) flushSkipLines(emptyLines, output)
    }

    /** Emits ESC f 0x01 n commands to skip [count] blank lines (batched ≤ 255 each). */
    private fun flushSkipLines(count: Int, output: ByteArrayOutputStream) {
        var remaining = count
        while (remaining > 0) {
            val batch = minOf(remaining, 255)
            output.write(byteArrayOf(ESC, 'f'.code.toByte(), 0x01, batch.toByte()))
            remaining -= batch
        }
    }

    /**
     * Row [y] of [label] as the printer's fixed [BYTES_PER_ROW]-byte line:
     * [MonochromeImage] already left-aligns and pads a narrower image's row
     * with white bits up to its own [MonochromeImage.bytesPerRow], so this
     * only extends that row with further white (zero) bytes out to the print
     * head's full width.
     */
    private fun wireRow(label: MonochromeImage, y: Int): ByteArray {
        val row = ByteArray(BYTES_PER_ROW) // zero-initialised = all white
        val source = label.rows[y]
        source.copyInto(row, destinationOffset = 0, startIndex = 0, endIndex = minOf(source.size, BYTES_PER_ROW))
        return row
    }
}
