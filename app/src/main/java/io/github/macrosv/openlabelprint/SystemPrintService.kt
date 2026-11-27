/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintJobId
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrinterDiscoverySession
import android.util.Log
import io.github.macrosv.openlabelprint.core.CancelOutcome
import io.github.macrosv.openlabelprint.core.LabelSizes
import io.github.macrosv.openlabelprint.core.PrintOptions
import io.github.macrosv.openlabelprint.core.Printer
import io.github.macrosv.openlabelprint.core.PrinterListChange
import io.github.macrosv.openlabelprint.core.SystemJobFailure
import io.github.macrosv.openlabelprint.core.SystemPrintJob
import io.github.macrosv.openlabelprint.core.SystemPrinterId
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.Status
import io.github.macrosv.openlabelprint.system.PdfPages

/**
 * OpenLabelPrint as an Android system print service, so the Print menu of
 * Chrome, Files or any other app reaches the label printer (the user,
 * 2026-11-11: "a generic printing interface that one could send jobs to").
 *
 * Named so because [PrintService] is the bound protocol service. This class
 * only adapts: the shared [io.github.macrosv.openlabelprint.core.PrintEngine]
 * queues and prints, and the decisions live in `core` with their tests.
 *
 * Android calls every method here on the main thread, and a [PrintJob] may
 * only be touched there, so the engine's answers are posted back to it.
 */
class SystemPrintService : android.printservice.PrintService() {

    private companion object {
        const val TAG = "OpenLabelPrint"

        /** Often enough that a printer plugged in while the dialog is open appears promptly (decision 5). */
        const val POLL_MS = 2_000L
    }

    private val main = Handler(Looper.getMainLooper())

    /** Jobs handed to the engine and not yet finished, so a cancel can find them. */
    private val running = HashMap<PrintJobId, SystemPrintJob>()

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = Discovery()

    override fun onPrintJobQueued(printJob: PrintJob) {
        val info = printJob.info
        val printerId = SystemPrinterId.parse(info.printerId?.localId)
        val driver = printerId?.let { id -> openLabelPrint.registry.drivers.firstOrNull { it.id == id.driverId } }
        val document = printJob.document.data
        if (printerId == null || driver == null || document == null) {
            document?.close()
            printJob.fail(SystemJobFailure.reasonFor(Status.NO_PRINTER))
            return
        }
        val options = PrintOptions.of(
            printerId = printerId.enginePrinterId,
            mediaId = LabelSizes.mediaIdFor(driver, info.attributes.mediaSize?.id),
            copies = info.copies,
            jobName = info.label,
        )
        val jobId = printJob.id
        val job = SystemPrintJob(
            openLabelPrint.engine,
            options,
            PdfPages(document, cacheDir, driver.printableWidthDots),
            object : SystemPrintJob.Events {
                override fun onStarted() = onMain {
                    if (printJob.isQueued) printJob.start()
                }

                override fun onCompleted() = onMain {
                    running.remove(jobId)
                    if (printJob.isStarted) printJob.complete()
                }

                override fun onFailed(reason: String) = onMain {
                    running.remove(jobId)
                    if (printJob.isQueued || printJob.isStarted || printJob.isBlocked) printJob.fail(reason)
                }

                // Cancelled is not failed: the user asked for it (Sprint 142 decision 6).
                override fun onCancelled() = onMain {
                    running.remove(jobId)
                    if (printJob.isQueued || printJob.isStarted || printJob.isBlocked) printJob.cancel()
                }
            },
            source = getString(R.string.job_source_print_menu),
        )
        running[jobId] = job
        job.start()
    }

    /**
     * Cancels the job through the engine at whatever stage it has reached, as
     * the job list does (coordinator, Sprint 142 decision 6, 2026-11-27). The
     * job's [SystemPrintJob.Events.onCancelled] tells Android once it has
     * stopped.
     */
    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        val job = running[printJob.id] ?: return
        val outcome = job.cancel()
        Log.i(TAG, "cancel of ${printJob.info.label}: $outcome")
        if (outcome == CancelOutcome.ALREADY_FINISHED) running.remove(printJob.id)
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    /**
     * Lists the attached printers while a Print dialog is open, polling for
     * printers plugged in or removed meanwhile; Android starts discovery only
     * while the dialog shows, so the polling costs nothing otherwise.
     */
    private inner class Discovery : PrinterDiscoverySession() {

        private val poll = object : Runnable {
            override fun run() {
                refresh()
                main.postDelayed(this, POLL_MS)
            }
        }

        override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) {
            main.removeCallbacks(poll)
            poll.run()
        }

        override fun onStopPrinterDiscovery() {
            main.removeCallbacks(poll)
        }

        override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {
            refresh()
        }

        override fun onStartPrinterStateTracking(printerId: PrinterId) {
            refresh()
        }

        override fun onStopPrinterStateTracking(printerId: PrinterId) = Unit

        override fun onDestroy() {
            main.removeCallbacks(poll)
        }

        private fun refresh() {
            if (isDestroyed) return
            val attached = openLabelPrint.engine.printers().associateBy { SystemPrinterId.of(it).localId }
            val listed = printers.map { it.id.localId }.toSet()
            val change = PrinterListChange.between(listed, attached.keys)
            if (change.isEmpty) return
            if (change.removed.isNotEmpty()) {
                removePrinters(change.removed.map { generatePrinterId(it) })
            }
            if (change.added.isNotEmpty()) {
                addPrinters(change.added.map { info(attached.getValue(it)) })
            }
        }

        /**
         * A printer with its capabilities given up front: they never change
         * while it is plugged in, and the dialog needs them as soon as the
         * user picks it. Only the sizes from [LabelSizes], the driver's dpi,
         * no margins and monochrome (decision 4).
         */
        private fun info(printer: Printer): PrinterInfo {
            val id = generatePrinterId(SystemPrinterId.of(printer).localId)
            val driver = printer.driver
            val capabilities = PrinterCapabilitiesInfo.Builder(id).apply {
                LabelSizes.of(driver).forEach { size ->
                    addMediaSize(PrintAttributes.MediaSize(size.id, size.name, size.widthMils, size.heightMils), size.isDefault)
                }
                addResolution(PrintAttributes.Resolution("${driver.dpi}dpi", "${driver.dpi} dpi", driver.dpi, driver.dpi), true)
                setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
                setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            }.build()
            return PrinterInfo.Builder(id, printer.name, PrinterInfo.STATUS_IDLE)
                .setDescription(driver.displayName)
                .setCapabilities(capabilities)
                .build()
        }
    }
}
