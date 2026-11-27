/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import io.github.macrosv.openlabelprint.driver.UsbId
import java.io.Closeable
import java.io.IOException

// The boundaries between the print engine and Android. USB, Binder and
// Bitmap sit behind these small interfaces so that every decision the
// service makes can be tested on a plain JVM; Robolectric and instrumented
// tests cannot run on the offline build machine (Sprint 121's packet,
// 2026-10-14).

/** A USB device attached now, whatever it is. */
data class AttachedDevice(
    /** Identifies the device while it stays plugged in, such as `/dev/bus/usb/001/004`. */
    val key: String,
    val usbId: UsbId,
    /** The name the device reports, or `null` when it reports none. */
    val productName: String?,
)

/** How opening a device went. */
sealed interface OpenResult {
    data class Opened(val connection: PrinterConnection) : OpenResult

    /** Android's USB permission for the device was refused or never answered. */
    data object PermissionDenied : OpenResult

    /** The device vanished, or has no bulk OUT endpoint, or could not be claimed. */
    data class Failed(val reason: String) : OpenResult

    /** The job was cancelled while the transport waited for the user to answer the permission prompt. */
    data object Cancelled : OpenResult
}

/** Reaches printers over some bus; production is USB. */
interface PrinterTransport {
    /** Every device attached now, printer or not. */
    fun attachedDevices(): List<AttachedDevice>

    /**
     * Opens [device] for writing, asking Android's USB permission first when
     * it has not been granted. May block until the user answers, so it is
     * only called on the print worker.
     *
     * [signal] belongs to the job doing the opening. The transport tells it
     * when it starts waiting on the permission prompt, gives up that wait
     * with [OpenResult.Cancelled] once the job is cancelled, and hands it to
     * the connection, which checks it between chunks (Sprint 142 decision 2).
     */
    fun open(device: AttachedDevice, signal: JobSignal): OpenResult
}

/** An open channel to one printer. */
interface PrinterConnection : Closeable {
    /**
     * Writes all of [bytes], checking the job's [JobSignal] between chunks.
     *
     * @throws JobCancelledException if the job is cancelled part-way.
     * @throws IOException if the transfer fails part-way.
     */
    @Throws(IOException::class)
    fun send(bytes: ByteArray)
}

/** A decoded picture, read pixel by pixel. */
interface LabelImage {
    val width: Int
    val height: Int

    /** Rec. 601 luminance, 0 (black) to 255 (white), with transparency as white. */
    fun luminanceAt(x: Int, y: Int): Int
}

/**
 * Where a job's picture comes from: a client's PNG over a file descriptor,
 * or the app's own test label. Always closed exactly once by the engine,
 * read or not, so a client's pipe never stays open.
 */
interface ImageSource : Closeable {
    /** The picture, or `null` when it does not decode. Called at most once. */
    fun read(): LabelImage?
}
