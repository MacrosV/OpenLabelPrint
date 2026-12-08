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
 * Every accepted job is on a list until it finishes, and [jobs] snapshots
 * it for the screen. [cancel] stops a job at any stage: a waiting one is
 * removed, and a running one stops at its next check (coordinator, Sprint
 * 142 decisions 1 and 2, 2026-11-27). After a cancel mid-label the
 * connection is closed as after any job, and the next job's probe bytes
 * (the DYMO reset sequence) clear whatever the printer had buffered; that
 * is reasoning, not a measurement, and the hardware pass confirms it
 * (decision 4).
 *
 * @param pause sleeps on the worker between looks for a printer; tests pass
 *   a no-op.
 * @param log one line per job outcome, for logcat.
 * @param clock milliseconds on a clock that only moves forward, for how long
 *   a job has been in the list.
 */
class PrintEngine(
    private val registry: DriverRegistry,
    private val transport: PrinterTransport,
    private val allowedApps: AllowedApps,
    private val worker: Executor,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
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

        /** Where a job came from when the caller names no source. */
        fun defaultSourceFor(caller: Caller): String = when (caller) {
            Caller.ThisApp -> "OpenLabelPrint"
            Caller.SystemPrint -> "Print menu"
            is Caller.OtherApp -> caller.packages.firstOrNull() ?: "Another app"
        }
    }

    /**
     * A job from acceptance to its answer. Its stage changes only under the
     * engine's lock, so a cancel sees either a job that has not started, and
     * removes it, or one that has, and flags it.
     */
    private inner class Job(
        val id: Long,
        val source: String,
        val options: PrintOptions,
        val image: ImageSource,
        val reply: (PrintResult) -> Unit,
    ) : JobSignal {
        val acceptedAt: Long = clock()
        var stage: JobStage = JobStage.WAITING

        @Volatile
        override var isCancelled: Boolean = false

        override fun waitingForPermission() = moveTo(JobStage.WAITING_FOR_USB_PERMISSION)

        fun moveTo(next: JobStage) = synchronized(lock) { stage = next }

        /** Stops the job here if it has been cancelled. */
        fun checkpoint() {
            if (isCancelled) throw JobCancelledException()
        }

        fun info(now: Long) = PrintJobInfo(id, source, options.jobName, acceptedAt, now - acceptedAt, stage)
    }

    private val lock = Any()

    /** Accepted and not finished, in the order they were accepted; guarded by [lock]. */
    private val accepted = ArrayList<Job>()
    private var nextId = 1L

    /** The group each grouped job belongs to, until [release]; guarded by [lock]. */
    private val groups = HashMap<Long, CancelGroup>()

    /** The attached printers that some driver handles, in the order the bus lists them. */
    fun printers(): List<Printer> =
        transport.attachedDevices().mapNotNull { device ->
            registry.driverFor(device.usbId)?.let { Printer(device, it) }
        }

    /** The jobs accepted and not finished, oldest first, the running one included. */
    fun jobs(): List<PrintJobInfo> {
        val now = clock()
        return synchronized(lock) { accepted.map { it.info(now) } }
    }

    /**
     * Accepts one print and returns at once. [onResult] is called exactly
     * once: straight away on this thread for NOT_ALLOWED and BUSY, otherwise
     * on the worker when the job finishes, or on the cancelling thread when
     * a waiting job is cancelled. [image] is closed before [onResult] is
     * called, whatever the outcome.
     *
     * @param source who the job list says sent it; [defaultSourceFor] the
     *   caller when absent.
     * @param group what a [cancel] of this job stops instead of the job
     *   alone; kept even after the job ends, until the group is [release]d.
     * @return the job's id for [cancel], or `null` when it was refused at once.
     */
    fun submit(
        caller: Caller,
        image: ImageSource,
        options: PrintOptions,
        source: String? = null,
        group: CancelGroup? = null,
        onResult: (PrintResult) -> Unit,
    ): Long? {
        val reply = replyOnce(options, onResult)

        if (caller is Caller.OtherApp && !allowedApps.isAllowed(caller.packages)) {
            image.closeQuietly()
            reply(PrintResult(Status.NOT_ALLOWED, "${caller.packages} has not been allowed to print"))
            return null
        }
        val job = synchronized(lock) {
            if (accepted.size >= MAX_JOBS) {
                null
            } else {
                Job(nextId++, source ?: defaultSourceFor(caller), options, image, reply).also {
                    accepted += it
                    if (group != null) groups[it.id] = group
                }
            }
        }
        if (job == null) {
            image.closeQuietly()
            reply(PrintResult(Status.BUSY, "$MAX_JOBS jobs are already waiting"))
            return null
        }
        try {
            worker.execute { runNext() }
        } catch (e: RejectedExecutionException) {
            synchronized(lock) {
                accepted -= job
                groups -= job.id
            }
            image.closeQuietly()
            reply(PrintResult(Status.PRINTER_ERROR, "the print worker has stopped"))
            return null
        }
        return job.id
    }

    /**
     * Cancels the job [id] at whatever stage it has reached (Sprint 142
     * decision 2), or, when it was submitted with a [CancelGroup], the whole
     * group, even if this job of it has already ended. A waiting job answers
     * CANCELLED before this returns; a running one answers when it reaches
     * its next check.
     */
    fun cancel(id: Long): CancelOutcome {
        val group = synchronized(lock) { groups[id] }
        return group?.cancel() ?: cancelOne(id)
    }

    /** Forgets [group], once nothing of it is left to cancel. */
    fun release(group: CancelGroup) {
        synchronized(lock) { groups.values.removeAll { it === group } }
    }

    /** Cancels the job [id] alone, as a [CancelGroup] does for its running member. */
    fun cancelOne(id: Long): CancelOutcome {
        val removed = synchronized(lock) {
            val job = accepted.firstOrNull { it.id == id } ?: return CancelOutcome.ALREADY_FINISHED
            if (job.stage != JobStage.WAITING) {
                job.isCancelled = true
                return CancelOutcome.STOPPING
            }
            accepted -= job
            job
        }
        // Outside the lock: the reply may call back into the engine, as a
        // system print job does when it ends.
        removed.image.closeQuietly()
        removed.reply(PrintResult(Status.CANCELLED, "cancelled before it started; nothing was printed"))
        return CancelOutcome.REMOVED
    }

    /** The group of the job the worker ran last, which goes first while it has pages left; guarded by [lock]. */
    private var runningGroup: CancelGroup? = null

    /**
     * Runs the next waiting job on the worker. Each accepted job adds one
     * run, so the runs and the jobs come out even; a run whose job was
     * cancelled while it waited finds nothing and returns.
     *
     * A group's next page goes ahead of jobs accepted earlier: the pages of a
     * document are submitted one at a time, and in plain order a receipt
     * sent mid-document printed between two of its pages (MANUAL-TESTS 42.8,
     * 2026-12-07; SystemPrintJob promises a document never interleaves).
     */
    private fun runNext() {
        val job = synchronized(lock) {
            val waiting = accepted.filter { it.stage == JobStage.WAITING }
            val next = waiting.firstOrNull { runningGroup != null && groups[it.id] === runningGroup }
                ?: waiting.firstOrNull()
                ?: return
            next.stage = JobStage.FINDING_PRINTER
            runningGroup = groups[next.id]
            next
        }
        val result = try {
            run(job)
        } catch (e: RuntimeException) {
            // A driver or decoder bug must still answer the client, and
            // must not kill the worker that later jobs need.
            PrintResult(Status.PRINTER_ERROR, "unexpected ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            job.image.closeQuietly()
            synchronized(lock) { accepted -= job }
        }
        job.reply(result)
    }

    /** The job itself, on the worker. */
    private fun run(job: Job): PrintResult {
        val options = job.options
        // 1. Read the picture, which also drains the client's pipe.
        val label = try {
            job.image.read()
        } catch (e: IOException) {
            null
        } ?: return PrintResult(Status.BAD_IMAGE, "the image did not decode as a PNG")
        if (label.width <= 0 || label.height <= 0) {
            return PrintResult(Status.BAD_IMAGE, "the image is empty")
        }

        // 2. Find the printer, checking for a cancel between looks.
        val printer = try {
            job.checkpoint()
            findPrinter(options.printerId, job)
        } catch (e: JobCancelledException) {
            return cancelledBeforePrinting()
        } ?: return PrintResult(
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
        if (job.isCancelled) return cancelledBeforePrinting()

        // 5. Send: the status request first, then each copy, checking for a
        //    cancel between copies; the connection checks between chunks.
        val connection = when (val opened = transport.open(printer.device, job)) {
            is OpenResult.Opened -> opened.connection
            OpenResult.PermissionDenied ->
                return PrintResult(Status.USB_PERMISSION_DENIED, "Android's permission to use ${printer.name} was refused")
            is OpenResult.Failed ->
                return PrintResult(Status.PRINTER_ERROR, "could not open ${printer.name}: ${opened.reason}")
            OpenResult.Cancelled -> return cancelledBeforePrinting()
        }
        job.moveTo(JobStage.PRINTING)
        var sent = 0
        try {
            connection.use {
                driver.probeBytes()?.let(it::send)
                repeat(options.copies) { _ ->
                    job.checkpoint()
                    it.send(copyBytes)
                    sent++
                }
            }
        } catch (e: JobCancelledException) {
            return PrintResult(
                Status.CANCELLED,
                "cancelled while printing, after $sent of ${options.copies} copies; a label may be part-printed",
            )
        } catch (e: IOException) {
            return PrintResult(
                Status.PRINTER_ERROR,
                "the transfer to ${printer.name} failed after $sent of ${options.copies} copies: ${e.message}",
            )
        }
        return PrintResult(Status.OK, "${options.copies} × ${label.width}×${label.height} on ${printer.name}, ${media.name}")
    }

    private fun cancelledBeforePrinting() =
        PrintResult(Status.CANCELLED, "cancelled before printing; nothing was printed")

    private fun findPrinter(printerId: String?, job: Job): Printer? {
        repeat(PRINTER_LOOKS) { look ->
            val printers = printers()
            val found = if (printerId == null) printers.firstOrNull() else printers.firstOrNull { it.id == printerId }
            if (found != null) return found
            if (look < PRINTER_LOOKS - 1) {
                pause(PRINTER_LOOK_PAUSE_MS)
                job.checkpoint()
            }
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
