/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.macrosv.openlabelprint.core.Caller
import io.github.macrosv.openlabelprint.core.PrintOptions
import io.github.macrosv.openlabelprint.core.Printer
import java.text.DateFormat
import java.util.Date

/**
 * The app's one screen: the printer it can see, a Test print, a way to the
 * system printing settings, and the apps allowed to print, each with Remove.
 *
 * It is also where a user lands when Android offers OpenLabelPrint for a
 * printer just plugged in, and where PROTOCOL.md sends a user whose app got
 * USB_PERMISSION_DENIED; so on opening it asks Android's USB permission for
 * any attached printer that lacks it.
 *
 * It extends the platform [Activity] and builds its views in code because
 * the build may use only what is already cached, and AndroidX is not
 * (Sprint 119, 2026-10-14).
 */
class MainActivity : Activity() {

    private lateinit var printerText: TextView
    private lateinit var testPrintButton: Button
    private lateinit var testPrintResult: TextView
    private lateinit var allowedList: LinearLayout

    /** Ask for USB permission once per visit, not again on every resume after a refusal. */
    private var askedForUsbPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(16)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        column.addView(heading(R.string.main_printer_heading))
        printerText = TextView(this).also { column.addView(it) }
        testPrintButton = Button(this).apply {
            text = getString(R.string.main_test_print)
            setOnClickListener { testPrint() }
        }
        column.addView(
            testPrintButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        testPrintResult = TextView(this).also { column.addView(it) }
        column.addView(heading(R.string.main_system_print_heading).apply { setPadding(0, dp(24), 0, dp(8)) })
        column.addView(TextView(this).apply { text = getString(R.string.main_system_print_detail) })
        column.addView(
            Button(this).apply {
                text = getString(R.string.main_open_print_settings)
                setOnClickListener { openPrintSettings() }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        column.addView(heading(R.string.main_allowed_heading).apply { setPadding(0, dp(24), 0, dp(8)) })
        allowedList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(allowedList)
        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (!askedForUsbPermission) {
            askedForUsbPermission = true
            askForUsbPermission()
        }
    }

    /** A printer plugged in while the screen is open arrives here (singleTop). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        askedForUsbPermission = false
    }

    private fun refresh() {
        val app = openLabelPrint
        val printers = app.engine.printers()
        printerText.text = when {
            printers.isNotEmpty() -> printers.joinToString("\n\n") { describe(it) }
            app.registry.drivers.isEmpty() -> getString(R.string.main_no_drivers)
            else -> getString(R.string.main_no_printer)
        }
        testPrintButton.isEnabled = printers.isNotEmpty()
        showAllowedApps()
    }

    private fun describe(printer: Printer): String {
        val permission = if (openLabelPrint.transport.hasPermission(printer.device)) {
            R.string.main_usb_permission_granted
        } else {
            R.string.main_usb_permission_missing
        }
        return getString(
            R.string.main_printer_line,
            printer.name,
            printer.driver.displayName,
            printer.driver.id,
            getString(permission),
        )
    }

    private fun askForUsbPermission() {
        val app = openLabelPrint
        val missing = app.engine.printers().filterNot { app.transport.hasPermission(it.device) }
        if (missing.isEmpty()) return
        // requestPermission blocks until the user answers Android's dialog.
        Thread({
            missing.forEach { app.transport.requestPermission(it.device) }
            runOnUiThread { if (!isFinishing) refresh() }
        }, "openlabelprint-usb-permission").start()
    }

    private fun testPrint() {
        val printer = openLabelPrint.engine.printers().firstOrNull()
        if (printer == null) {
            refresh()
            return
        }
        val label = TestLabel.draw(
            widthDots = printer.driver.printableWidthDots,
            dpi = printer.driver.dpi,
            title = getString(R.string.app_name),
            date = DateFormat.getDateTimeInstance().format(Date()),
        )
        testPrintButton.isEnabled = false
        testPrintResult.text = getString(R.string.main_test_print_sending)
        openLabelPrint.engine.submit(
            Caller.ThisApp,
            BitmapImageSource(label),
            PrintOptions(printerId = printer.id, jobName = "Test print"),
        ) { result ->
            runOnUiThread {
                testPrintResult.text = if (result.isOk) {
                    getString(R.string.main_test_print_ok)
                } else {
                    getString(R.string.main_test_print_failed, result.status, result.message.orEmpty())
                }
                if (!isFinishing) refresh()
            }
        }
    }

    /**
     * Android lists a newly installed print service as off until the user
     * switches it on, and offers no way for the app to do it, so the screen
     * takes the user there (coordinator, Sprint 124 decision 7, 2026-11-11).
     */
    private fun openPrintSettings() {
        try {
            startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            // Some trimmed-down builds of Android have no printing settings;
            // the general settings are the nearest place to look.
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun showAllowedApps() {
        allowedList.removeAllViews()
        val allowed = openLabelPrint.allowedApps.all()
        if (allowed.isEmpty()) {
            allowedList.addView(TextView(this).apply { text = getString(R.string.main_no_allowed_apps) })
            return
        }
        for (packageName in allowed) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                TextView(this).apply { text = getString(R.string.main_allowed_app, labelOf(packageName), packageName) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(Button(this).apply {
                text = getString(R.string.main_remove)
                setOnClickListener {
                    openLabelPrint.allowedApps.remove(packageName)
                    showAllowedApps()
                }
            })
            allowedList.addView(row)
        }
    }

    /**
     * The app's name, or its package when Android will not say: the app may
     * have been uninstalled, or (Android 11 and later) be hidden from us.
     */
    private fun labelOf(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        packageName
    }

    private fun heading(text: Int): TextView = TextView(this).apply {
        setText(text)
        textSize = 20f
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
