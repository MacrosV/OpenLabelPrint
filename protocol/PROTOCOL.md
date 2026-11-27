<!--
Copyright 2026 macrosv
SPDX-License-Identifier: Apache-2.0
Licensed under the Apache License, Version 2.0; see LICENSE in this directory.
-->

# The OpenLabelPrint protocol, version 1

This is how an Android app prints a label through OpenLabelPrint. Everything
in this directory (`protocol/`) is Apache-2.0, so you may copy the AIDL files
and `OpenLabelPrintContract.kt` into your own app, whatever its licence. The
rest of OpenLabelPrint is GPL-2.0-or-later, but your app talks to it only
across a process boundary, so its licence does not reach your app.

## What you copy

| File | Put it at |
|------|-----------|
| `src/main/aidl/io/github/macrosv/openlabelprint/protocol/IOpenLabelPrint.aidl` | the same path under your module's `src/main/aidl/` |
| `src/main/aidl/io/github/macrosv/openlabelprint/protocol/IPrintCallback.aidl` | likewise |
| `src/main/java/io/github/macrosv/openlabelprint/protocol/OpenLabelPrintContract.kt` | any source folder, keeping the package |

Keep the package `io.github.macrosv.openlabelprint.protocol`. AIDL names
the interface by its full name on the wire, so a renamed copy cannot talk to
the service. Turn on `buildFeatures { aidl = true }` in your module.

## The model

OpenLabelPrint runs a **bound service**. You bind it, ask what printers it
has, and hand it one PNG per label. It answers through a callback. No screen
appears for a print, except once, the first time, to ask the user whether
your app may print.

Every `Bundle` either side sends carries `protocolVersion` (an `Int`, the
sender's version). The keys are constants in `OpenLabelPrintContract`; the
names below are their string values.

## Step by step

### 1. Declare that you look for the service

On Android 11 and later an app sees only the packages it declares. Add to
your `AndroidManifest.xml`:

```xml
<queries>
    <intent>
        <action android:name="io.github.macrosv.openlabelprint.action.BIND_PRINT_SERVICE" />
    </intent>
</queries>
```

### 2. Find the package

```kotlin
val probe = Intent(OpenLabelPrintContract.ACTION_BIND_PRINT_SERVICE)
val service = context.packageManager.queryIntentServices(probe, 0)
    .firstOrNull()?.serviceInfo
// null: OpenLabelPrint is not installed. Fall back to the system print dialog.
```

### 3. Bind

Android refuses implicit service intents, so name the package and class:

```kotlin
val intent = Intent(OpenLabelPrintContract.ACTION_BIND_PRINT_SERVICE)
    .setClassName(service.packageName, service.name)
context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
// In onServiceConnected: val printer = IOpenLabelPrint.Stub.asInterface(binder)
```

`printer.protocolVersion()` returns the highest version the service speaks.
A service newer than you still speaks version 1; you need not check it
unless you want a later capability.

### 4. List the printers

`printer.listPrinters()` returns:

```
{
  "protocolVersion": 1,
  "printers": ArrayList<Bundle> [        // empty, never absent, when there are none
    {
      "id": String,                      // pass back as options "printerId"
      "name": String,                    // for the user
      "driverId": String,                // e.g. "dymo-labelwriter"; for display only
      "connected": Boolean,              // attached now
      "dpi": Int,                        // print head resolution
      "printableWidthDots": Int,         // the widest image accepted
      "media": ArrayList<Bundle> [       // the first entry is the default
        { "id": String, "name": String, "widthMm": Int, "lengthMm": Int }
                                         // lengthMm 0 = continuous roll
      ]
    }
  ]
}
```

`listPrinters` works before your app has been allowed to print, so you can
show the user what is there.

### 5. Draw the label

Draw **one PNG per label**, in any bit depth. Its width must be at most the
printer's `printableWidthDots`; the service refuses a wider image rather than
crop it. Every row prints, blank ones included: white space you leave at
the top or bottom of the image is the label's margin, so trim the image to
the margin you want. Pick your raster resolution as

```
dpi = min(printer dpi, printableWidthDots ÷ label width in inches)
```

For a 2.25-inch receipt on a LabelWriter 450 (300 dpi, 672 dots) that is
298.7 dpi and an image 672 pixels wide.

The service turns the image black and white the same way for every printer:
each pixel is composited over white (so transparent is white), its Rec. 601
luminance `0.299 R + 0.587 G + 0.114 B` is taken, and anything below 128 is
black. The image prints left-aligned, top row first, at one pixel per dot.
Draw black on white, or black on transparent, at the final size; the service
does not scale.

### 6. Print

Write the PNG to a pipe or a file and pass its `ParcelFileDescriptor`:

```kotlin
val (read, write) = ParcelFileDescriptor.createPipe()
val options = Bundle().apply {
    putInt("protocolVersion", OpenLabelPrintContract.PROTOCOL_VERSION)
    putString("printerId", chosen.id)     // optional
    putString("mediaId", media.id)        // optional
    putInt("copies", 1)                   // optional, default 1
    putString("jobName", "Receipt 1042")  // optional, never printed
}
printer.print(read, options, callback)
read.close()                              // the service holds its own copy
thread {                                  // never write on the binder thread
    ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(pngBytes) }
}
```

`print` returns at once. The service reads the image on its own thread after
the call returns, so writing to a pipe from a background thread cannot
deadlock. The PNG may exceed the pipe's buffer.

Options, all optional:

| Key | Type | When absent |
|-----|------|-------------|
| `printerId` | String | the first connected printer |
| `mediaId` | String | the printer's first medium; an id the printer does not list is treated as absent |
| `copies` | Int | 1; a value below 1 is treated as 1 |
| `jobName` | String | none; used only in the service's log and notification |

### 7. Read the result

`callback.onResult(result)` is called **exactly once** per `print`, on a
binder thread:

```
{ "protocolVersion": 1, "status": String, "message": String? }
```

`message` is English detail for a log; never parse it. Decide by `status`:

| Status | Meaning | Printed? | What the client does |
|--------|---------|----------|----------------------|
| `OK` | every copy was sent to the printer | yes | done |
| `NOT_ALLOWED` | your app has not been allowed to print | no | step 8 |
| `NO_PRINTER` | none connected, or `printerId` unknown or disconnected | no | offer the system print dialog |
| `USB_PERMISSION_DENIED` | the printer is attached but Android's USB permission was refused | no | tell the user to open OpenLabelPrint with the printer attached |
| `BAD_IMAGE` | not a decodable PNG, empty, or wider than `printableWidthDots` | no | a bug in the client; retrying will not help |
| `PRINTER_ERROR` | the printer or the transfer failed part-way | perhaps partly | show `message`; the user decides whether to retry |
| `BUSY` | the printer is busy with another job | no | retry later |
| `CANCELLED` | the user cancelled the job in OpenLabelPrint | perhaps partly | tell the user; they may print again |
| anything else | a status from a later version | treat as failure | offer the system print dialog |

#### When a job answers `CANCELLED`

OpenLabelPrint lists the job printing now and the jobs waiting behind it,
each with **Cancel**, and Android's print notification can cancel a job
too. A cancelled job answers `CANCELLED`, exactly once, like any other
result:

- **while it waited** behind another job: at once, and nothing was printed;
- **while it looked for the printer**: before its next look, within a
  second, and nothing was printed;
- **while it waited for Android's USB permission prompt**: within about a
  quarter of a second, and nothing was printed. The prompt may stay on
  screen; Android offers no way to withdraw it;
- **while it printed**: before its next copy, or before its next USB chunk.
  A chunk already handed to Android finishes or times out first, which
  takes at most 5 seconds when the printer has stopped taking data. **Part
  of a label may have printed.** The next job starts clean.

`message` says which of these happened. A client that predates `CANCELLED`
treats it as an unknown status, that is, as a failure, which is still
right.

### 8. Ask once to be allowed

The first `print` from an app the user has not allowed answers
`NOT_ALLOWED`; otherwise any installed app could print silently. Your app is
in the foreground at that moment, so it can show OpenLabelPrint's question:

```kotlin
val ask = Intent(OpenLabelPrintContract.ACTION_REQUEST_ACCESS)
    .setPackage(service.packageName)
startActivityForResult(ask, REQUEST_PRINT_ACCESS)   // or an ActivityResultLauncher
```

Start it **for a result**: that is how OpenLabelPrint learns which app is
asking. The activity records the user's answer against your package and
finishes with `RESULT_OK` if the user allowed your app, or `RESULT_CANCELED`
if not. On `RESULT_OK`, retry the print **once**. On anything else, or if
the retry answers `NOT_ALLOWED` again, give up on OpenLabelPrint for this
job and fall back to the system print dialog. Never loop.

### 9. Unbind

Unbind when you no longer expect to print. Binding is cheap, so binding per
job is fine.

## Forward compatibility

These rules let either side be upgraded without the other.

1. **A reader ignores keys it does not know.** New capabilities arrive as new
   keys in the existing Bundles.
2. **A client treats a status it does not know as a failure.** A later
   service may add statuses; to an older client they are just failures.
3. **No key, status or action ever changes meaning.** If a meaning has to
   change, the change gets a new name and the old one keeps working.
4. **AIDL methods are only appended.** Existing methods keep their position
   and signature, because AIDL dispatches by position.
5. **`protocolVersion` informs; it never refuses.** A receiver may use the
   sender's version to know which keys it could have sent, but never rejects
   a Bundle for its version.

## Versions

| Version | Changes |
|---------|---------|
| 1 | The first version: `protocolVersion`, `listPrinters`, `print`, the statuses and the access request. `CANCELLED` was added to it before release, by accretion; a client that does not know it treats it as a failure. |
