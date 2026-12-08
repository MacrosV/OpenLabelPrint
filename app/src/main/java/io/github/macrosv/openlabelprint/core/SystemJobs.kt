/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.Status
import java.io.Closeable

// The decisions behind Android's system print path, kept free of Android so
// they run as JVM tests; SystemPrintService only adapts them.

/**
 * A printer's id in Android's print system: its driver, its USB model, and
 * which of the attached printers of that model it is, counted in bus order.
 *
 * Android remembers every id it has been given and lists the missing ones
 * as offline. The id once held the USB device path, which changes each time
 * the printer is plugged in, so every replug added another copy of the same
 * printer (tablet check, 2026-12-07). The model and its count are the same
 * from one plug to the next. Android 10 and later hide a device's serial
 * number until the user allows the device, so the serial number cannot be
 * used to tell two printers of one model apart.
 */
data class SystemPrinterId(val driverId: String, val model: String, val ordinal: Int) {

    /** The string Android keeps as the printer's local id. */
    val localId: String get() = "$driverId$SEPARATOR$model$ORDINAL$ordinal"

    companion object {
        // Driver ids are lower case with hyphens (driver-api), so the first
        // '@' always ends the driver id.
        private const val SEPARATOR = '@'
        private const val ORDINAL = '#'

        /** Every printer in [printers], by the local id Android knows it by. */
        fun forAll(printers: List<Printer>): Map<String, Printer> {
            val seen = HashMap<Pair<String, String>, Int>()
            return printers.associateBy { printer ->
                val model = printer.device.usbId.toString()
                val ordinal = seen.merge(printer.driver.id to model, 1, Int::plus)!!
                SystemPrinterId(printer.driver.id, model, ordinal).localId
            }
        }

        /** The id a [localId] came from, or `null` if this app did not make it. */
        fun parse(localId: String?): SystemPrinterId? {
            val at = localId?.indexOf(SEPARATOR) ?: return null
            val hash = localId.lastIndexOf(ORDINAL)
            if (at <= 0 || hash <= at + 1) return null
            val ordinal = localId.substring(hash + 1).toIntOrNull()?.takeIf { it > 0 } ?: return null
            return SystemPrinterId(localId.substring(0, at), localId.substring(at + 1, hash), ordinal)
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
 * A job can be cancelled at every stage, through the engine, as the job list
 * cancels one (coordinator, Sprint 142 decision 6, 2026-11-27). A page that
 * answers CANCELLED ends the job as cancelled, not failed, and a cancel that
 * arrives between two pages stops it before the next one. Every page is
 * submitted in the job's [CancelGroup], so a cancel from the job list that
 * names a page already printed still stops the rest of the document.
 *
 * [events] are called on whatever thread the engine answers on.
 */
class SystemPrintJob(
    private val engine: PrintEngine,
    private val options: PrintOptions,
    private val pages: PageSource,
    private val events: Events,
    /** What the engine's job list shows as the job's source. */
    private val source: String? = null,
) : CancelGroup {
    /** What the job came to, for the adapter to tell Android. */
    interface Events {
        /** The engine has begun the first page. */
        fun onStarted()

        fun onCompleted()

        /** [reason] is a sentence for the user, from [SystemJobFailure]. */
        fun onFailed(reason: String)

        /** The job was cancelled, whether it had started or not. */
        fun onCancelled()
    }

    private val lock = Any()

    /** The engine's id for the page now queued or printing; guarded by [lock]. */
    private var currentJobId: Long? = null

    /** The highest page index the engine has answered for; guarded by [lock]. */
    private var lastAnswered = -1
    private var cancelRequested = false
    private var finished = false

    /** Hands the first page to the engine. Call once. */
    fun start() = submit(0)

    /**
     * Cancels the job at whatever stage it has reached. [events] hear
     * [Events.onCancelled] when it has stopped: at once for a job still
     * waiting, at the engine's next check for one printing.
     */
    override fun cancel(): CancelOutcome {
        val id = synchronized(lock) {
            if (finished) return CancelOutcome.ALREADY_FINISHED
            cancelRequested = true
            currentJobId
        }
        val outcome = id?.let(engine::cancelOne) ?: CancelOutcome.ALREADY_FINISHED
        // The page had just finished and the next one is not yet queued; the
        // flag stops the job before it is.
        return if (outcome == CancelOutcome.ALREADY_FINISHED) CancelOutcome.STOPPING else outcome
    }

    private fun submit(index: Int) {
        val id = engine.submit(Caller.SystemPrint, startReporting(index, pages.page(index)), options, source, this) { result ->
            onPageResult(index, result)
        }
        // With an engine that answers before submit returns, the page may
        // already be done, or later pages queued; only a page still
        // outstanding is the one a cancel must reach.
        synchronized(lock) { if (lastAnswered < index) currentJobId = id }
    }

    /** Page 0's read is where the engine starts the job, which Android is told. */
    private fun startReporting(index: Int, page: ImageSource): ImageSource {
        if (index > 0) return page
        return object : ImageSource {
            override fun read(): LabelImage? {
                events.onStarted()
                return page.read()
            }

            override fun close() = page.close()
        }
    }

    private fun onPageResult(index: Int, result: PrintResult) {
        val cancelled = synchronized(lock) {
            lastAnswered = index
            currentJobId = null
            cancelRequested
        }
        // pageCount is asked only after an OK page, so page 0 has been read.
        when {
            result.status == Status.CANCELLED -> finish { events.onCancelled() }
            !result.isOk -> finish { events.onFailed(SystemJobFailure.reasonFor(result.status)) }
            index + 1 >= pages.pageCount() -> finish { events.onCompleted() }
            cancelled -> finish { events.onCancelled() }
            else -> submit(index + 1)
        }
    }

    private fun finish(report: () -> Unit) {
        synchronized(lock) { finished = true }
        engine.release(this)
        pages.close()
        report()
    }
}
