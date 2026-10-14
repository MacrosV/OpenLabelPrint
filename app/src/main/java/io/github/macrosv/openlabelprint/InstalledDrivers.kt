/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import io.github.macrosv.openlabelprint.driver.LabelPrinterDriver
import io.github.macrosv.openlabelprint.driver.dymo.DymoLabelWriterDriver

/**
 * THE LIST OF DRIVERS THIS APP SHIPS. A new printer's pull request adds its
 * driver module as an `implementation(project(...))` dependency in
 * `app/build.gradle.kts`, one line here, and its USB ids to
 * `res/xml/usb_device_filter.xml` (`DriverRegistryTest` fails until the
 * filter lists them). Drivers are modules in this one repo, so users
 * install one app (the user, 2026-10-14).
 */
val INSTALLED_DRIVERS: List<LabelPrinterDriver> = listOf(
    DymoLabelWriterDriver,
)
