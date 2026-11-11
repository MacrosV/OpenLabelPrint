# OpenLabelPrint

An open-source Android app that prints labels and receipts on USB label
printers, for itself and for any other app that asks it to.

Other apps print by binding OpenLabelPrint's service and sending one PNG
per label. They never touch USB or a printer driver, and because they talk
to OpenLabelPrint only across a process boundary, its GPL does not reach
them. The first client is Lotkeeper, a point-of-sale app, which moved its
DYMO driver here so that its own licence stays its owner's choice.

## Status

**0.1.0, early but working.** Tested on an Android 9 tablet with a DYMO
LabelWriter 450:

- **Printing from apps that use the protocol.** Lotkeeper's receipts print
  with no dialog after the user allows it once.
- **Android print service.** Switch OpenLabelPrint on in Settings → Printing,
  and the printer appears in the Print dialog of any app: Chrome, Files, a
  PDF viewer. Pages are scaled to the roll's width.
- **One queue.** Jobs from both routes take turns on the printer.

### Supported printers

| Printer | USB id | Driver module |
|---------|--------|---------------|
| DYMO LabelWriter 450 | `0922:0020` | `drivers/dymo-labelwriter` |

Want another? See [Adding a printer](#adding-a-printer).

## Installing

1. Install the APK from the
   [Releases](https://github.com/MacrosV/OpenLabelPrint/releases) page.
2. Plug the printer into the phone or tablet (USB OTG). Android asks
   whether OpenLabelPrint may use it. Tick "use by default" and tap OK.
3. Open OpenLabelPrint. The printer is listed; **Test print** prints a
   bordered label.
4. To print from any app's Print menu, tap **Use OpenLabelPrint from any
   app's Print menu**, or go to Settings → Printing, and switch
   OpenLabelPrint on.

An app that prints without a dialog asks once, the first time, in
OpenLabelPrint's own window. You can take that back from OpenLabelPrint's
screen.

## Layout

| Module | What it is | Licence |
|--------|------------|---------|
| `protocol/` | The client contract: AIDL, `OpenLabelPrintContract`, [`PROTOCOL.md`](protocol/PROTOCOL.md). Copy it into your app. | Apache-2.0 |
| `driver-api/` | `LabelPrinterDriver`, the interface every printer driver implements, and `Monochrome`, the one image-to-rows conversion. Plain Kotlin/JVM. | GPL-2.0-or-later |
| `drivers/` | One module per printer family. | GPL-2.0-or-later |
| `app/` | The app: the protocol's bound service, the Android print service, USB, and the allow-once prompt. | GPL-2.0-or-later |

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
JVM, and open a pull request. [`DRIVERS.md`](DRIVERS.md) walks through it,
using the DYMO module as the template. Every driver shares the app's licence,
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
