/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/**
 * A placeholder launcher screen, so that Sprint 119's skeleton has an APK to
 * assemble. Sprint 121 replaces it with the real printer screen.
 *
 * It extends the platform [Activity] rather than an AndroidX one because the
 * skeleton must build from the local cache alone, and AndroidX is not needed
 * to show one line of text.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = getString(R.string.app_name) })
    }
}
