/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.core

import java.io.IOException

// How a running job is stopped. A job can be cancelled at every stage, the
// USB permission prompt and a stalled transfer included, so that a hung job
// never holds the printer (the user, 2026-11-21: "Can we add a cancel button
// within OpenLabelPrint so that hanged jobs can be cancelled that way?";
// coordinator, Sprint 142 decision 2, 2026-11-27). A running job is never
// interrupted: it checks a flag at points where stopping leaves nothing
// half-open, and the helpers below are those points inside the transport.

/**
 * What the engine lets a transport see of the job it is opening a printer
 * for, and what the transport tells it back.
 */
interface JobSignal {
    /** True once the job has been cancelled. Checked, never waited on. */
    val isCancelled: Boolean

    /**
     * The transport is about to wait for the user to answer Android's USB
     * permission prompt, so the job list can say why the job is not printing.
     */
    fun waitingForPermission()

    companion object {
        /** For a caller that is not an engine job and cannot be cancelled. */
        val NONE: JobSignal = object : JobSignal {
            override val isCancelled: Boolean get() = false

            override fun waitingForPermission() = Unit
        }
    }
}

/**
 * Thrown at a check point of a job that was cancelled. An [IOException] so
 * that [PrinterConnection.send] can throw it from between two chunks; the
 * engine tells it apart from a failed transfer and answers CANCELLED.
 */
class JobCancelledException : IOException("the job was cancelled")

/**
 * Several engine jobs that a cancel stops together, such as the pages of one
 * document from the Print menu. Each page is its own engine job and finishes
 * in seconds, so a cancel confirmed from the job list usually names a page
 * that has just ended; without the group it would stop nothing while the
 * rest of the document printed (tablet check, 2026-12-07).
 */
fun interface CancelGroup {
    /** Stops every job of the group, the one running and those not yet submitted. */
    fun cancel(): CancelOutcome
}

/** What [PrintEngine.cancel] did (Sprint 142 decision 2). */
enum class CancelOutcome {
    /** The job was waiting, so it never runs. It has answered CANCELLED already. */
    REMOVED,

    /**
     * The job is running and stops at its next check, answering CANCELLED.
     * A job that had no check left, such as one sending its last chunk,
     * finishes and answers as it would have.
     */
    STOPPING,

    /** The job had already finished, or was never accepted. */
    ALREADY_FINISHED,
}

/**
 * Writes [bytes] in chunks of [chunkSize] through [transfer], checking
 * [signal] before each chunk.
 *
 * A chunk already handed to Android finishes or times out on its own, which
 * is why a stalled printer stops within one transfer timeout of a cancel
 * rather than at once (Sprint 142 decision 2).
 *
 * @param transfer writes one chunk and returns how many bytes went, or a
 *   negative number when the transfer failed.
 * @throws JobCancelledException when [signal] is cancelled before a chunk.
 * @throws IOException when [transfer] fails.
 */
fun sendInChunks(bytes: ByteArray, chunkSize: Int, signal: JobSignal, transfer: (ByteArray) -> Int) {
    require(chunkSize > 0) { "chunkSize must be positive, was $chunkSize" }
    var offset = 0
    while (offset < bytes.size) {
        if (signal.isCancelled) throw JobCancelledException()
        val length = minOf(chunkSize, bytes.size - offset)
        val transferred = transfer(bytes.copyOfRange(offset, offset + length))
        if (transferred < 0) throw IOException("bulk transfer failed at byte $offset of ${bytes.size}")
        offset += transferred
    }
}

/** How a wait for the user's answer to Android's USB permission prompt ended. */
enum class PermissionWait { ANSWERED, CANCELLED, TIMED_OUT }

/**
 * Waits up to [totalMs] for an answer, looking at [signal] every [stepMs].
 *
 * The limit stays for a prompt nobody answers, such as on a tablet left in
 * a drawer; the steps let a cancel from the job list free the queue within
 * a quarter of a second instead (Sprint 142 decision 2).
 *
 * @param awaitAnswer blocks for at most the given milliseconds and returns
 *   true once the user has answered.
 */
fun awaitPermissionAnswer(
    signal: JobSignal,
    totalMs: Long,
    stepMs: Long = PERMISSION_CHECK_MS,
    awaitAnswer: (Long) -> Boolean,
): PermissionWait {
    var waited = 0L
    while (waited < totalMs) {
        if (signal.isCancelled) return PermissionWait.CANCELLED
        val step = minOf(stepMs, totalMs - waited)
        if (awaitAnswer(step)) return PermissionWait.ANSWERED
        waited += step
    }
    return if (signal.isCancelled) PermissionWait.CANCELLED else PermissionWait.TIMED_OUT
}

/** How often a job waiting on the USB permission prompt looks for a cancel. */
const val PERMISSION_CHECK_MS: Long = 250
