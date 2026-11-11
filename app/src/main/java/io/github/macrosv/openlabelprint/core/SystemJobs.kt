/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.Status
import java.io.Closeable
import java.util.concurrent.atomic.AtomicReference

// The decisions behind Android's system print path, kept free of Android so
// they run as JVM tests; SystemPrintService only adapts them.

/**
 * A printer's id in Android's print system: its driver and its USB device,
 * so the Print dialog can tell two printers apart and the same printer keeps
 * its id while it stays plugged in (coordinator, Sprint 124 decision 5,
 * 2026-11-11).
 */
data class SystemPrinterId(val driverId: String, val deviceKey: String) {

    /** The string Android keeps as the printer's local id. */
    val localId: String get() = "$driverId$SEPARATOR$deviceKey"

    /** The same printer's [Printer.id], which the engine looks it up by. */
    val enginePrinterId: String get() = Printer.idFor(deviceKey)

    companion object {
        // Driver ids are lower case with hyphens (driver-api), so the first
        // '@' always ends the driver id, whatever the device key holds.
        private const val SEPARATOR = '@'

        fun of(printer: Printer): SystemPrinterId = SystemPrinterId(printer.driver.id, printer.device.key)

        /** The id a [localId] came from, or `null` if this app did not make it. */
        fun parse(localId: String?): SystemPrinterId? {
            val at = localId?.indexOf(SEPARATOR) ?: return null
            if (at <= 0 || at == localId.length - 1) return null
            return SystemPrinterId(localId.substring(0, at), localId.substring(at + 1))
        }
    }
}

/** What the Print dialog's printer list must lose and gain to match the printers attached now. */
data class PrinterListChange(val removed: Set<String>, val added: Set<String>) {
    val isEmpty: Boolean get() = removed.isEmpty() && added.isEmpty()

    companion object {
        fun between(listed: Set<String>, attached: Set<String>): PrinterListChange =
            PrinterListChange(removed = listed - attached, added = attached - listed)
    }
}

/**
 * The sentence a failed system print job shows in Android's notification.
 * They are the sentences Lotkeeper's snackbar uses for the same statuses
 * (coordinator, Sprint 124 decision 6, 2026-11-11), so a user meets one
 * wording whichever way they printed; "receipt printer" reads "label
 * printer" because this path prints whatever an app sends.
 */
object SystemJobFailure {
    fun reasonFor(status: String): String = when (status) {
        Status.NO_PRINTER -> "No label printer is connected."
        Status.USB_PERMISSION_DENIED ->
            "Android has not allowed OpenLabelPrint to use the printer. Open OpenLabelPrint with the printer plugged in."
        Status.PRINTER_ERROR -> "The printer reported an error."
        Status.BUSY -> "The printer is busy with another job."
        Status.BAD_IMAGE -> "The printer could not use the page."
        else -> "Printing through OpenLabelPrint failed ($status)."
    }
}

/** A system print job's pages, each one label. */
interface PageSource : Closeable {
    /** Page [index] as the engine reads it. Rendering waits for [ImageSource.read]. */
    fun page(index: Int): ImageSource

    /** How many pages there are. Only asked after page 0 has been read. */
    fun pageCount(): Int
}

/**
 * Runs one job from Android's Print dialog through the shared [PrintEngine].
 *
 * The job enters the engine as [Caller.SystemPrint]: the user chose the
 * printer and pressed Print in Android's own dialog, which is the consent the
 * allow-once prompt exists to get (coordinator, Sprint 124 decisions 1 and 2,
 * 2026-11-11). It queues behind, and never interleaves with, every other job.
 *
 * Pages go in one at a time, each as its own engine job carrying the job's
 * copy count, so a page is rendered once however many copies it prints, and
 * a long document never fills the engine's queue on its own. The first page
 * that fails ends the job.
 *
 * A job can be cancelled until the engine starts on its first page; after
 * that it runs to the end, so a label is never cut off half-fed
 * (decision 6).
 *
 * [events] are called on whatever thread the engine answers on.
 */
class SystemPrintJob(
    private val engine: PrintEngine,
    private val options: PrintOptions,
    private val pages: PageSource,
    private val events: Events,
) {
    /** What the job came to, for the adapter to tell Android. */
    interface Events {
        /** The engine has begun the first page; the job can no longer be cancelled. */
        fun onStarted()

        fun onCompleted()

        /** [reason] is a sentence for the user, from [SystemJobFailure]. */
        fun onFailed(reason: String)
    }

    private enum class State { WAITING, STARTED, CANCELLED, FINISHED }

    private val state = AtomicReference(State.WAITING)

    /** Hands the first page to the engine. Call once. */
    fun start() = submit(0)

    /**
     * Cancels the job if the engine has not started on it, and says whether
     * it did. A cancelled job reports nothing more through [events].
     */
    fun cancel(): Boolean = state.compareAndSet(State.WAITING, State.CANCELLED)

    private fun submit(index: Int) {
        engine.submit(Caller.SystemPrint, startGuarded(index, pages.page(index)), options) { result ->
            onPageResult(index, result)
        }
    }

    /**
     * Page 0's read is where the engine starts the job, so that is where the
     * job stops being cancellable; a cancelled job's page reads as nothing
     * and its result is ignored.
     */
    private fun startGuarded(index: Int, page: ImageSource): ImageSource {
        if (index > 0) return page
        return object : ImageSource {
            override fun read(): LabelImage? {
                if (!state.compareAndSet(State.WAITING, State.STARTED)) return null
                events.onStarted()
                return page.read()
            }

            override fun close() = page.close()
        }
    }

    private fun onPageResult(index: Int, result: PrintResult) {
        if (state.get() == State.CANCELLED) {
            pages.close()
            return
        }
        when {
            !result.isOk -> finish { events.onFailed(SystemJobFailure.reasonFor(result.status)) }
            index + 1 < pages.pageCount() -> submit(index + 1)
            else -> finish { events.onCompleted() }
        }
    }

    private fun finish(report: () -> Unit) {
        state.set(State.FINISHED)
        pages.close()
        report()
    }
}
