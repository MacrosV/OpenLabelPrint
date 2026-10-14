/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.driver

/**
 * A label stock a printer can print on, as a driver declares it and as the
 * service lists it to clients under the protocol's `media` key.
 *
 * @property id stable within its driver; the protocol's `mediaId` option
 *   names it.
 * @property name shown to the user, such as "Continuous 57 mm".
 * @property widthMm the stock's width in whole millimetres.
 * @property lengthMm one label's length in whole millimetres, or
 *   [CONTINUOUS] for a roll cut or torn to the length of each image. The
 *   protocol uses the same 0, so the service passes it through unchanged.
 */
data class Media(
    val id: String,
    val name: String,
    val widthMm: Int,
    val lengthMm: Int,
) {
    init {
        require(widthMm > 0) { "media $id has width $widthMm mm" }
        require(lengthMm >= 0) { "media $id has length $lengthMm mm" }
    }

    /** Whether this is a continuous roll rather than die-cut labels. */
    val isContinuous: Boolean get() = lengthMm == CONTINUOUS

    companion object {
        /** The [lengthMm] of continuous media. */
        const val CONTINUOUS: Int = 0
    }
}
