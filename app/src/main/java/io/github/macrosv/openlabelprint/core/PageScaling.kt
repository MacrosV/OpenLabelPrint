/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.LabelPrinterDriver
import io.github.macrosv.openlabelprint.driver.Media
import java.math.BigDecimal
import kotlin.math.roundToInt

/** The size, in printer dots, that one page of a system print job is drawn at. */
data class LabelDots(val width: Int, val height: Int)

/**
 * How a page from Android's Print dialog becomes a label.
 *
 * The page's width maps to the printer's whole printable width, keeping its
 * aspect ratio, and the page prints whole: its blank space prints too, so
 * the size picked in the dialog is the length of label that comes out
 * (coordinator, Sprint 124 decision 3, 2026-11-11).
 */
object PageScaling {

    /**
     * The dots a page of [pageWidth] × [pageHeight] fills, in any one unit
     * (PDF points in production), when its width is [printableWidthDots].
     * The height rounds to the nearest dot and is never less than one.
     *
     * @throws IllegalArgumentException if any size is not positive.
     */
    fun dotsFor(pageWidth: Int, pageHeight: Int, printableWidthDots: Int): LabelDots {
        require(pageWidth > 0 && pageHeight > 0) { "a page of $pageWidth × $pageHeight has nothing to print" }
        require(printableWidthDots > 0) { "a printer $printableWidthDots dots wide cannot print" }
        val height = (pageHeight.toDouble() * printableWidthDots / pageWidth).roundToInt().coerceAtLeast(1)
        return LabelDots(printableWidthDots, height)
    }
}

/**
 * One paper size the Print dialog offers for a printer, in the thousandths
 * of an inch Android's `PrintAttributes.MediaSize` takes.
 *
 * @property id unique among one printer's sizes; it comes back on the job.
 * @property mediaId the driver [Media] a job of this size prints on.
 * @property isDefault true for exactly one size of each printer.
 */
data class LabelSize(
    val id: String,
    val name: String,
    val widthMils: Int,
    val heightMils: Int,
    val mediaId: String,
    val isDefault: Boolean,
)

/**
 * The sizes the Print dialog offers for a driver's media.
 *
 * A die-cut medium is offered at its own size. A continuous roll has no
 * length of its own, so it is offered at 4, 6 and 11 inches, 4 being the
 * default: a short label, a half sheet and a letter-length page, which
 * covers most of what apps print (coordinator, Sprint 124 decision 4,
 * 2026-11-11). The dialog offers nothing else, so a job always arrives at
 * a size the driver can print.
 */
object LabelSizes {

    /** The lengths a continuous roll is offered at, the first being the default. */
    val CONTINUOUS_LENGTHS_INCHES: List<Int> = listOf(4, 6, 11)

    private const val MILS_PER_INCH = 1000
    private const val MM_PER_INCH = 25.4

    /** Every size for [driver]'s media, in its media's order; the first is the default. */
    fun of(driver: LabelPrinterDriver): List<LabelSize> =
        driver.media.flatMap(::sizesOf).mapIndexed { index, size -> size.copy(isDefault = index == 0) }

    /**
     * The driver medium a job of size [sizeId] prints on, or `null` when the
     * id is not one of [of]'s, which leaves the engine to use the default.
     */
    fun mediaIdFor(driver: LabelPrinterDriver, sizeId: String?): String? =
        of(driver).firstOrNull { it.id == sizeId }?.mediaId

    private fun sizesOf(media: Media): List<LabelSize> {
        val widthMils = millimetresToMils(media.widthMm)
        if (!media.isContinuous) {
            return listOf(LabelSize(media.id, media.name, widthMils, millimetresToMils(media.lengthMm), media.id, false))
        }
        return CONTINUOUS_LENGTHS_INCHES.map { inches ->
            LabelSize(
                id = "${media.id}@${inches}in",
                name = "${kindOf(media)} ${widthInches(media)} × $inches in",
                widthMils = widthMils,
                heightMils = inches * MILS_PER_INCH,
                mediaId = media.id,
                isDefault = false,
            )
        }
    }

    private fun millimetresToMils(mm: Int): Int = (mm * MILS_PER_INCH / MM_PER_INCH).roundToInt()

    /**
     * The roll's width to the nearest eighth of an inch, as label stock is
     * sold: 57 mm reads as 2.25, not 2.244.
     */
    private fun widthInches(media: Media): String {
        val eighths = (media.widthMm / MM_PER_INCH * 8).roundToInt()
        return BigDecimal(eighths).divide(BigDecimal(8)).stripTrailingZeros().toPlainString()
    }

    /**
     * The medium's name without the width it may already state after a
     * comma ("Receipt, 2.25 in" reads as "Receipt"), since the size's name
     * states the width itself.
     */
    private fun kindOf(media: Media): String = media.name.substringBefore(',').trim()
}
