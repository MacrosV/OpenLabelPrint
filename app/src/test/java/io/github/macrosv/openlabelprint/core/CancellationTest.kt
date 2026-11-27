/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * The two check points inside the USB transport (Sprint 142 decision 2):
 * between chunks, and every step of the wait for Android's USB permission
 * answer. The transport is Android code and cannot run here, so its loops
 * live in `core` and are tested on their own.
 */
class CancellationTest {

    private val signal = FlagSignal()

    /** Without a cancel, every byte goes, in chunks no larger than asked. */
    @Test
    fun everyChunkIsSentWhenNothingCancels() {
        val chunks = mutableListOf<ByteArray>()
        sendInChunks(ByteArray(10) { it.toByte() }, 4, signal) { chunks += it; it.size }
        assertEquals(listOf(4, 4, 2), chunks.map { it.size })
        assertEquals((0 until 10).toList(), chunks.flatMap { c -> c.map { it.toInt() } })
    }

    /**
     * A cancel during one chunk lets that chunk finish, since Android owns it
     * by then, and stops before the next one.
     */
    @Test
    fun aCancelStopsBeforeTheNextChunk() {
        var chunks = 0
        try {
            sendInChunks(ByteArray(10), 2, signal) {
                chunks++
                if (chunks == 2) signal.isCancelled = true
                it.size
            }
            fail("a cancelled send must not return as if it had finished")
        } catch (e: JobCancelledException) {
            assertEquals("the chunk in flight finished; no more were started", 2, chunks)
        }
    }

    /** A failed transfer is a failure, not a cancel, so the client hears PRINTER_ERROR. */
    @Test
    fun aFailedTransferIsAnIoErrorNotACancel() {
        try {
            sendInChunks(ByteArray(10), 4, signal) { -1 }
            fail("a failed transfer must throw")
        } catch (e: JobCancelledException) {
            fail("a failed transfer is not a cancel")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("byte 0 of 10"))
        }
    }

    /** An answer ends the wait at the step it arrives in. */
    @Test
    fun anAnswerEndsTheWait() {
        var steps = 0
        val outcome = awaitPermissionAnswer(signal, totalMs = 60_000, stepMs = 250) { ++steps == 3 }
        assertEquals(PermissionWait.ANSWERED, outcome)
        assertEquals(3, steps)
    }

    /** A cancel is seen at the next step, a quarter of a second at most, not after the 60 s limit. */
    @Test
    fun aCancelEndsTheWaitAtTheNextStep() {
        val waits = mutableListOf<Long>()
        val outcome = awaitPermissionAnswer(signal, totalMs = 60_000, stepMs = 250) {
            waits += it
            if (waits.size == 2) signal.isCancelled = true
            false
        }
        assertEquals(PermissionWait.CANCELLED, outcome)
        assertEquals(listOf(250L, 250L), waits)
    }

    /** A prompt nobody answers still gives up at the limit, and waits no longer than it in all. */
    @Test
    fun anUnansweredPromptTimesOutAtTheLimit() {
        val waits = mutableListOf<Long>()
        val outcome = awaitPermissionAnswer(signal, totalMs = 1_000, stepMs = 300) { waits += it; false }
        assertEquals(PermissionWait.TIMED_OUT, outcome)
        assertEquals(listOf(300L, 300L, 300L, 100L), waits)
        assertFalse(signal.isCancelled)
    }
}
