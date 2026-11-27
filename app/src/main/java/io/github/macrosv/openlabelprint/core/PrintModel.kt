/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.LabelPrinterDriver
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract

/**
 * An attached device that a registered driver handles.
 *
 * Only attached printers are listed: the app keeps no memory of printers
 * it has seen, so every printer it reports is connected.
 */
data class Printer(val device: AttachedDevice, val driver: LabelPrinterDriver) {
    /** Built from the device's USB address, so it is stable for as long as it stays plugged in. */
    val id: String get() = idFor(device.key)

    /** What the printer calls itself, falling back to the driver's name. */
    val name: String get() = device.productName?.takeIf { it.isNotBlank() } ?: driver.displayName

    companion object {
        /** The [id] of the printer on the device [deviceKey], for a caller that knows only the device. */
        fun idFor(deviceKey: String): String = "usb:$deviceKey"
    }
}

/**
 * A print's options, already defaulted the way PROTOCOL.md says, so the
 * engine never has to ask what an absent key means.
 */
data class PrintOptions(
    val printerId: String? = null,
    val mediaId: String? = null,
    val copies: Int = OpenLabelPrintContract.OptionKeys.DEFAULT_COPIES,
    val jobName: String? = null,
) {
    companion object {
        /**
         * Applies the protocol's defaults: a copy count below 1 counts as 1,
         * and a blank printer or media id counts as absent.
         */
        fun of(printerId: String?, mediaId: String?, copies: Int?, jobName: String?): PrintOptions =
            PrintOptions(
                printerId = printerId?.takeIf { it.isNotBlank() },
                mediaId = mediaId?.takeIf { it.isNotBlank() },
                copies = (copies ?: OpenLabelPrintContract.OptionKeys.DEFAULT_COPIES).coerceAtLeast(1),
                jobName = jobName,
            )
    }
}

/** What a print came to: one of [OpenLabelPrintContract.Status] and a line for a log. */
data class PrintResult(val status: String, val message: String? = null) {
    val isOk: Boolean get() = status == OpenLabelPrintContract.Status.OK
}

/** Who asked for a print, which decides whether the allow-once rule applies. */
sealed interface Caller {
    /** OpenLabelPrint's own screen, printing its test label. Always allowed. */
    data object ThisApp : Caller

    /**
     * A job from Android's Print dialog. Always allowed: Android hands a job
     * to a print service only after the user picked the printer and pressed
     * Print, and asking again would be noise (coordinator, Sprint 124
     * decision 1, 2026-11-11). It skips the allowed-apps check and nothing
     * else, so the queue limit and every other status still apply.
     */
    data object SystemPrint : Caller

    /**
     * Another app, known by every package that shares its Linux uid, because
     * a uid is all Binder tells us and several packages may share one.
     */
    data class OtherApp(val packages: List<String>) : Caller
}

/** Where an accepted job has got to, as the job list shows it (Sprint 142 decision 1). */
enum class JobStage {
    /** Queued behind another job. Cancelling it removes it at once. */
    WAITING,

    /** Reading its picture and looking for the printer. */
    FINDING_PRINTER,

    /** Held on Android's USB permission prompt until the user answers it. */
    WAITING_FOR_USB_PERMISSION,

    /** Sending bytes to the printer. Cancelling it may leave a label part-printed. */
    PRINTING,
}

/**
 * One job the engine has accepted and not finished, as [PrintEngine.jobs]
 * snapshots it. It is all the screen knows of a job, so the engine needs
 * nothing from Android to show one (Sprint 142 decision 1).
 */
data class PrintJobInfo(
    /** What [PrintEngine.cancel] takes. Unique for the life of the process. */
    val id: Long,
    /** Who sent it: an app's label, "Print menu" or "Test print". */
    val source: String,
    /** The client's job name, or `null` when it gave none. */
    val name: String?,
    /** When the engine accepted it, on the engine's clock. */
    val acceptedAtMillis: Long,
    /** How long it had been in the engine when the snapshot was taken. */
    val elapsedMillis: Long,
    val stage: JobStage,
)
