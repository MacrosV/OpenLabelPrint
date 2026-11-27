/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import io.github.macrosv.openlabelprint.core.Caller
import io.github.macrosv.openlabelprint.core.ImageSource
import io.github.macrosv.openlabelprint.core.LabelImage
import io.github.macrosv.openlabelprint.protocol.IOpenLabelPrint
import io.github.macrosv.openlabelprint.protocol.IPrintCallback
import io.github.macrosv.openlabelprint.protocol.OpenLabelPrintContract

/**
 * The bound service other apps print through (design note, decision 6,
 * 2026-10-14).
 *
 * It does as little as it can on the binder thread: work out who is calling,
 * which only works there, and hand the job to the shared [PrintEngine]
 * (io.github.macrosv.openlabelprint.core.PrintEngine), which decides
 * everything else and answers through the callback.
 */
class PrintService : Service() {

    private val binder = object : IOpenLabelPrint.Stub() {

        override fun protocolVersion(): Int = OpenLabelPrintContract.PROTOCOL_VERSION

        /** Open to any caller, so an app can show what is attached before it is allowed (Sprint 119). */
        override fun listPrinters(): Bundle = printersBundle(openLabelPrint.engine.printers())

        override fun print(png: ParcelFileDescriptor?, options: Bundle?, callback: IPrintCallback?) {
            // Binder only knows the calling uid during this call, so resolve
            // it to packages now, before the job leaves this thread.
            val packages = packageManager.getPackagesForUid(Binder.getCallingUid())?.toList().orEmpty()
            // A missing descriptor still goes through the engine, so that an
            // app not yet allowed hears NOT_ALLOWED first, as it always does.
            val image = png?.let(::PngImageSource) ?: NoImage
            openLabelPrint.engine.submit(Caller.OtherApp(packages), image, printOptionsOf(options), labelOf(packages)) { result ->
                deliver(callback, resultBundle(result))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    /**
     * The name the job list shows for the calling app, such as "Lotkeeper"
     * (Sprint 142 decision 1), or its package when Android will not say.
     * `null` lets the engine fall back for a uid with no package.
     */
    private fun labelOf(packages: List<String>): String? {
        val first = packages.firstOrNull() ?: return null
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(first, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            first
        }
    }

    private fun deliver(callback: IPrintCallback?, result: Bundle) {
        try {
            callback?.onResult(result)
        } catch (e: RemoteException) {
            // The client went away before its result arrived; the label may
            // still have printed, and there is nobody left to tell.
            Log.w("OpenLabelPrint", "a client died before its print result arrived", e)
        }
    }
}

/** What a `print` without a file descriptor reads: nothing, so BAD_IMAGE. */
private object NoImage : ImageSource {
    override fun read(): LabelImage? = null

    override fun close() = Unit
}
