/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.LabelPrinterDriver
import io.github.macrosv.openlabelprint.driver.Media
import io.github.macrosv.openlabelprint.driver.MonochromeImage
import io.github.macrosv.openlabelprint.driver.UsbId
import java.io.IOException
import java.util.concurrent.Executor

// Test doubles for the engine's boundaries. Sprint 120's real driver is
// built in parallel with this module, so the tests print with a fake one
// (Sprint 121's packet, 2026-10-14).

/** A driver that records what it encodes and returns a recognisable job. */
class FakeDriver(
    override val id: String = "fake",
    override val usbIds: Set<UsbId> = setOf(UsbId(0x1234, 0x0001)),
    override val printableWidthDots: Int = 16,
    private val probe: ByteArray? = byteArrayOf(0x1B, 'A'.code.toByte()),
) : LabelPrinterDriver {
    override val displayName: String = "Fake Printer"
    override val dpi: Int = 300
    override val media: List<Media> = listOf(
        Media("roll", "Continuous 57 mm", 57, Media.CONTINUOUS),
        Media("small", "Small 25 × 25 mm", 25, 25),
    )

    val encoded = mutableListOf<Pair<MonochromeImage, Media>>()

    override fun encode(label: MonochromeImage, media: Media): ByteArray {
        encoded += label to media
        return byteArrayOf(0x42, label.width.toByte(), label.height.toByte())
    }

    override fun probeBytes(): ByteArray? = probe
}

/** A bus holding whatever devices a test plugs in, recording every byte written. */
class FakeTransport(var devices: List<AttachedDevice> = emptyList()) : PrinterTransport {
    var openResult: (AttachedDevice) -> OpenResult = { OpenResult.Opened(connection) }

    /** When set, replaces [openResult] for a test that needs the job's signal. */
    var openWithSignal: ((AttachedDevice, JobSignal) -> OpenResult)? = null
    val connection = FakeConnection()
    var looks = 0

    override fun attachedDevices(): List<AttachedDevice> {
        looks++
        return devices
    }

    override fun open(device: AttachedDevice, signal: JobSignal): OpenResult =
        openWithSignal?.invoke(device, signal) ?: openResult(device)
}

class FakeConnection : PrinterConnection {
    val writes = mutableListOf<ByteArray>()
    var failOnWrite: Int? = null
    var closed = false

    /** Runs after each write, so a test can cancel the job between copies. */
    var afterWrite: (Int) -> Unit = {}

    override fun send(bytes: ByteArray) {
        if (failOnWrite == writes.size) throw IOException("the printer stopped answering")
        writes += bytes
        afterWrite(writes.size)
    }

    override fun close() {
        closed = true
    }
}

/** A picture drawn by a function, as the engine sees a decoded PNG. */
class FakeImage(
    override val width: Int,
    override val height: Int,
    private val luminance: (Int, Int) -> Int = { _, _ -> 255 },
) : LabelImage {
    override fun luminanceAt(x: Int, y: Int): Int = luminance(x, y)
}

/** An image source that remembers whether it was read and closed. */
class FakeSource(private val image: LabelImage?) : ImageSource {
    var reads = 0
    var closes = 0

    override fun read(): LabelImage? {
        reads++
        return image
    }

    override fun close() {
        closes++
    }
}

/** Holds jobs until the test runs them, so a test can see what is queued. */
class ManualExecutor : Executor {
    val pending = ArrayDeque<Runnable>()

    override fun execute(command: Runnable) {
        pending.addLast(command)
    }

    fun runNext() = pending.removeFirst().run()

    fun runAll() {
        while (pending.isNotEmpty()) runNext()
    }
}

class MemoryStore(initial: Set<String> = emptySet()) : StringSetStore {
    var values: Set<String> = initial

    override fun read(): Set<String> = values

    override fun write(values: Set<String>) {
        this.values = values
    }
}

/** A job signal a test cancels by hand. */
class FlagSignal : JobSignal {
    override var isCancelled: Boolean = false
    var permissionWaits = 0

    override fun waitingForPermission() {
        permissionWaits++
    }
}

/** A clock a test moves by hand. */
class FakeClock(var now: Long = 1_000) : () -> Long {
    override fun invoke(): Long = now
}
