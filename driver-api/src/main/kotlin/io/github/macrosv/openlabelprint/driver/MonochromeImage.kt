/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

/**
 * One label's worth of black-and-white rows, MSB-first, 1 = black.
 *
 * Row `y` is `rows[y]`; pixel `x` of it is bit `7 - x % 8` of byte `x / 8`,
 * so the leftmost pixel is the high bit of the first byte. That is the order
 * LabelWriter-style printers take a raster line in, so a driver can often
 * send a row unchanged. Bits past [width] are padding and are 0 (white) when
 * the image comes from [Monochrome.fromLuminance].
 *
 * The image is left-aligned: column 0 is the print head's first dot. A
 * driver never scales or crops it; the service rejects an image wider than
 * the printer instead (design note, decision 8, 2026-10-14).
 *
 * The constructor copies [rows], and [rows] hands out the image's own
 * arrays; a driver reads them and must not write to them.
 *
 * Not a data class, because arrays compare by identity and a generated
 * `equals` would mislead.
 *
 * @property width pixels per row, at least 1.
 * @property height rows, at least 1.
 * @property bytesPerRow bytes in every row; at least `ceil(width / 8)`, and
 *   larger when a driver wants rows padded to its print head's width.
 * @throws IllegalArgumentException if the rows do not match the dimensions.
 */
class MonochromeImage(
    val width: Int,
    val height: Int,
    val bytesPerRow: Int,
    rows: List<ByteArray>,
) {
    val rows: List<ByteArray> = rows.map { it.copyOf() }

    init {
        require(width > 0 && height > 0) { "an image of $width × $height pixels has nothing to print" }
        require(bytesPerRow * 8 >= width) { "$bytesPerRow bytes per row cannot hold $width pixels" }
        require(this.rows.size == height) { "${this.rows.size} rows for an image $height rows high" }
        this.rows.forEachIndexed { y, row ->
            require(row.size == bytesPerRow) { "row $y has ${row.size} bytes, not $bytesPerRow" }
        }
    }

    /** Whether the pixel at ([x], [y]) is black. */
    fun isBlack(x: Int, y: Int): Boolean {
        require(x in 0 until width && y in 0 until height) { "($x, $y) is outside $width × $height" }
        return (rows[y][x / 8].toInt() and (0x80 ushr (x % 8))) != 0
    }
}
