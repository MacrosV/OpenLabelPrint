/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

/**
 * Turns a picture into the black-and-white rows a [LabelPrinterDriver]
 * encodes.
 *
 * The conversion lives here, once, rather than in each driver so that every
 * printer prints the same picture from the same PNG, and so a client knows
 * exactly what its grey pixels will become (design note, decision 8,
 * 2026-10-14). The threshold and the Rec. 601 weights are the ones
 * Lotkeeper's own encoder used, so receipts print as they did before
 * printing moved to OpenLabelPrint.
 */
object Monochrome {

    /** Luminance below this is black; this value and above are white. */
    const val BLACK_BELOW: Int = 128

    /**
     * The Rec. 601 luminance, 0 (black) to 255 (white), of one ARGB pixel
     * as `android.graphics.Bitmap.getPixel` returns it.
     *
     * The pixel is composited over white first, so a fully transparent pixel
     * is white whatever colour it carries: the paper is white, and a PNG drawn
     * on a clear background should print only its ink.
     */
    fun luminanceOf(argb: Int): Int {
        val alpha = (argb ushr 24) and 0xFF
        val red = (argb shr 16) and 0xFF
        val green = (argb shr 8) and 0xFF
        val blue = argb and 0xFF
        // Truncating, not rounding, matches Lotkeeper's encoder exactly at
        // the threshold.
        val opaque = (0.299 * red + 0.587 * green + 0.114 * blue).toInt()
        return (opaque * alpha + 255 * (255 - alpha)) / 255
    }

    /**
     * Thresholds a picture into a [MonochromeImage] of exactly [width] ×
     * [height] pixels, with rows packed to the fewest whole bytes.
     *
     * Taking a luminance function rather than an Android `Bitmap` keeps this
     * module free of Android, so drivers and their tests run on a plain JVM;
     * the app passes `{ x, y -> luminanceOf(bitmap.getPixel(x, y)) }`.
     *
     * @param luminance 0 (black) to 255 (white) for the pixel at (x, y),
     *   called once per pixel with x in `0 until width` and y in
     *   `0 until height`.
     * @throws IllegalArgumentException if either dimension is not positive.
     */
    fun fromLuminance(width: Int, height: Int, luminance: (x: Int, y: Int) -> Int): MonochromeImage {
        require(width > 0 && height > 0) { "an image of $width × $height pixels has nothing to print" }
        val bytesPerRow = (width + 7) / 8
        val rows = List(height) { y ->
            val row = ByteArray(bytesPerRow) // zero = white, so padding bits stay white
            for (x in 0 until width) {
                if (luminance(x, y) < BLACK_BELOW) {
                    val byteIndex = x / 8
                    row[byteIndex] = (row[byteIndex].toInt() or (0x80 ushr (x % 8))).toByte()
                }
            }
            row
        }
        return MonochromeImage(width, height, bytesPerRow, rows)
    }
}
