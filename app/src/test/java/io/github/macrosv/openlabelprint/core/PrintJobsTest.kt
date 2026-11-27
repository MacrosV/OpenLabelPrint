/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.UsbId
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Sprint 142 decisions 1 and 2: the engine lists every job it has accepted
 * and not finished, and cancels one at every stage, saying what it did. A
 * cancelled job answers CANCELLED exactly once, and the next job prints as
 * if nothing had happened.
 */
class PrintJobsTest {

    private val shop = Caller.OtherApp(listOf("com.example.shop"))
    private val driver = FakeDriver()
    private val device = AttachedDevice("/dev/bus/usb/001/004", UsbId(0x1234, 0x0001), "LabelWriter 450")
    private val transport = FakeTransport(listOf(device))
    private val clock = FakeClock()

    /** Called on each pause between looks for a printer. */
    private var onPause: () -> Unit = {}

    private fun engine(worker: Executor = ManualExecutor()) = PrintEngine(
        DriverRegistry(listOf(driver)),
        transport,
        AllowedApps(MemoryStore(setOf("com.example.shop"))),
        worker,
        pause = { onPause() },
        clock = clock,
    )

    /** One job's answers, and its id. */
    private class Submitted(val id: Long?, val results: MutableList<PrintResult>) {
        val statuses: List<String> get() = results.map { it.status }
    }

    private fun PrintEngine.print(
        image: ImageSource = FakeSource(FakeImage(16, 3)),
        options: PrintOptions = PrintOptions(),
        source: String? = null,
    ): Submitted {
        val results = mutableListOf<PrintResult>()
        val id = submit(shop, image, options, source) { synchronized(results) { results += it } }
        return Submitted(id, results)
    }

    /** After any cancel the queue is free: a fresh job runs and prints in full. */
    private fun assertTheNextJobPrints(engine: PrintEngine, worker: ManualExecutor) {
        transport.openWithSignal = null
        transport.connection.afterWrite = {}
        val writesBefore = transport.connection.writes.size
        val next = engine.print()
        worker.runAll()
        assertEquals("the next job prints", listOf(Status.OK), next.statuses)
        assertEquals("probe and one copy", writesBefore + 2, transport.connection.writes.size)
        assertTrue("and leaves the list", engine.jobs().isEmpty())
    }

    // --- The list (decision 1) ----------------------------------------------

    /** Each accepted job is listed with its source, name, age and stage, oldest first. */
    @Test
    fun theListShowsEveryAcceptedJob() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        engine.print(options = PrintOptions(jobName = "Receipt 1042"), source = "Lotkeeper")
        clock.now += 2_500
        engine.submit(Caller.SystemPrint, FakeSource(FakeImage(16, 3)), PrintOptions()) {}
        clock.now += 1_000

        val jobs = engine.jobs()
        assertEquals(listOf("Lotkeeper", "Print menu"), jobs.map { it.source })
        assertEquals(listOf("Receipt 1042", null), jobs.map { it.name })
        assertEquals(listOf(3_500L, 1_000L), jobs.map { it.elapsedMillis })
        assertEquals(listOf(JobStage.WAITING, JobStage.WAITING), jobs.map { it.stage })
        assertEquals("ids are distinct", 2, jobs.map { it.id }.toSet().size)
    }

    /** A job leaves the list once it ends, whatever it ended in, and refused jobs never join it. */
    @Test
    fun aJobLeavesTheListWhenItEnds() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        val first = engine.print()
        engine.print(image = FakeSource(null))
        engine.submit(Caller.OtherApp(listOf("com.example.stranger")), FakeSource(FakeImage(16, 3)), PrintOptions()) {}
        assertEquals("the refused app is not listed", 2, engine.jobs().size)

        worker.runNext()
        assertEquals(listOf(Status.OK), first.statuses)
        assertEquals("the printed job left; the bad image is still waiting", 1, engine.jobs().size)
        worker.runNext()
        assertTrue("the failed job left too", engine.jobs().isEmpty())
    }

    /** The stage moves on as the job does; a job printing says so. */
    @Test
    fun theStageFollowsTheJob() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        val seen = mutableListOf<JobStage>()
        transport.devices = emptyList()
        onPause = {
            seen += engine.jobs().single().stage
            transport.devices = listOf(device)
        }
        transport.connection.afterWrite = { seen += engine.jobs().single().stage }
        engine.print()
        worker.runAll()

        assertEquals(
            "looking for the printer, then printing the probe and the copy",
            listOf(JobStage.FINDING_PRINTER, JobStage.PRINTING, JobStage.PRINTING),
            seen,
        )
    }

    // --- Cancel, one test per stage (decision 2) ----------------------------

    /** A waiting job is removed: it answers CANCELLED at once, is never read, and the job ahead prints. */
    @Test
    fun aWaitingJobIsRemoved() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        val ahead = engine.print()
        val image = FakeSource(FakeImage(16, 5))
        val waiting = engine.print(image)

        assertEquals(CancelOutcome.REMOVED, engine.cancel(waiting.id!!))
        assertEquals("it answers before cancel returns", listOf(Status.CANCELLED), waiting.statuses)
        assertTrue(waiting.results.single().message!!.contains("nothing was printed"))
        assertEquals("its pipe is closed unread", 0 to 1, image.reads to image.closes)
        assertEquals(listOf(ahead.id), engine.jobs().map { it.id })

        worker.runAll()
        assertEquals(listOf(Status.OK), ahead.statuses)
        assertEquals("the removed job never answers again", listOf(Status.CANCELLED), waiting.statuses)
        assertEquals("only the job ahead was encoded", listOf(3), driver.encoded.map { it.first.height })
        assertTheNextJobPrints(engine, worker)
    }

    /** A job still looking for its printer stops between looks, without waiting out all four. */
    @Test
    fun aJobFindingThePrinterStopsBetweenLooks() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        transport.devices = emptyList()
        lateinit var job: Submitted
        val outcomes = mutableListOf<CancelOutcome>()
        onPause = { outcomes += engine.cancel(job.id!!) }
        job = engine.print()
        worker.runNext()

        assertEquals(listOf(CancelOutcome.STOPPING), outcomes)
        assertEquals(listOf(Status.CANCELLED), job.statuses)
        assertEquals("it stopped after the first look", 1, transport.looks)
        assertTrue(transport.connection.writes.isEmpty())

        onPause = {}
        transport.devices = listOf(device)
        assertTheNextJobPrints(engine, worker)
    }

    /**
     * A job held on Android's USB permission prompt stops when cancelled,
     * not after the 60 s limit. The fake transport waits as the real one
     * does, on an answer that never comes, so the job runs on its own thread
     * and the test cancels it from this one.
     */
    @Test
    fun aJobWaitingForUsbPermissionStops() {
        val thread = Executors.newSingleThreadExecutor()
        try {
            val engine = engine(thread)
            val waitingOnPrompt = CountDownLatch(1)
            val noAnswer = CountDownLatch(1)
            transport.openWithSignal = { _, signal ->
                signal.waitingForPermission()
                waitingOnPrompt.countDown()
                when (awaitPermissionAnswer(signal, totalMs = 10_000, stepMs = 5) { noAnswer.await(it, TimeUnit.MILLISECONDS) }) {
                    PermissionWait.CANCELLED -> OpenResult.Cancelled
                    else -> OpenResult.PermissionDenied
                }
            }
            val answered = CountDownLatch(1)
            val results = mutableListOf<PrintResult>()
            val id = engine.submit(shop, FakeSource(FakeImage(16, 3)), PrintOptions()) {
                results += it
                answered.countDown()
            }
            assertNotNull(id)

            assertTrue("the job reaches the prompt", waitingOnPrompt.await(5, TimeUnit.SECONDS))
            assertEquals(JobStage.WAITING_FOR_USB_PERMISSION, engine.jobs().single().stage)
            assertEquals(CancelOutcome.STOPPING, engine.cancel(id!!))
            assertTrue("it stops well inside the 10 s limit", answered.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(Status.CANCELLED), results.map { it.status })
            assertTrue(transport.connection.writes.isEmpty())

            transport.openWithSignal = null
            val next = CountDownLatch(1)
            val nextResults = mutableListOf<PrintResult>()
            engine.submit(shop, FakeSource(FakeImage(16, 3)), PrintOptions()) { nextResults += it; next.countDown() }
            assertTrue(next.await(5, TimeUnit.SECONDS))
            assertEquals("the next job prints", listOf(Status.OK), nextResults.map { it.status })
        } finally {
            thread.shutdownNow()
        }
    }

    /** A job printing several copies stops before the next copy, and says a label may be part-printed. */
    @Test
    fun aJobStopsBetweenCopies() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        lateinit var job: Submitted
        // Write 1 is the probe, write 2 the first copy.
        transport.connection.afterWrite = { writes -> if (writes == 2) engine.cancel(job.id!!) }
        job = engine.print(options = PrintOptions(copies = 3))
        worker.runNext()

        assertEquals(listOf(Status.CANCELLED), job.statuses)
        assertTrue(job.results.single().message!!.contains("1 of 3 copies"))
        assertTrue(job.results.single().message!!.contains("part-printed"))
        assertEquals("the probe and one copy; copies 2 and 3 never went", 2, transport.connection.writes.size)
        assertTrue("the connection is closed", transport.connection.closed)
        assertTheNextJobPrints(engine, worker)
    }

    /**
     * A job stops between USB chunks, and its connection is closed, so the
     * printer is released for the next job (decision 4).
     */
    @Test
    fun aJobStopsBetweenChunksAndClosesTheConnection() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        lateinit var job: Submitted
        val chunks = mutableListOf<ByteArray>()
        var closed = false
        transport.openWithSignal = { _, signal ->
            OpenResult.Opened(object : PrinterConnection {
                override fun send(bytes: ByteArray) = sendInChunks(bytes, 1, signal) { chunk ->
                    chunks += chunk
                    if (chunks.size == 2) engine.cancel(job.id!!)
                    chunk.size
                }

                override fun close() {
                    closed = true
                }
            })
        }
        job = engine.print()
        worker.runNext()

        assertEquals(listOf(Status.CANCELLED), job.statuses)
        assertEquals("the chunk in flight finished and no other started", 2, chunks.size)
        assertTrue("the connection is closed", closed)
        assertTheNextJobPrints(engine, worker)
    }

    /** Cancelling a job that has finished, or an id never issued, changes nothing. */
    @Test
    fun aFinishedJobIsAlreadyFinished() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        val job = engine.print()
        worker.runAll()

        assertEquals(CancelOutcome.ALREADY_FINISHED, engine.cancel(job.id!!))
        assertEquals(CancelOutcome.ALREADY_FINISHED, engine.cancel(9_999))
        assertEquals("it answered once, OK", listOf(Status.OK), job.statuses)
        assertTheNextJobPrints(engine, worker)
    }

    /** A cancelled job frees its place in the queue of [PrintEngine.MAX_JOBS] at once. */
    @Test
    fun aRemovedJobFreesItsPlaceInTheQueue() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        val jobs = List(PrintEngine.MAX_JOBS) { engine.print() }
        assertEquals(listOf(Status.BUSY), engine.print().statuses)

        engine.cancel(jobs.last().id!!)
        assertTrue("there is room again", engine.print().statuses.isEmpty())
    }
}
