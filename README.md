# ParcelHatch

A Shevery-first APK installer for Android. ParcelHatch pairs with
[Shevery](https://github.com/HmnDev-Tech/shevery) through its native
privilege API and installs APKs through a shell-UID `pm install` session —
the same identity `adb install` uses — with one confirmation tap and no
computer.

Private project, built for one phone first. No internet permission, no
accounts, no telemetry, no ads, no update checks.

## Status

Gate 0 (0.1.0): minimal native proof. Pair with Shevery, pick an APK,
install it through a Shevery UserService. The full install sheet,
inspection, Shizuku legacy backend, and Depthform UI are later slices,
each gated on device evidence.

## Design rules that do not bend

- Shevery is the primary pairing; Shizuku is the secondary option.
- Installs never pass `-i`, `--originating-uri`, or `--referrer`:
  attribution stays with the shell, exactly as `adb install` presents it.
- APK bytes are streamed, never loaded whole into memory.
- No INTERNET permission. Ever.

Shevery-API is MIT-licensed; this app states compatibility only and ships
no Shevery branding or artwork.
