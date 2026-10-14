# OpenLabelPrint

An open-source Android app that prints labels and receipts on USB label
printers, for itself and for any other app that asks it to.

Other apps print by binding OpenLabelPrint's service and sending one PNG
per label. They never touch USB or a printer driver, and because they talk
to OpenLabelPrint only across a process boundary, its GPL does not reach
them. The first client is Lotkeeper, a point-of-sale app, which moved its
DYMO driver here so that its own licence stays its owner's choice.

## Status

Early. This is the skeleton: the build, the client protocol and the driver
interface. The DYMO LabelWriter driver and the print service follow.

## Layout

| Module | What it is | Licence |
|--------|------------|---------|
| `protocol/` | The client contract: AIDL, `OpenLabelPrintContract`, [`PROTOCOL.md`](protocol/PROTOCOL.md). Copy it into your app. | Apache-2.0 |
| `driver-api/` | `LabelPrinterDriver`, the interface every printer driver implements, and `Monochrome`, the one image-to-rows conversion. Plain Kotlin/JVM. | GPL-2.0-or-later |
| `app/` | The app and its print service. | GPL-2.0-or-later |

## Printing from your app

Read [`protocol/PROTOCOL.md`](protocol/PROTOCOL.md). In short: declare a
`<queries>` entry, bind
`io.github.macrosv.openlabelprint.action.BIND_PRINT_SERVICE`, call
`listPrinters()`, pass a PNG to `print()`, and read the status from the
callback.

## Adding a printer

A printer is a driver module in this repository. A driver turns
black-and-white rows into the bytes the printer understands, and lists its
USB ids; the app does everything else. Implement
`io.github.macrosv.openlabelprint.driver.LabelPrinterDriver`, test it on the
JVM, and open a pull request. Every driver shares the app's licence,
GPL-2.0-or-later.

## Building

Needs JDK 17 or later and an Android SDK with platform 36.

```
./gradlew test assembleDebug
```

Put `sdk.dir=/path/to/Android/Sdk` in `local.properties` (not committed).

## Licence

GPL-2.0-or-later (see `LICENSE` and `NOTICE`), except `protocol/`, which is
Apache-2.0 (see `protocol/LICENSE`).
