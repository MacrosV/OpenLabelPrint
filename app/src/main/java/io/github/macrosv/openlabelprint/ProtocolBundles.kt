/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.os.Bundle
import io.github.macrosv.openlabelprint.core.PrintOptions
import io.github.macrosv.openlabelprint.core.PrintResult
import io.github.macrosv.openlabelprint.core.Printer
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.MediaKeys
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.OptionKeys
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.PrinterKeys
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.PrinterListKeys
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.ResultKeys

// Translation between the protocol's Bundles and the engine's types, kept
// here and kept dumb so that every decision lives in the engine, where the
// JVM tests reach it; a Bundle cannot be built in a plain JVM test.

private fun versioned(): Bundle =
    Bundle().apply { putInt(OpenLabelPrintContract.KEY_PROTOCOL_VERSION, OpenLabelPrintContract.PROTOCOL_VERSION) }

/** The Bundle `listPrinters` returns. `printers` is present even when empty. */
fun printersBundle(printers: List<Printer>): Bundle = versioned().apply {
    putParcelableArrayList(PrinterListKeys.PRINTERS, ArrayList(printers.map(::printerBundle)))
}

private fun printerBundle(printer: Printer): Bundle = versioned().apply {
    val driver = printer.driver
    putString(PrinterKeys.ID, printer.id)
    putString(PrinterKeys.NAME, printer.name)
    putString(PrinterKeys.DRIVER_ID, driver.id)
    putBoolean(PrinterKeys.CONNECTED, true)
    putInt(PrinterKeys.DPI, driver.dpi)
    putInt(PrinterKeys.PRINTABLE_WIDTH_DOTS, driver.printableWidthDots)
    putParcelableArrayList(
        PrinterKeys.MEDIA,
        ArrayList(
            driver.media.map { media ->
                versioned().apply {
                    putString(MediaKeys.ID, media.id)
                    putString(MediaKeys.NAME, media.name)
                    putInt(MediaKeys.WIDTH_MM, media.widthMm)
                    putInt(MediaKeys.LENGTH_MM, media.lengthMm)
                }
            },
        ),
    )
}

/** Reads a client's options, ignoring keys it does not know. A null Bundle means all defaults. */
fun printOptionsOf(bundle: Bundle?): PrintOptions {
    if (bundle == null) return PrintOptions()
    val copies = if (bundle.containsKey(OptionKeys.COPIES)) bundle.getInt(OptionKeys.COPIES) else null
    return PrintOptions.of(
        printerId = bundle.getString(OptionKeys.PRINTER_ID),
        mediaId = bundle.getString(OptionKeys.MEDIA_ID),
        copies = copies,
        jobName = bundle.getString(OptionKeys.JOB_NAME),
    )
}

/** The Bundle passed to `onResult`. */
fun resultBundle(result: PrintResult): Bundle = versioned().apply {
    putString(ResultKeys.STATUS, result.status)
    result.message?.let { putString(ResultKeys.MESSAGE, it) }
}
