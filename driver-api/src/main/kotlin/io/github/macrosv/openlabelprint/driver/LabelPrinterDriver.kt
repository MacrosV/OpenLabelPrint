/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

/**
 * What every printer driver implements: rows in, printer bytes out.
 *
 * A new printer is a new module that implements this interface, so the
 * interface stays as small as a driver can be: it describes the printer and
 * encodes one label, and knows nothing of Android, USB transfers, the print
 * service or the protocol (the user, 2026-10-14, wants anyone to be able to
 * write a driver by copying a template). The app owns the USB connection and
 * writes whatever bytes [encode] returns to the printer's bulk OUT endpoint.
 *
 * Implementations must be stateless between calls, since the app may encode
 * on any thread and keeps one instance for the life of the process.
 */
interface LabelPrinterDriver {

    /**
     * Stable and unique across drivers, lower-case with hyphens, such as
     * "dymo-labelwriter". Reported to clients as the printer's `driverId`.
     */
    val id: String

    /** A name for the user, such as "DYMO LabelWriter 450". */
    val displayName: String

    /** The USB devices this driver handles. Never empty. */
    val usbIds: Set<UsbId>

    /** The print head's resolution in dots per inch. */
    val dpi: Int

    /**
     * The widest [MonochromeImage.width], in dots, this printer can print.
     * The service rejects wider images before calling [encode], so [encode]
     * may rely on `label.width <= printableWidthDots`.
     */
    val printableWidthDots: Int

    /** The media this printer takes. Never empty; the first is the default. */
    val media: List<Media>

    /**
     * The complete byte stream that prints [label] once on [media], from
     * any reset the printer needs through to feeding or cutting the label.
     * The app sends it as is and calls this again for each copy.
     *
     * @param label left-aligned, at most [printableWidthDots] wide.
     * @param media one of [LabelPrinterDriver.media].
     */
    fun encode(label: MonochromeImage, media: Media): ByteArray

    /**
     * Bytes that ask the printer for its status, written before a job so the
     * app can report a printer that is out of labels, or `null` when this
     * printer has no such request. Reading and interpreting the reply is
     * left to a later version of this interface.
     */
    fun probeBytes(): ByteArray?
}
