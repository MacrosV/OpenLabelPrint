/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.UsbId
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract.Status
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/**
 * The print service's decisions, as PROTOCOL.md promises them to a client:
 * not allowed, bad image, too wide, no printer, the USB outcomes, OK, and the
 * queue of [PrintEngine.MAX_JOBS].
 */
class PrintEngineTest {

    private val shop = Caller.OtherApp(listOf("com.example.shop"))
    private val driver = FakeDriver()
    private val printerDevice = AttachedDevice("/dev/bus/usb/001/004", UsbId(0x1234, 0x0001), "LabelWriter 450")
    private val keyboard = AttachedDevice("/dev/bus/usb/001/002", UsbId(0x046D, 0xC31C), "Keyboard")
    private val transport = FakeTransport(listOf(keyboard, printerDevice))
    private val allowed = AllowedApps(MemoryStore(setOf("com.example.shop")))
    private val pauses = mutableListOf<Long>()

    private fun engine(worker: Executor = Executor { it.run() }) =
        PrintEngine(DriverRegistry(listOf(driver)), transport, allowed, worker, pause = { pauses += it })

    /** Submits one print and returns every result it produced. */
    private fun print(
        image: ImageSource = FakeSource(FakeImage(16, 3)),
        options: PrintOptions = PrintOptions(),
        caller: Caller = shop,
        engine: PrintEngine = engine(),
    ): List<PrintResult> {
        val results = mutableListOf<PrintResult>()
        engine.submit(caller, image, options) { results += it }
        return results
    }

    // --- Allow-once ---------------------------------------------------------

    /** An app the user has not allowed prints nothing and its image is never read. */
    @Test
    fun anAppNotAllowedGetsNotAllowedAndNothingIsRead() {
        val source = FakeSource(FakeImage(16, 3))
        val results = print(source, caller = Caller.OtherApp(listOf("com.example.stranger")))
        assertEquals(listOf(Status.NOT_ALLOWED), results.map { it.status })
        assertEquals("the image of a refused app is not read", 0, source.reads)
        assertEquals("but its pipe is closed", 1, source.closes)
        assertTrue("nothing reaches the printer", transport.connection.writes.isEmpty())
    }

    /** The app's own Test print needs no permission. */
    @Test
    fun theAppItselfIsAlwaysAllowed() {
        val results = print(caller = Caller.ThisApp, engine = PrintEngine(DriverRegistry(listOf(driver)), transport, AllowedApps(MemoryStore()), { it.run() }))
        assertEquals(listOf(Status.OK), results.map { it.status })
    }

    // --- The image ----------------------------------------------------------

    @Test
    fun anUndecodableImageIsBadImage() {
        val source = FakeSource(null)
        val results = print(source)
        assertEquals(listOf(Status.BAD_IMAGE), results.map { it.status })
        assertEquals(1, source.closes)
        assertTrue(transport.connection.writes.isEmpty())
    }

    @Test
    fun anEmptyImageIsBadImage() {
        assertEquals(listOf(Status.BAD_IMAGE), print(FakeSource(FakeImage(0, 0))).map { it.status })
    }

    /** A wider image is refused, never cropped (design note, decision 8). */
    @Test
    fun anImageWiderThanThePrinterIsBadImage() {
        val results = print(FakeSource(FakeImage(driver.printableWidthDots + 1, 3)))
        assertEquals(listOf(Status.BAD_IMAGE), results.map { it.status })
        assertTrue("the driver is never asked to encode it", driver.encoded.isEmpty())
        assertTrue(transport.connection.writes.isEmpty())
    }

    /** Exactly the printable width is fine. */
    @Test
    fun anImageExactlyAsWideAsThePrinterPrints() {
        assertEquals(listOf(Status.OK), print(FakeSource(FakeImage(driver.printableWidthDots, 3))).map { it.status })
    }

    // --- The printer --------------------------------------------------------

    /** No supported device attached: NO_PRINTER after looking a few times for a slow hub. */
    @Test
    fun noSupportedPrinterIsNoPrinterAfterLookingAgain() {
        transport.devices = listOf(keyboard)
        val results = print()
        assertEquals(listOf(Status.NO_PRINTER), results.map { it.status })
        assertEquals(PrintEngine.PRINTER_LOOKS, transport.looks)
        assertEquals(List(PrintEngine.PRINTER_LOOKS - 1) { PrintEngine.PRINTER_LOOK_PAUSE_MS }, pauses)
    }

    @Test
    fun anUnknownPrinterIdIsNoPrinter() {
        assertEquals(listOf(Status.NO_PRINTER), print(options = PrintOptions(printerId = "usb:/nowhere")).map { it.status })
    }

    @Test
    fun aKnownPrinterIdPrints() {
        val id = engine().printers().single().id
        assertEquals(listOf(Status.OK), print(options = PrintOptions(printerId = id)).map { it.status })
    }

    /** Only devices a driver claims are printers, and they report the device's own name. */
    @Test
    fun printersListsOnlyDevicesADriverClaims() {
        val printers = engine().printers()
        assertEquals(1, printers.size)
        assertEquals("LabelWriter 450", printers.single().name)
        assertEquals("fake", printers.single().driver.id)
    }

    @Test
    fun aRefusedUsbPermissionIsUsbPermissionDenied() {
        transport.openResult = { OpenResult.PermissionDenied }
        assertEquals(listOf(Status.USB_PERMISSION_DENIED), print().map { it.status })
    }

    @Test
    fun aDeviceThatWillNotOpenIsPrinterError() {
        transport.openResult = { OpenResult.Failed("no bulk OUT endpoint") }
        assertEquals(listOf(Status.PRINTER_ERROR), print().map { it.status })
    }

    /** A transfer that fails part-way is PRINTER_ERROR, and the connection is still closed. */
    @Test
    fun aTransferFailingPartWayIsPrinterError() {
        transport.connection.failOnWrite = 2 // the probe, the first copy, then the second fails
        val results = print(options = PrintOptions(copies = 3))
        assertEquals(listOf(Status.PRINTER_ERROR), results.map { it.status })
        assertTrue(results.single().message!!.contains("1 of 3"))
        assertTrue(transport.connection.closed)
    }

    /** A driver that throws answers the client rather than leaving it waiting. */
    @Test
    fun aDriverThatThrowsIsPrinterError() {
        val broken = object : io.github.macrosv.openlabelprint.driver.LabelPrinterDriver by driver {
            override fun encode(
                label: io.github.macrosv.openlabelprint.driver.MonochromeImage,
                media: io.github.macrosv.openlabelprint.driver.Media,
            ): ByteArray = throw IllegalStateException("bug")
        }
        val engine = PrintEngine(DriverRegistry(listOf(broken)), transport, allowed, { it.run() })
        assertEquals(listOf(Status.PRINTER_ERROR), print(engine = engine).map { it.status })
    }

    // --- OK -----------------------------------------------------------------

    /**
     * The good path: the probe once, then one encoding per copy (Sprint 119's
     * contract), thresholded with the shared Monochrome rule, on the default
     * medium, and the image closed.
     */
    @Test
    fun okSendsTheProbeThenEachCopy() {
        val source = FakeSource(FakeImage(16, 3) { x, _ -> if (x == 0) 0 else 255 })
        val results = print(source, PrintOptions(copies = 2))
        assertEquals(listOf(Status.OK), results.map { it.status })
        val writes = transport.connection.writes
        assertEquals(3, writes.size)
        assertArrayEquals("the status request goes first", byteArrayOf(0x1B, 'A'.code.toByte()), writes[0])
        assertArrayEquals(byteArrayOf(0x42, 16, 3), writes[1])
        assertArrayEquals(writes[1], writes[2])
        val (rows, media) = driver.encoded.single()
        assertTrue("column 0 is black", rows.isBlack(0, 0))
        assertTrue("column 1 is white", !rows.isBlack(1, 0))
        assertEquals("roll", media.id)
        assertEquals(1, source.closes)
        assertTrue(transport.connection.closed)
    }

    @Test
    fun aDriverWithoutAProbeSendsOnlyTheCopies() {
        val quiet = FakeDriver(probe = null)
        val engine = PrintEngine(DriverRegistry(listOf(quiet)), transport, allowed, { it.run() })
        assertEquals(listOf(Status.OK), print(engine = engine).map { it.status })
        assertEquals(1, transport.connection.writes.size)
    }

    @Test
    fun aNamedMediumIsUsedAndAnUnknownOneFallsBackToTheFirst() {
        print(options = PrintOptions(mediaId = "small"))
        print(options = PrintOptions(mediaId = "no-such"))
        assertEquals(listOf("small", "roll"), driver.encoded.map { it.second.id })
    }

    // --- The queue ----------------------------------------------------------

    /** A second job while one runs is queued, not refused, and each answers once. */
    @Test
    fun jobsQueueAndRunOneAtATime() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        val first = print(engine = engine)
        val second = print(engine = engine)
        assertTrue("nothing has answered before the worker runs", first.isEmpty() && second.isEmpty())
        worker.runNext()
        assertEquals(listOf(Status.OK), first.map { it.status })
        assertTrue(second.isEmpty())
        worker.runNext()
        assertEquals(listOf(Status.OK), second.map { it.status })
    }

    /** BUSY only once MAX_JOBS are outstanding, and room returns as jobs finish. */
    @Test
    fun aFullQueueAnswersBusyUntilAJobFinishes() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        repeat(PrintEngine.MAX_JOBS) { assertTrue(print(engine = engine).isEmpty()) }
        val source = FakeSource(FakeImage(16, 3))
        assertEquals(listOf(Status.BUSY), print(source, engine = engine).map { it.status })
        assertEquals("a refused job's pipe is closed unread", 0 to 1, source.reads to source.closes)

        worker.runNext()
        assertTrue("one finished, so one more fits", print(engine = engine).isEmpty())
        assertEquals(PrintEngine.MAX_JOBS, worker.pending.size)
    }

    /** NOT_ALLOWED does not take a place in the queue. */
    @Test
    fun refusedAppsDoNotFillTheQueue() {
        val worker = ManualExecutor()
        val engine = engine(worker)
        repeat(20) { print(caller = Caller.OtherApp(listOf("x")), engine = engine) }
        assertTrue(worker.pending.isEmpty())
        assertTrue(print(engine = engine).isEmpty())
    }

    /** A client that died while printing must not stop the next job. */
    @Test
    fun aCallbackThatThrowsDoesNotEscape() {
        val engine = engine()
        engine.submit(shop, FakeSource(FakeImage(16, 3)), PrintOptions()) { throw IllegalStateException("client gone") }
        assertEquals(listOf(Status.OK), print(engine = engine).map { it.status })
    }

    // --- Options ------------------------------------------------------------

    @Test
    fun optionsApplyTheProtocolDefaults() {
        assertEquals(PrintOptions(copies = 1), PrintOptions.of(null, null, null, null))
        assertEquals(1, PrintOptions.of(null, null, 0, null).copies)
        assertEquals(1, PrintOptions.of(null, null, -3, null).copies)
        assertEquals(4, PrintOptions.of(null, null, 4, null).copies)
        assertEquals(PrintOptions(), PrintOptions.of(" ", "", null, null))
    }
}
