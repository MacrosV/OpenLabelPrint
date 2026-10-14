/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import io.github.macrosv.openlabelprint.driver.LabelPrinterDriver

/**
 * THE LIST OF DRIVERS THIS APP SHIPS. A new printer's pull request adds its
 * driver module as an `implementation(project(...))` dependency in
 * `app/build.gradle.kts`, one line here, and its USB ids to
 * `res/xml/usb_device_filter.xml` (`DriverRegistryTest` fails until the
 * filter lists them). Drivers are modules in this one repo, so users
 * install one app (the user, 2026-10-14).
 *
 * Empty for now: Sprint 121 was built in parallel with the first driver
 * (Sprint 120), so the coordinator wires in
 * `io.github.macrosv.openlabelprint.driver.dymo.DymoLabelWriterDriver` (an
 * `object`, so no parentheses) here at integration, after adding
 * `implementation(project(":drivers:dymo-labelwriter"))` to
 * `app/build.gradle.kts`.
 */
val INSTALLED_DRIVERS: List<LabelPrinterDriver> = listOf(
    // DymoLabelWriterDriver,  <- the coordinator adds this at integration
)
