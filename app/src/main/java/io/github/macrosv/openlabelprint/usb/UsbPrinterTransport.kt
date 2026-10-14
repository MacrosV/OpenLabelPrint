/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import io.github.macrosv.openlabelprint.core.AttachedDevice
import io.github.macrosv.openlabelprint.core.OpenResult
import io.github.macrosv.openlabelprint.core.PrinterConnection
import io.github.macrosv.openlabelprint.core.PrinterTransport
import io.github.macrosv.openlabelprint.driver.UsbId
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * USB for every driver: Lotkeeper's `DymoUsbTransport` with the DYMO ids
 * taken out, since which devices are printers is now the driver registry's
 * business (design note, decision 9, 2026-10-14).
 *
 * It keeps that transport's behaviour where the hardware taught it something:
 * the permission broadcast, the 5-second transfer timeout, and chunked bulk
 * writes of at least 64 bytes. It blocks rather than suspends, because it
 * only ever runs on the print engine's single worker thread.
 */
class UsbPrinterTransport(context: Context) : PrinterTransport {

    companion object {
        private const val TAG = "UsbPrinterTransport"
        private const val TRANSFER_TIMEOUT_MS = 5000

        /**
         * How long to wait for the user to answer Android's USB permission
         * dialog. Long enough to read it; short enough that a dialog nobody
         * sees (the phone in a pocket) does not hold the queue for ever.
         */
        private const val PERMISSION_WAIT_SECONDS = 60L
    }

    private val context = context.applicationContext
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val permissionAction = "${this.context.packageName}.USB_PERMISSION"

    override fun attachedDevices(): List<AttachedDevice> =
        usbManager.deviceList.values.map { device ->
            AttachedDevice(device.deviceName, UsbId(device.vendorId, device.productId), device.productName)
        }

    /** Whether Android already lets this app use [device], so the screen can say so. */
    fun hasPermission(device: AttachedDevice): Boolean =
        find(device)?.let(usbManager::hasPermission) ?: false

    override fun open(device: AttachedDevice): OpenResult {
        val usbDevice = find(device) ?: return OpenResult.Failed("${device.key} is no longer attached")
        if (!requestPermission(usbDevice)) return OpenResult.PermissionDenied
        return openConnection(usbDevice)
    }

    /**
     * Asks for permission when needed and blocks until the user answers, so
     * the app's screen calls it from a background thread. Opening the app
     * with the printer attached is how a user recovers from
     * USB_PERMISSION_DENIED (PROTOCOL.md).
     */
    fun requestPermission(device: AttachedDevice): Boolean =
        find(device)?.let(::requestPermission) ?: false

    private fun find(device: AttachedDevice): UsbDevice? = usbManager.deviceList[device.key]

    private fun requestPermission(device: UsbDevice): Boolean {
        if (usbManager.hasPermission(device)) return true

        val answered = CountDownLatch(1)
        val granted = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != permissionAction) return
                granted.set(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                answered.countDown()
            }
        }
        val filter = IntentFilter(permissionAction)
        // Android 13 and later refuse an unflagged receiver for an app's own
        // broadcast once the app targets 34; the answer comes from our own
        // PendingIntent, so the receiver need not be exported.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        try {
            // Mutable so that Android can add EXTRA_PERMISSION_GRANTED, and
            // explicit (setPackage) because Android 14 refuses a mutable
            // PendingIntent around an implicit intent.
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val intent = Intent(permissionAction).setPackage(context.packageName)
            usbManager.requestPermission(device, PendingIntent.getBroadcast(context, 0, intent, flags))
            if (!answered.await(PERMISSION_WAIT_SECONDS, TimeUnit.SECONDS)) {
                Log.w(TAG, "nobody answered the USB permission dialog for ${device.deviceName}")
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            context.unregisterReceiver(receiver)
        }
        Log.d(TAG, "USB permission for ${device.deviceName}: granted=${granted.get()}")
        return granted.get()
    }

    /**
     * Claims the first interface with a bulk OUT endpoint. Lotkeeper always
     * used interface 0, which is right for the LabelWriter; searching keeps
     * a printer whose print interface is not first from failing for no
     * reason.
     */
    private fun openConnection(device: UsbDevice): OpenResult {
        val (intf, endpoint) = (0 until device.interfaceCount)
            .asSequence()
            .map { device.getInterface(it) }
            .mapNotNull { intf -> bulkOut(intf)?.let { intf to it } }
            .firstOrNull()
            ?: return OpenResult.Failed("${device.deviceName} has no bulk OUT endpoint")

        val conn = usbManager.openDevice(device)
            ?: return OpenResult.Failed("Android would not open ${device.deviceName}")
        if (!conn.claimInterface(intf, true)) {
            conn.close()
            return OpenResult.Failed("could not claim interface ${intf.id} of ${device.deviceName}")
        }
        Log.d(TAG, "opened ${device.deviceName}: bulk OUT 0x${endpoint.address.toString(16)}, max packet ${endpoint.maxPacketSize}")
        return OpenResult.Opened(UsbPrinterConnection(conn, intf, endpoint))
    }

    private fun bulkOut(intf: UsbInterface): UsbEndpoint? =
        (0 until intf.endpointCount)
            .map { intf.getEndpoint(it) }
            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }

    private class UsbPrinterConnection(
        private val connection: UsbDeviceConnection,
        private val intf: UsbInterface,
        private val endpoint: UsbEndpoint,
    ) : PrinterConnection {

        override fun send(bytes: ByteArray) {
            val chunkSize = endpoint.maxPacketSize.coerceAtLeast(64)
            var offset = 0
            while (offset < bytes.size) {
                val length = minOf(chunkSize, bytes.size - offset)
                val chunk = bytes.copyOfRange(offset, offset + length)
                val transferred = connection.bulkTransfer(endpoint, chunk, chunk.size, TRANSFER_TIMEOUT_MS)
                if (transferred < 0) throw IOException("bulk transfer failed at byte $offset of ${bytes.size}")
                offset += transferred
            }
        }

        override fun close() {
            connection.releaseInterface(intf)
            connection.close()
        }
    }
}
