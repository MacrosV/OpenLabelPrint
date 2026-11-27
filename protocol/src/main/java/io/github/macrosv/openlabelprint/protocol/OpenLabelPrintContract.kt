/*
 * Copyright 2026 macrosv
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy
 * of the License in protocol/LICENSE or at
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 */
package io.github.macrosv.openlabelprint.protocol

/**
 * Every string and number that OpenLabelPrint and its clients agree on.
 *
 * The two sides are built separately and talk only through
 * [IOpenLabelPrint], so these values are the whole of the agreement. They
 * are named once here and never change meaning: a new capability arrives as
 * a new key or a new status, never as a new meaning for an old one (design
 * note, decision 6, 2026-10-14). That is also why a reader ignores keys it
 * does not know, and why a client treats a status it does not know as a
 * failure. PROTOCOL.md walks through how a client uses them.
 *
 * This file is Apache-2.0 and refers to nothing outside the Android
 * platform, so any app may copy it, whatever its own licence.
 */
object OpenLabelPrintContract {

    /**
     * The protocol version this copy of the contract describes. Sent as
     * [KEY_PROTOCOL_VERSION] in every Bundle either side builds, and returned
     * by [IOpenLabelPrint.protocolVersion].
     */
    const val PROTOCOL_VERSION: Int = 1

    /**
     * The service action a client binds to. A client finds the package that
     * answers it with `PackageManager.queryIntentServices`, then binds with an
     * explicit intent naming that package, since Android refuses implicit
     * service intents.
     */
    const val ACTION_BIND_PRINT_SERVICE: String =
        "io.github.macrosv.openlabelprint.action.BIND_PRINT_SERVICE"

    /**
     * The activity action that asks the user to allow the calling app to print
     * without asking again.
     *
     * A client starts it for a result, with the intent's package set to the
     * service's package, after a print answered [Status.NOT_ALLOWED]. It must
     * be started for a result because that is how the activity learns, from
     * `Activity.getCallingPackage`, which app is asking; a plain
     * `startActivity` leaves it no trustworthy caller to record. It finishes
     * with `Activity.RESULT_OK` when the user allows the app, and
     * `Activity.RESULT_CANCELED` when the user refuses or backs out.
     *
     * The client is in the foreground when it starts this, so Android lets
     * the activity appear; the service, running in the background, could not
     * start it itself (design note, decision 7, 2026-10-14).
     */
    const val ACTION_REQUEST_ACCESS: String =
        "io.github.macrosv.openlabelprint.action.REQUEST_ACCESS"

    /**
     * An Int in every Bundle either side sends: the [PROTOCOL_VERSION] of the
     * sender. A receiver uses it to know which keys the sender could have
     * known about, never to reject the Bundle.
     */
    const val KEY_PROTOCOL_VERSION: String = "protocolVersion"

    /** Keys of the Bundle that [IOpenLabelPrint.listPrinters] returns. */
    object PrinterListKeys {
        /**
         * `ArrayList<Bundle>`, one Bundle per printer the service knows about,
         * connected or not, each keyed by [PrinterKeys]. Empty, never absent,
         * when there are none.
         */
        const val PRINTERS: String = "printers"
    }

    /** Keys of one printer's Bundle inside [PrinterListKeys.PRINTERS]. */
    object PrinterKeys {
        /**
         * String. Identifies this printer to [OptionKeys.PRINTER_ID]. Stable
         * for as long as the same printer stays plugged in; a client may
         * remember it but must cope with it vanishing.
         */
        const val ID: String = "id"

        /** String. A name to show the user, such as "LabelWriter 450". */
        const val NAME: String = "name"

        /**
         * String. Which driver module handles this printer, such as
         * "acme-thermal". For display and diagnosis; a client should not
         * change its behaviour by driver.
         */
        const val DRIVER_ID: String = "driverId"

        /**
         * Boolean. True when the printer is attached now and a print could
         * reach it. A printer that is listed but not connected answers
         * [Status.NO_PRINTER] if chosen.
         */
        const val CONNECTED: String = "connected"

        /**
         * Int. The print head's resolution in dots per inch. A client
         * rasterises at `min(dpi, printableWidthDots ÷ page width in inches)`
         * (design note, decision 8, 2026-10-14).
         */
        const val DPI: String = "dpi"

        /**
         * Int. The widest image, in pixels, this printer accepts. The service
         * answers [Status.BAD_IMAGE] rather than crop a wider one, so a client
         * never relies on cropping (design note, decision 8, 2026-10-14).
         */
        const val PRINTABLE_WIDTH_DOTS: String = "printableWidthDots"

        /**
         * `ArrayList<Bundle>`, the media this printer can print on, each keyed
         * by [MediaKeys]. The first entry is the default used when a print
         * names no [OptionKeys.MEDIA_ID].
         */
        const val MEDIA: String = "media"
    }

    /** Keys of one medium's Bundle inside [PrinterKeys.MEDIA]. */
    object MediaKeys {
        /** String. Identifies this medium to [OptionKeys.MEDIA_ID]. */
        const val ID: String = "id"

        /** String. A name to show the user, such as "Continuous 57 mm". */
        const val NAME: String = "name"

        /** Int. The medium's width in whole millimetres. */
        const val WIDTH_MM: String = "widthMm"

        /**
         * Int. The length of one label in whole millimetres, or
         * [CONTINUOUS_LENGTH_MM] for a continuous roll that is cut or torn to
         * the length of each image.
         */
        const val LENGTH_MM: String = "lengthMm"

        /** The [LENGTH_MM] of a continuous roll. */
        const val CONTINUOUS_LENGTH_MM: Int = 0
    }

    /**
     * Keys of the options Bundle passed to [IOpenLabelPrint.print]. Every key
     * but [KEY_PROTOCOL_VERSION] is optional, so an empty Bundle prints one
     * copy on the default printer and medium.
     */
    object OptionKeys {
        /**
         * String, optional. The [PrinterKeys.ID] to print on. When absent the
         * service uses its first connected printer. An unknown or
         * disconnected printer answers [Status.NO_PRINTER].
         */
        const val PRINTER_ID: String = "printerId"

        /**
         * String, optional. The [MediaKeys.ID] to print on. When absent, or
         * when the printer does not list it, the service uses the printer's
         * first medium: a medium the client cannot name is no reason to fail
         * a print, in keeping with ignoring what is not understood.
         */
        const val MEDIA_ID: String = "mediaId"

        /**
         * Int, optional, default [DEFAULT_COPIES]. How many times to print the
         * image. A value below 1 is treated as 1.
         */
        const val COPIES: String = "copies"

        /**
         * String, optional. A short description of the job for the service's
         * own log and notification, such as "Receipt 1042". Never printed.
         */
        const val JOB_NAME: String = "jobName"

        /** The number of copies when [COPIES] is absent. */
        const val DEFAULT_COPIES: Int = 1
    }

    /** Keys of the result Bundle passed to [IPrintCallback.onResult]. */
    object ResultKeys {
        /** String, always present. One of [Status], or a later status. */
        const val STATUS: String = "status"

        /**
         * String, optional. Detail for a person reading a log or an error
         * message, in English. A client must not parse it; the [STATUS]
         * alone decides what happens next.
         */
        const val MESSAGE: String = "message"
    }

    /**
     * The values of [ResultKeys.STATUS]. Only [OK] is success; a client treats
     * every other value, including one it does not recognise, as a failure.
     */
    object Status {
        /** Every copy of the label was sent to the printer in full. */
        const val OK: String = "OK"

        /**
         * The calling app has not been allowed to print, or the user refused
         * it. Nothing was printed. The client may start
         * [ACTION_REQUEST_ACCESS] once and, if that returns RESULT_OK, retry
         * the print once (design note, decision 7, 2026-10-14).
         */
        const val NOT_ALLOWED: String = "NOT_ALLOWED"

        /**
         * No printer was available: none is connected, or the
         * [OptionKeys.PRINTER_ID] given is unknown or not connected. Nothing
         * was printed.
         */
        const val NO_PRINTER: String = "NO_PRINTER"

        /**
         * A printer is attached, but Android's permission to use that USB
         * device was refused or has not been granted. Nothing was printed.
         * Opening OpenLabelPrint with the printer attached lets the user
         * grant it.
         */
        const val USB_PERMISSION_DENIED: String = "USB_PERMISSION_DENIED"

        /**
         * The image could not be used: the file descriptor did not hold a
         * PNG that decodes, the image was empty, or it was wider than the
         * printer's [PrinterKeys.PRINTABLE_WIDTH_DOTS]. Nothing was printed.
         * Retrying the same image will fail the same way.
         */
        const val BAD_IMAGE: String = "BAD_IMAGE"

        /**
         * The printer or the USB transfer failed part-way, such as when the
         * printer is out of labels or was unplugged mid-job. Some of the
         * label may have printed. [ResultKeys.MESSAGE] says what happened.
         */
        const val PRINTER_ERROR: String = "PRINTER_ERROR"

        /**
         * The chosen printer is printing another job and the service did not
         * queue this one. Nothing was printed; the client may retry later.
         */
        const val BUSY: String = "BUSY"

        /**
         * The job was cancelled in OpenLabelPrint, from its list of print
         * jobs or from Android's print notification, before it finished. A
         * job cancelled while it waited printed nothing; one cancelled while
         * printing stops between chunks and may have printed part of a
         * label. [ResultKeys.MESSAGE] says which. The user asked for it, so a
         * client need not offer a retry, though it may.
         *
         * Added within version 1 by accretion: a client that predates it
         * treats it, like any status it does not know, as a failure
         * (coordinator, Sprint 142 decision 3, 2026-11-27).
         */
        const val CANCELLED: String = "CANCELLED"

        /** Every status protocol version 1 defines, for recognising a known one. */
        val ALL: List<String> = listOf(
            OK,
            NOT_ALLOWED,
            NO_PRINTER,
            USB_PERMISSION_DENIED,
            BAD_IMAGE,
            PRINTER_ERROR,
            BUSY,
            CANCELLED,
        )
    }
}
