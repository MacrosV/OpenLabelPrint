/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

/**
 * Somewhere to keep one set of strings across restarts. Production backs it
 * with SharedPreferences; tests keep it in memory.
 */
interface StringSetStore {
    fun read(): Set<String>
    fun write(values: Set<String>)
}

/**
 * The apps the user has allowed to print without asking.
 *
 * Without this list any installed app could bind the service and print
 * silently, so a print from an app not on it answers NOT_ALLOWED until the
 * user allows it once through the REQUEST_ACCESS screen (design note,
 * decision 7, 2026-10-14). Apps are recorded by package name, because that is
 * what Android can tell us about a caller.
 *
 * Thread safety: the service reads this on binder threads while the screens
 * change it on the main thread, so every operation holds the instance's lock.
 */
class AllowedApps(private val store: StringSetStore) {

    /** Whether any of [packages] (the packages sharing the caller's uid) is allowed. */
    @Synchronized
    fun isAllowed(packages: Collection<String>): Boolean {
        val allowed = store.read()
        return packages.any { it in allowed }
    }

    /** Whether [packageName] is allowed. */
    fun isAllowed(packageName: String): Boolean = isAllowed(listOf(packageName))

    @Synchronized
    fun allow(packageName: String) {
        store.write(store.read() + packageName)
    }

    /** Withdraws the permission; the app's next print answers NOT_ALLOWED again. */
    @Synchronized
    fun remove(packageName: String) {
        store.write(store.read() - packageName)
    }

    /** The allowed package names, sorted so the screen lists them in a stable order. */
    @Synchronized
    fun all(): List<String> = store.read().sorted()
}
