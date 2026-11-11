/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.Monochrome
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.Status
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Decides what happens to every print, and runs the ones that may go ahead.
 *
 * The service and the app's own Test print both come through here, so they
 * share one queue and never write to the printer at the same time. Jobs run
 * one at a time on [worker], which production makes a single thread: a USB
 * printer takes one job at a time, and a second job while one prints is
 * queued rather than refused. Only when [MAX_JOBS] are already waiting or
 * printing does a job answer BUSY (Sprint 121's packet, 2026-10-14).
 *
 * The order of the checks is part of the contract a client sees:
 * <ol>
 *   <li>NOT_ALLOWED, before anything is read, so an app that has not been
 *   allowed learns nothing and costs nothing. Only [Caller.OtherApp] is
 *   checked: this app's own Test print and a job from Android's Print
 *   dialog ([Caller.SystemPrint]) are trusted, and share the same queue so
 *   that no two jobs ever interleave on the USB pipe (coordinator, Sprint
 *   124 decision 2, 2026-11-11);</li>
 *   <li>BUSY, when the queue is full;</li>
 *   <li>BAD_IMAGE for a picture that does not decode, read before the
 *   printer is looked for so that a client writing into a pipe is always
 *   drained;</li>
 *   <li>NO_PRINTER;</li>
 *   <li>BAD_IMAGE for a picture wider than the printer, which is never
 *   cropped (design note, decision 8, 2026-10-14);</li>
 *   <li>USB_PERMISSION_DENIED, then PRINTER_ERROR, then OK.</li>
 * </ol>
 *
 * @param pause sleeps on the worker between looks for a printer; tests pass
 *   a no-op.
 * @param log one line per job outcome, for logcat.
 */
class PrintEngine(
    private val registry: DriverRegistry,
    private val transport: PrinterTransport,
    private val allowedApps: AllowedApps,
    private val worker: Executor,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val log: (String) -> Unit = {},
) {
    companion object {
        /** Jobs accepted and not yet finished, the running one included. */
        const val MAX_JOBS: Int = 8

        /**
         * How often to look for a printer before answering NO_PRINTER. A
         * printer behind a hub can take a couple of seconds to enumerate
         * after it is plugged in or wakes; Lotkeeper's transport looked four
         * times, 750 ms apart, and that was enough on the shop's hub.
         */
        const val PRINTER_LOOKS: Int = 4
        const val PRINTER_LOOK_PAUSE_MS: Long = 750
    }

    private val outstanding = AtomicInteger(0)

    /** The attached printers that some driver handles, in the order the bus lists them. */
    fun printers(): List<Printer> =
        transport.attachedDevices().mapNotNull { device ->
            registry.driverFor(device.usbId)?.let { Printer(device, it) }
        }

    /**
     * Accepts one print and returns at once. [onResult] is called exactly
     * once: straight away on this thread for NOT_ALLOWED and BUSY, otherwise
     * on the worker when the job finishes. [image] is closed before
     * [onResult] is called, whatever the outcome.
     */
    fun submit(caller: Caller, image: ImageSource, options: PrintOptions, onResult: (PrintResult) -> Unit) {
        val reply = replyOnce(options, onResult)

        if (caller is Caller.OtherApp && !allowedApps.isAllowed(caller.packages)) {
            image.closeQuietly()
            reply(PrintResult(Status.NOT_ALLOWED, "${caller.packages} has not been allowed to print"))
            return
        }
        if (outstanding.incrementAndGet() > MAX_JOBS) {
            outstanding.decrementAndGet()
            image.closeQuietly()
            reply(PrintResult(Status.BUSY, "$MAX_JOBS jobs are already waiting"))
            return
        }
        val job = Runnable {
            val result = try {
                run(image, options)
            } catch (e: RuntimeException) {
                // A driver or decoder bug must still answer the client, and
                // must not kill the worker that later jobs need.
                PrintResult(Status.PRINTER_ERROR, "unexpected ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                image.closeQuietly()
                outstanding.decrementAndGet()
            }
            reply(result)
        }
        try {
            worker.execute(job)
        } catch (e: RejectedExecutionException) {
            outstanding.decrementAndGet()
            image.closeQuietly()
            reply(PrintResult(Status.PRINTER_ERROR, "the print worker has stopped"))
        }
    }

    /** The job itself, on the worker. */
    private fun run(image: ImageSource, options: PrintOptions): PrintResult {
        // 1. Read the picture, which also drains the client's pipe.
        val label = try {
            image.read()
        } catch (e: IOException) {
            null
        } ?: return PrintResult(Status.BAD_IMAGE, "the image did not decode as a PNG")
        if (label.width <= 0 || label.height <= 0) {
            return PrintResult(Status.BAD_IMAGE, "the image is empty")
        }

        // 2. Find the printer.
        val printer = findPrinter(options.printerId)
            ?: return PrintResult(
                Status.NO_PRINTER,
                options.printerId?.let { "printer $it is not connected" } ?: "no supported printer is connected",
            )
        val driver = printer.driver

        // 3. Refuse rather than crop.
        if (label.width > driver.printableWidthDots) {
            return PrintResult(
                Status.BAD_IMAGE,
                "the image is ${label.width} dots wide; ${printer.name} prints at most ${driver.printableWidthDots}",
            )
        }

        // 4. Encode before touching USB, so a driver that throws never leaves
        //    the printer half-fed. Drivers are stateless and encode returns
        //    one copy, so one encoding serves every copy (Sprint 119's
        //    contract, 2026-10-14).
        val media = driver.media.firstOrNull { it.id == options.mediaId } ?: driver.media.first()
        val rows = Monochrome.fromLuminance(label.width, label.height) { x, y -> label.luminanceAt(x, y) }
        val copyBytes = driver.encode(rows, media)

        // 5. Send: the status request first, then each copy.
        val connection = when (val opened = transport.open(printer.device)) {
            is OpenResult.Opened -> opened.connection
            OpenResult.PermissionDenied ->
                return PrintResult(Status.USB_PERMISSION_DENIED, "Android's permission to use ${printer.name} was refused")
            is OpenResult.Failed ->
                return PrintResult(Status.PRINTER_ERROR, "could not open ${printer.name}: ${opened.reason}")
        }
        var sent = 0
        try {
            connection.use {
                driver.probeBytes()?.let(it::send)
                repeat(options.copies) { _ ->
                    it.send(copyBytes)
                    sent++
                }
            }
        } catch (e: IOException) {
            return PrintResult(
                Status.PRINTER_ERROR,
                "the transfer to ${printer.name} failed after $sent of ${options.copies} copies: ${e.message}",
            )
        }
        return PrintResult(Status.OK, "${options.copies} × ${label.width}×${label.height} on ${printer.name}, ${media.name}")
    }

    private fun findPrinter(printerId: String?): Printer? {
        repeat(PRINTER_LOOKS) { look ->
            val printers = printers()
            val found = if (printerId == null) printers.firstOrNull() else printers.firstOrNull { it.id == printerId }
            if (found != null) return found
            if (look < PRINTER_LOOKS - 1) pause(PRINTER_LOOK_PAUSE_MS)
        }
        return null
    }

    /**
     * Guards the "exactly once" promise of PROTOCOL.md, and keeps a callback
     * that throws (a client that died, say) from escaping into the worker.
     */
    private fun replyOnce(options: PrintOptions, onResult: (PrintResult) -> Unit): (PrintResult) -> Unit {
        val replied = AtomicBoolean(false)
        return { result ->
            if (replied.compareAndSet(false, true)) {
                log("job ${options.jobName ?: "(unnamed)"}: ${result.status} ${result.message ?: ""}")
                try {
                    onResult(result)
                } catch (e: RuntimeException) {
                    log("the result of job ${options.jobName ?: "(unnamed)"} could not be delivered: $e")
                }
            }
        }
    }

    private fun ImageSource.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            // Closing our end of a client's pipe can only fail if it is
            // already gone, which is the state we want.
        }
    }
}
