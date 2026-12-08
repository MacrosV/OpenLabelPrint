/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.UsbId
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/**
 * Sprint 124 decisions 1, 2, 5 and 6: a job from Android's Print dialog
 * needs no allow-once, shares the bound service's queue, and fails the way
 * the user is told; Sprint 142 decision 6: it cancels through the engine at
 * every stage.
 */
class SystemJobsTest {

    private val driver = FakeDriver()
    private val device = AttachedDevice("/dev/bus/usb/001/004", UsbId(0x1234, 0x0001), "LabelWriter 450")
    private val transport = FakeTransport(listOf(device))
    private val shop = Caller.OtherApp(listOf("com.example.shop"))

    /** Nobody is allowed, so only a trusted caller can print. */
    private fun engine(worker: Executor = Executor { it.run() }, allowed: Set<String> = emptySet()) =
        PrintEngine(DriverRegistry(listOf(driver)), transport, AllowedApps(MemoryStore(allowed)), worker, pause = {})

    /** Pages that record what was asked of them. */
    private class FakePages(pages: List<LabelImage?>) : PageSource {
        val sources = pages.map { FakeSource(it) }
        var closes = 0
        var countAsked = 0

        override fun page(index: Int): ImageSource = sources[index]

        override fun pageCount(): Int {
            countAsked++
            return sources.size
        }

        override fun close() {
            closes++
        }
    }

    private class RecordedEvents : SystemPrintJob.Events {
        val seen = mutableListOf<String>()

        override fun onStarted() {
            seen += "started"
        }

        override fun onCompleted() {
            seen += "completed"
        }

        override fun onFailed(reason: String) {
            seen += "failed: $reason"
        }

        override fun onCancelled() {
            seen += "cancelled"
        }
    }

    // --- The trusted caller on the shared queue (decisions 1 and 2) --------

    /**
     * The acceptance criterion: a system-path job is not refused as not
     * allowed though no app is allowed, and it waits behind a bound-service
     * job already on the queue rather than writing to USB beside it.
     */
    @Test
    fun aSystemJobIsNotRefusedAndWaitsBehindABoundServiceJob() {
        val worker = ManualExecutor()
        val engine = engine(worker, allowed = setOf("com.example.shop"))

        val bound = mutableListOf<PrintResult>()
        engine.submit(shop, FakeSource(FakeImage(16, 3)), PrintOptions()) { bound += it }
        val system = mutableListOf<PrintResult>()
        engine.submit(Caller.SystemPrint, FakeSource(FakeImage(16, 5)), PrintOptions()) { system += it }

        assertTrue("both wait on the one worker; neither was refused", bound.isEmpty() && system.isEmpty())
        assertEquals(2, worker.pending.size)

        worker.runNext()
        assertEquals(listOf(Status.OK), bound.map { it.status })
        assertTrue("the system job has not run while the bound job printed", system.isEmpty())
        assertEquals("only the bound job's label so far", listOf(3), driver.encoded.map { it.first.height })

        worker.runNext()
        assertEquals(listOf(Status.OK), system.map { it.status })
        assertEquals(listOf(3, 5), driver.encoded.map { it.first.height })
    }

    /** With no app on the allowed list at all, the system path still prints. */
    @Test
    fun aSystemJobNeedsNoAllowedApp() {
        val results = mutableListOf<PrintResult>()
        engine().submit(Caller.SystemPrint, FakeSource(FakeImage(16, 3)), PrintOptions()) { results += it }
        assertEquals(listOf(Status.OK), results.map { it.status })
    }

    /** Trust skips only the allow-once check: a full queue still answers BUSY. */
    @Test
    fun aSystemJobStillMeetsTheQueueLimit() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        repeat(PrintEngine.MAX_JOBS) { engine.submit(Caller.ThisApp, FakeSource(FakeImage(16, 3)), PrintOptions()) {} }
        val results = mutableListOf<PrintResult>()
        engine.submit(Caller.SystemPrint, FakeSource(FakeImage(16, 3)), PrintOptions()) { results += it }
        assertEquals(listOf(Status.BUSY), results.map { it.status })
    }

    // --- SystemPrintJob ----------------------------------------------------

    /** Each page is one engine job carrying the job's copies, in order, and then the job completes. */
    @Test
    fun everyPagePrintsInOrderWithTheJobsCopies() {
        val pages = FakePages(listOf(FakeImage(16, 3), FakeImage(16, 4)))
        val events = RecordedEvents()
        SystemPrintJob(engine(), PrintOptions(copies = 2), pages, events).start()

        assertEquals(listOf("started", "completed"), events.seen)
        assertEquals(listOf(3, 4), driver.encoded.map { it.first.height })
        val labels = transport.connection.writes.filter { it[0] == 0x42.toByte() }.map { it[2].toInt() }
        assertEquals("page 1 twice, then page 2 twice", listOf(3, 3, 4, 4), labels)
        assertEquals("the document is closed once", 1, pages.closes)
        assertTrue("every page is closed", pages.sources.all { it.closes == 1 })
    }

    /** A page that fails ends the job with the user's sentence, and later pages are never read. */
    @Test
    fun aFailedPageFailsTheJobWithAPlainSentence() {
        transport.devices = emptyList()
        val pages = FakePages(listOf(FakeImage(16, 3), FakeImage(16, 4)))
        val events = RecordedEvents()
        SystemPrintJob(engine(), PrintOptions(), pages, events).start()

        assertEquals(listOf("started", "failed: No label printer is connected."), events.seen)
        assertEquals(0, pages.sources[1].reads)
        assertEquals(1, pages.closes)
    }

    /**
     * A job cancelled while it waits in the queue is never read or printed,
     * and is reported cancelled, not failed (Sprint 142 decision 6).
     */
    @Test
    fun aJobCancelledBeforeItStartsPrintsNothing() {
        val worker = ManualExecutor()
        val pages = FakePages(listOf(FakeImage(16, 3)))
        val events = RecordedEvents()
        val job = SystemPrintJob(engine(worker), PrintOptions(), pages, events)
        job.start()

        assertEquals(CancelOutcome.REMOVED, job.cancel())
        worker.runAll()

        assertEquals(0, pages.sources[0].reads)
        assertEquals("the page count is never asked of an unread document", 0, pages.countAsked)
        assertTrue(transport.connection.writes.isEmpty())
        assertEquals(listOf("cancelled"), events.seen)
        assertEquals("its document is closed", 1, pages.closes)
    }

    /**
     * A job already printing is cancelled through the engine too, and stops
     * at the engine's next check: here, between the copies of its first page
     * (Sprint 142 decision 6).
     */
    @Test
    fun aStartedJobStopsThroughTheEngine() {
        val worker = ManualExecutor()
        val pages = FakePages(listOf(FakeImage(16, 3), FakeImage(16, 4)))
        val events = RecordedEvents()
        val job = SystemPrintJob(engine(worker), PrintOptions(copies = 2), pages, events)
        val outcomes = mutableListOf<CancelOutcome>()
        // Write 1 is the probe, write 2 the first copy.
        transport.connection.afterWrite = { writes -> if (writes == 2) outcomes += job.cancel() }
        job.start()
        worker.runAll()

        assertEquals(listOf(CancelOutcome.STOPPING), outcomes)
        assertEquals(listOf("started", "cancelled"), events.seen)
        assertEquals("the probe and one copy of page 1", 2, transport.connection.writes.size)
        assertEquals("page 2 is never read", 0, pages.sources[1].reads)
        assertEquals(1, pages.closes)
    }

    /** A cancel that arrives just as a page finishes stops the job before the next page. */
    @Test
    fun aCancelBetweenPagesStopsBeforeTheNextPage() {
        val worker = ManualExecutor()
        val pages = FakePages(listOf(FakeImage(16, 3), FakeImage(16, 4)))
        val events = RecordedEvents()
        val engine = engine(worker)
        val job = SystemPrintJob(engine, PrintOptions(), pages, events)
        job.start()
        // Page 1 has printed and answered; the job is cancelled from another
        // thread before its result reached the job, so the engine has
        // nothing left to stop.
        val pageOne = worker.pending.removeFirst()
        val outcomes = mutableListOf<CancelOutcome>()
        transport.connection.afterWrite = { writes -> if (writes == 2) outcomes += job.cancel() }
        pageOne.run()
        worker.runAll()

        assertEquals("page 1 had no check left after its last chunk", listOf(CancelOutcome.STOPPING), outcomes)
        assertEquals(listOf("started", "cancelled"), events.seen)
        assertEquals("page 2 is never read", 0, pages.sources[1].reads)
        assertEquals(listOf(3), driver.encoded.map { it.first.height })
    }

    /**
     * The job list's cancel names whichever page was printing when the user
     * pressed it, and that page has usually ended by the time they confirm;
     * the cancel must still stop the rest of the document (tablet check,
     * 2026-12-07).
     */
    @Test
    fun cancellingAPageThatHasEndedStopsTheRestOfTheDocument() {
        val worker = ManualExecutor()
        val pages = FakePages(listOf(FakeImage(16, 3), FakeImage(16, 4), FakeImage(16, 5)))
        val events = RecordedEvents()
        val engine = engine(worker)
        SystemPrintJob(engine, PrintOptions(), pages, events).start()
        val pageOneId = engine.jobs().single().id
        worker.pending.removeFirst().run()

        assertEquals("page 2 waits in the queue", 1, engine.jobs().size)
        assertEquals(CancelOutcome.REMOVED, engine.cancel(pageOneId))
        worker.runAll()

        assertEquals(listOf("started", "cancelled"), events.seen)
        assertEquals("pages 2 and 3 are never read", listOf(0, 0), pages.sources.drop(1).map { it.reads })
        assertEquals(listOf(3), driver.encoded.map { it.first.height })
        assertEquals("the finished job no longer answers for its pages", CancelOutcome.ALREADY_FINISHED, engine.cancel(pageOneId))
    }

    /**
     * A job sent while a document prints waits for the whole document, not
     * just its current page; pages go in one at a time, so the receipt had
     * printed between two pages (MANUAL-TESTS 42.8, 2026-12-07).
     */
    @Test
    fun aJobSentDuringADocumentWaitsForAllOfIt() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        SystemPrintJob(engine, PrintOptions(), FakePages(listOf(FakeImage(16, 3), FakeImage(16, 4))), RecordedEvents()).start()
        engine.submit(Caller.ThisApp, FakeSource(FakeImage(16, 9)), PrintOptions()) {}
        worker.runAll()

        assertEquals(listOf(3, 4, 9), driver.encoded.map { it.first.height })
    }

    /** A job that has finished cannot be cancelled. */
    @Test
    fun aFinishedJobIsAlreadyFinished() {
        val events = RecordedEvents()
        val job = SystemPrintJob(engine(), PrintOptions(), FakePages(listOf(FakeImage(16, 3))), events)
        job.start()
        assertEquals(CancelOutcome.ALREADY_FINISHED, job.cancel())
        assertEquals(listOf("started", "completed"), events.seen)
    }

    /** The engine refusing the first page at once (a full queue) fails the job before it starts. */
    @Test
    fun aFullQueueFailsTheJobAsBusy() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        repeat(PrintEngine.MAX_JOBS) { engine.submit(Caller.ThisApp, FakeSource(FakeImage(16, 3)), PrintOptions()) {} }
        val events = RecordedEvents()
        SystemPrintJob(engine, PrintOptions(), FakePages(listOf(FakeImage(16, 3))), events).start()
        assertEquals(listOf("failed: The printer is busy with another job."), events.seen)
    }

    // --- Ids, the printer list and the sentences (decisions 5 and 6) ------

    /** The local id names the driver and the device, and leads back to the engine's printer. */
    @Test
    fun aPrinterIdRoundTrips() {
        val printer = Printer(device, driver)
        val localId = SystemPrinterId.forAll(listOf(printer)).keys.single()
        assertEquals("fake@${device.usbId}#1", localId)
        assertEquals(SystemPrinterId("fake", device.usbId.toString(), 1), SystemPrinterId.parse(localId))
    }

    /**
     * The id must survive a replug, which gives the printer a new device
     * path; Android listed a new copy of it each time (tablet check,
     * 2026-12-07).
     */
    @Test
    fun aReplugKeepsThePrintersId() {
        val before = SystemPrinterId.forAll(listOf(Printer(device, driver))).keys
        val after = SystemPrinterId.forAll(listOf(Printer(device.copy(key = "/dev/bus/usb/001/009"), driver))).keys
        assertEquals(before, after)
    }

    /** Two printers of one model are told apart by their order on the bus. */
    @Test
    fun twoPrintersOfOneModelHaveTheirOwnIds() {
        val second = device.copy(key = "/dev/bus/usb/001/005")
        val ids = SystemPrinterId.forAll(listOf(Printer(device, driver), Printer(second, driver)))
        assertEquals(listOf("fake@${device.usbId}#1", "fake@${device.usbId}#2"), ids.keys.toList())
        assertEquals(second, ids.getValue("fake@${device.usbId}#2").device)
    }

    @Test
    fun anIdThisAppDidNotMakeIsNotParsed() {
        assertNull(SystemPrinterId.parse(null))
        assertNull(SystemPrinterId.parse("no-separator"))
        assertNull(SystemPrinterId.parse("@0922:0028#1"))
        assertNull(SystemPrinterId.parse("fake@#1"))
        assertNull(SystemPrinterId.parse("fake@0922:0028"))
        assertNull(SystemPrinterId.parse("fake@0922:0028#0"))
    }

    /** Plugging and unplugging changes only the printers that came or went. */
    @Test
    fun theListChangesOnlyByWhatCameOrWent() {
        val change = PrinterListChange.between(setOf("a", "b"), setOf("b", "c"))
        assertEquals(PrinterListChange(removed = setOf("a"), added = setOf("c")), change)
        assertTrue(PrinterListChange.between(setOf("a"), setOf("a")).isEmpty)
    }

    /** The four failures decision 6 names read as Lotkeeper's snackbar does; anything else names its status. */
    @Test
    fun failuresReadAsPlainSentences() {
        assertEquals("No label printer is connected.", SystemJobFailure.reasonFor(Status.NO_PRINTER))
        assertTrue(SystemJobFailure.reasonFor(Status.USB_PERMISSION_DENIED).startsWith("Android has not allowed"))
        assertEquals("The printer reported an error.", SystemJobFailure.reasonFor(Status.PRINTER_ERROR))
        assertEquals("The printer is busy with another job.", SystemJobFailure.reasonFor(Status.BUSY))
        assertEquals("Printing through OpenLabelPrint failed (SOMETHING_NEW).", SystemJobFailure.reasonFor("SOMETHING_NEW"))
    }
}
