/*
 * Copyright 2026 macrosv
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy
 * of the License in protocol/LICENSE or at
 * http://www.apache.org/licenses/LICENSE-2.0
 */
package io.github.macrosv.openlabelprint.protocol;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

/**
 * The OpenLabelPrint print service, reached by binding the action
 * OpenLabelPrintContract.ACTION_BIND_PRINT_SERVICE.
 *
 * A bound service rather than a launched activity because a receipt should
 * print without a screen flashing up for every sale (design note, decision 6,
 * 2026-10-14). Arguments and results are Bundles so that new capabilities can
 * arrive as new keys without changing this interface; see PROTOCOL.md for the
 * keys and for the rules a client follows.
 *
 * Methods are only ever added to the end of this interface, never removed,
 * reordered or changed, because AIDL dispatches by position.
 */
interface IOpenLabelPrint {
    /**
     * The highest protocol version this service speaks. Version 1 is the
     * one described in PROTOCOL.md.
     */
    int protocolVersion();

    /**
     * Every printer the service knows about, connected or not:
     * { "protocolVersion": int, "printers": ArrayList<Bundle> }.
     * Does not require the caller to be allowed, so a client can show what
     * is available before the user has granted access.
     */
    Bundle listPrinters();

    /**
     * Prints one PNG label. Returns at once; the outcome arrives exactly once
     * through callback.onResult. The service reads png on its own thread
     * after this call returns, so a client writing into a pipe never
     * deadlocks against it. The service closes its copy of png when done.
     *
     * The callback's type is spelled out in full so that every name this
     * module pulls in from elsewhere is a platform one; CLAUDE.md's
     * stand-alone check then has nothing to flag.
     */
    void print(in ParcelFileDescriptor png, in Bundle options,
            io.github.macrosv.openlabelprint.protocol.IPrintCallback callback);
}
