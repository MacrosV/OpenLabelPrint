/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The allow-once list (design note, decision 7). */
class AllowedAppsTest {

    /** No app may print until the user has allowed it. */
    @Test
    fun nothingIsAllowedAtFirst() {
        val apps = AllowedApps(MemoryStore())
        assertFalse(apps.isAllowed("com.example.shop"))
        assertEquals(emptyList<String>(), apps.all())
    }

    /** Allowing is recorded in the store, so it survives the process. */
    @Test
    fun allowingPersistsThroughTheStore() {
        val store = MemoryStore()
        AllowedApps(store).allow("com.example.shop")
        assertTrue("a second instance over the same store sees the app", AllowedApps(store).isAllowed("com.example.shop"))
    }

    /** One of the packages sharing a caller's uid being allowed is enough. */
    @Test
    fun anyPackageOfTheCallersUidCounts() {
        val apps = AllowedApps(MemoryStore(setOf("com.example.shop")))
        assertTrue(apps.isAllowed(listOf("com.example.helper", "com.example.shop")))
        assertFalse(apps.isAllowed(listOf("com.example.helper")))
        assertFalse("a uid with no packages is never allowed", apps.isAllowed(emptyList()))
    }

    /** Remove withdraws the permission and leaves other apps alone. */
    @Test
    fun removeWithdrawsOnlyThatApp() {
        val apps = AllowedApps(MemoryStore())
        apps.allow("b.second")
        apps.allow("a.first")
        apps.remove("b.second")
        assertFalse(apps.isAllowed("b.second"))
        assertEquals(listOf("a.first"), apps.all())
    }

    /** The screen lists apps in a stable, sorted order. */
    @Test
    fun allIsSorted() {
        val apps = AllowedApps(MemoryStore(setOf("c", "a", "b")))
        assertEquals(listOf("a", "b", "c"), apps.all())
    }
}
