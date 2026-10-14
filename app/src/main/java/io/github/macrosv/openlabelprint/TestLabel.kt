/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/**
 * Draws the Test print label: the app's name, the date, and a border one
 * dot wide.
 *
 * The border is the point of the label. It runs along the very first and
 * last dots of the print head, so a user can see at a glance that the whole
 * printable width reaches the paper and that nothing is cropped or shifted.
 */
object TestLabel {

    /**
     * @param widthDots the printer's printable width; the label fills it.
     * @param dpi the printer's resolution, so the text is the same physical
     *   size on any printer.
     */
    fun draw(widthDots: Int, dpi: Int, title: String, date: String): Bitmap {
        val height = (dpi * 3 / 4).coerceAtLeast(64)
        val bitmap = Bitmap.createBitmap(widthDots, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        // Hairline (width 0) without antialiasing is exactly one pixel, so
        // the border is exactly one dot.
        val border = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 0f
            isAntiAlias = false
        }
        canvas.drawRect(0f, 0f, (widthDots - 1).toFloat(), (height - 1).toFloat(), border)

        val margin = dpi / 10f
        val titlePaint = Paint().apply {
            color = Color.BLACK
            isAntiAlias = true
            textSize = dpi / 5f
            isFakeBoldText = true
        }
        val datePaint = Paint().apply {
            color = Color.BLACK
            isAntiAlias = true
            textSize = dpi / 8f
        }
        canvas.drawText(title, margin, margin + titlePaint.textSize, titlePaint)
        canvas.drawText(date, margin, margin + titlePaint.textSize + margin / 2 + datePaint.textSize, datePaint)
        return bitmap
    }
}
