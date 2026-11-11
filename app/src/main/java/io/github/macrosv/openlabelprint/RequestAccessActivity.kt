/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Asks the user, once, whether the app that started this may print without
 * asking again (design note, decision 7, 2026-10-14).
 *
 * The asking app is `getCallingPackage()`, which Android sets only when the
 * activity was started for a result; PROTOCOL.md tells clients to do that.
 * Started any other way there is no caller to trust, so the activity answers
 * RESULT_CANCELED without showing anything. Android vouches for that package
 * name, so an app cannot ask on another's behalf.
 *
 * The answer replaces any earlier one: Allow records the package, and
 * Don't allow removes it if it was there.
 */
class RequestAccessActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)

        val caller = callingPackage
        if (caller == null || caller == packageName) {
            finish()
            return
        }
        val allowedApps = openLabelPrint.allowedApps
        if (allowedApps.isAllowed(caller)) {
            // Already allowed, perhaps from another of the caller's screens;
            // asking again would only be noise.
            setResult(RESULT_OK)
            finish()
            return
        }

        val (label, icon) = try {
            val info = packageManager.getApplicationInfo(caller, 0)
            packageManager.getApplicationLabel(info).toString() to packageManager.getApplicationIcon(info)
        } catch (e: PackageManager.NameNotFoundException) {
            caller to null
        }

        val pad = dp(24)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, dp(12))
        }
        if (icon != null) {
            root.addView(
                ImageView(this).apply { setImageDrawable(icon) },
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(16) },
            )
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.request_access_question, label)
            textSize = 20f
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.request_access_detail, label)
            setPadding(0, dp(12), 0, dp(12))
        })
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        buttons.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = getString(R.string.request_access_deny)
            setOnClickListener {
                allowedApps.remove(caller)
                setResult(RESULT_CANCELED)
                finish()
            }
        })
        buttons.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = getString(R.string.request_access_allow)
            setOnClickListener {
                allowedApps.allow(caller)
                setResult(RESULT_OK)
                finish()
            }
        })
        root.addView(buttons)
        // Scrolls, so the buttons stay reachable on a short screen or with
        // large system text.
        setContentView(ScrollView(this).apply { addView(root) })
        // A dialog-themed activity wraps its content, and on the S30 tablet
        // that came out a few characters wide, with Allow pushed off-screen
        // (user, 2026-11-11). Give the window a real width: 90% of the
        // screen, but no wider than reads comfortably.
        val width = minOf((resources.displayMetrics.widthPixels * 0.9).toInt(), dp(480))
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
