# Changelog

## 0.1.0 (2026-12-07)

The first release.

- **Protocol 1** (`protocol/`, Apache-2.0): a bound service that takes one
  PNG per label, with `listPrinters()` and a status for each job. An app
  must be allowed once by the user before it can print without a dialog.
- **Android print service**: the printer appears in any app's Print
  dialog. Pages are fit to the roll's width; sizes 2.25 × 4, × 6 and
  × 11 in.
- **DYMO LabelWriter 450** driver, adapted from DYMO's GPL
  `dymo-cups-drivers`.
- Every row of an image prints, blank rows at the bottom included, so the
  sending app chooses its margins.
- One job queue for both routes. A multi-page document from the Print
  dialog prints whole; a job sent meanwhile waits until it has finished.
- **Print jobs** on the main screen: the job printing now and those waiting
  behind it, each with **Cancel**. Cancel works at every stage, a job stuck
  on Android's USB permission prompt or on a printer that stopped taking
  data included, and so does cancelling from Android's print notification.
  Cancelling any page of a multi-page document stops the rest of it. A
  cancelled job answers the status `CANCELLED`.
- The printer keeps one entry in Android's Print dialog however often it
  is unplugged and plugged back in.
