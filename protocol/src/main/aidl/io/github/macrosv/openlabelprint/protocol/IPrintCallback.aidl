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

/**
 * Receives the outcome of one IOpenLabelPrint.print call.
 *
 * One-way so that the service never blocks on a slow or dead client. The
 * result Bundle always carries "protocolVersion" and "status", and may carry
 * "message"; see OpenLabelPrintContract and PROTOCOL.md.
 */
oneway interface IPrintCallback {
    void onResult(in Bundle result);
}
