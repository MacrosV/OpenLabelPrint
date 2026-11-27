/*
 * Copyright 2026 macrosv
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy
 * of the License in protocol/LICENSE or at
 * http://www.apache.org/licenses/LICENSE-2.0
 */
package io.github.macrosv.openlabelprint.protocol

import java.lang.reflect.Modifier

// JUnit names are written out in full: the stand-alone check in CLAUDE.md
// flags every non-platform name this module brings in by keyword, tests
// included, and a test framework is the one such name the module needs.

/**
 * The contract's strings are what two separately built apps agree on, so a
 * collision between two of them would make one meaning silently read as
 * another. These tests read the constants by reflection, so a constant added
 * later is checked without anyone remembering to list it here.
 */
class OpenLabelPrintContractTest {

    /** Every `const val` String declared directly on [holder]. */
    private fun stringConstants(holder: Class<*>): Map<String, String> =
        holder.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .associate { it.name to it.get(null) as String }

    /**
     * A client tells success from each kind of failure by the status string
     * alone, so no two statuses may share a value.
     */
    @org.junit.Test
    fun everyStatusIsDistinct() {
        val statuses = stringConstants(OpenLabelPrintContract.Status::class.java)
        org.junit.Assert.assertEquals(
            "the eight statuses of protocol version 1 are all declared",
            setOf("OK", "NOT_ALLOWED", "NO_PRINTER", "USB_PERMISSION_DENIED", "BAD_IMAGE", "PRINTER_ERROR", "BUSY", "CANCELLED"),
            statuses.keys,
        )
        org.junit.Assert.assertEquals(
            "two statuses with one value would make a failure read as another kind",
            statuses.size,
            statuses.values.toSet().size,
        )
    }

    /**
     * [OpenLabelPrintContract.Status.ALL] is what a service or client uses to
     * recognise a known status; one missing from it would be treated as an
     * unknown status, which a client reads as failure.
     */
    @org.junit.Test
    fun allListsEveryStatus() {
        val statuses = stringConstants(OpenLabelPrintContract.Status::class.java).values.toSet()
        org.junit.Assert.assertEquals(
            "Status.ALL must list exactly the declared statuses",
            statuses,
            OpenLabelPrintContract.Status.ALL.toSet(),
        )
        org.junit.Assert.assertEquals(
            "Status.ALL must not repeat a status",
            statuses.size,
            OpenLabelPrintContract.Status.ALL.size,
        )
    }

    /**
     * Each Bundle carries keys from exactly one group plus `protocolVersion`;
     * a repeated key inside a group would let two fields overwrite each other.
     */
    @org.junit.Test
    fun keysAreDistinctWithinEachBundle() {
        val groups = listOf(
            OpenLabelPrintContract.PrinterListKeys::class.java,
            OpenLabelPrintContract.PrinterKeys::class.java,
            OpenLabelPrintContract.MediaKeys::class.java,
            OpenLabelPrintContract.OptionKeys::class.java,
            OpenLabelPrintContract.ResultKeys::class.java,
        )
        for (group in groups) {
            val keys = stringConstants(group).values + OpenLabelPrintContract.KEY_PROTOCOL_VERSION
            org.junit.Assert.assertEquals(
                "${group.simpleName} repeats a key or reuses protocolVersion",
                keys.size,
                keys.toSet().size,
            )
        }
    }

    /**
     * The action strings are how a client finds the app at all, and Lotkeeper
     * copies them by value; they are fixed by the design note (decision 6,
     * 2026-10-14) and must never change.
     */
    @org.junit.Test
    fun actionsAreTheOnesTheDesignNoteFixed() {
        org.junit.Assert.assertEquals(
            "io.github.macrosv.openlabelprint.action.BIND_PRINT_SERVICE",
            OpenLabelPrintContract.ACTION_BIND_PRINT_SERVICE,
        )
        org.junit.Assert.assertEquals(
            "io.github.macrosv.openlabelprint.action.REQUEST_ACCESS",
            OpenLabelPrintContract.ACTION_REQUEST_ACCESS,
        )
        org.junit.Assert.assertEquals("protocol version 1 is the first", 1, OpenLabelPrintContract.PROTOCOL_VERSION)
    }
}
