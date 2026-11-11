# Writing a driver

A driver is a Gradle module under `drivers/` that implements
`LabelPrinterDriver` (`driver-api/src/main/kotlin/io/github/macrosv/openlabelprint/driver/LabelPrinterDriver.kt`):
"rows in, printer bytes out." It knows nothing of Android, USB or the
protocol — the app owns the device connection and the wire transfer, and
hands the driver a thresholded picture.

`drivers/dymo-labelwriter` is the reference. To add a printer:

1. **Copy `drivers/dymo-labelwriter` and rename it** (directory, module name,
   package, class name) for your printer, e.g. `drivers/zebra-zd420`.
2. **Implement `LabelPrinterDriver`:**
   - `id`: lower-case, hyphenated, unique across every driver in this repo.
   - `displayName`: what a user sees.
   - `usbIds`: every USB vendor/product id pair your printer reports.
   - `dpi`, `printableWidthDots`: your print head's resolution and width.
   - `media`: at least one `Media`; the first is the default.
   - `encode(label, media)`: the complete byte stream that prints `label`
     once, from reset through eject. `label` is already left-aligned,
     black-and-white, MSB-first, and at most `printableWidthDots` wide — a
     driver never scales, crops or thresholds, and it prints blank rows too,
     including those at the bottom, because they are the app's margin.
     `encode` is called again for
     each copy, so keep it stateless.
   - `probeBytes()`: bytes that ask the printer for its status before a job,
     or `null` if your printer has none. Reading the reply is left to a
     later version of this interface.
3. **List your USB ids** in your driver's `usbIds`. Once the app module
   depends on your driver (step 5), those ids also belong in its USB device
   filter so Android offers OpenLabelPrint when the printer is plugged in.
4. **Write byte tests like `DymoLabelWriterDriverTest`:** build a
   `MonochromeImage` by hand (rows as explicit byte arrays, not through a
   bitmap) and assert the exact bytes `encode` returns — the StartDoc or
   equivalent reset sequence, each command your protocol needs, and that
   trailing state is restored. Pin the bytes; don't just assert a length.
5. **Register your module:**
   - Add `include(":drivers:your-driver-name")` to the root
     `settings.gradle.kts`.
   - Add your driver to the app's driver registry — `DriverRegistry.kt` in
     the `app` module — and add `implementation(project(":drivers:your-driver-name"))`
     to `app/build.gradle.kts`. (Both of those live in the `app` module,
     which a different sprint builds; a driver module's own writes never
     touch them. A maintainer wires a new driver into the app once it is
     merged.)
6. **Licence.** Everything outside `protocol/` is GPL-2.0-or-later. If your
   driver adapts code from an existing open-source driver, keep that
   project's copyright notice in your source file's header and add it to
   the repository's `NOTICE`, the way `dymo-labelwriter` credits DYMO's
   `dymo-cups-drivers`.
7. **Open a pull request.** Run the gate from this repo's `CLAUDE.md`
   (`./gradlew test assembleDebug`, plus `--offline` to prove nothing new
   downloaded) before you do.
