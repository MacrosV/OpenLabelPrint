/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.app.Application
import android.content.Context
import android.util.Log
import io.github.macrosv.openlabelprint.core.AllowedApps
import io.github.macrosv.openlabelprint.core.DriverRegistry
import io.github.macrosv.openlabelprint.core.PrintEngine
import io.github.macrosv.openlabelprint.core.StringSetStore
import io.github.macrosv.openlabelprint.usb.UsbPrinterTransport
import java.util.concurrent.Executors

/**
 * Holds the one print engine for the process.
 *
 * The service and the app's screen must share a single engine, and so a
 * single queue and worker thread; two engines could write to one printer
 * at once and interleave two labels.
 */
class OpenLabelPrintApp : Application() {

    val registry: DriverRegistry by lazy { DriverRegistry(INSTALLED_DRIVERS) }
    val transport: UsbPrinterTransport by lazy { UsbPrinterTransport(this) }
    val allowedApps: AllowedApps by lazy { AllowedApps(SharedPreferencesStringSetStore(this, "allowed_apps", "packages")) }

    val engine: PrintEngine by lazy {
        PrintEngine(
            registry = registry,
            transport = transport,
            allowedApps = allowedApps,
            worker = Executors.newSingleThreadExecutor { Thread(it, "openlabelprint-jobs") },
            log = { Log.i("OpenLabelPrint", it) },
        )
    }
}

/** The app's [OpenLabelPrintApp], from any of its components. */
val Context.openLabelPrint: OpenLabelPrintApp get() = applicationContext as OpenLabelPrintApp

/**
 * A string set in SharedPreferences. Writes go through `apply`, which
 * updates the in-memory copy at once, so a read straight after a write sees
 * it.
 */
class SharedPreferencesStringSetStore(context: Context, file: String, private val key: String) : StringSetStore {
    private val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    // SharedPreferences hands out its own set, which must not be modified, so
    // both directions copy.
    override fun read(): Set<String> = prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()

    override fun write(values: Set<String>) {
        prefs.edit().putStringSet(key, HashSet(values)).apply()
    }
}
