<p align="center">
  <img src="docs/icon.webp" alt="ParcelHatch icon: a parcel coming through a steel hatch" width="160">
</p>

<h1 align="center">ParcelHatch</h1>

<p align="center">
  An APK installer for Android that installs through the shell route —
  the same identity <code>adb install</code> uses — paired natively with
  <a href="https://github.com/HmnDev-Tech/shevery">Shevery</a>.
</p>

Tap an APK in Files, check what it is, tap **Install** once. No computer,
no cable.

## Why

Google's developer-verification rollout makes ordinary on-device installs
of unregistered apps require ADB or a restart-and-wait advanced flow.
Installs made through ADB stay exempt. ParcelHatch runs the install as
shell UID 2000, the identity ADB installs use, borrowed per-install from
your Shevery grant.

Stated plainly: Google exempts ADB by name; it does not name Shevery or
ParcelHatch. This route works because of the shell identity, and a future
Android or Play services change could classify it differently. No
guarantee is made or implied.

## How it works

1. ParcelHatch pairs with Shevery through its native privilege API — no
   Compatibility Stubs toggle.
2. Opening an APK copies it to private cache and shows its label, icon,
   package, version, and size before anything installs.
3. On your tap, a Shevery UserService (shell UID) streams the APK bytes
   into a `pm install` session: `install-create`, `install-write`,
   `install-commit`. Bytes are streamed, never loaded whole into memory.
4. Commands run as argument arrays, never shell strings. The install
   never passes `-i`, `--originating-uri`, or `--referrer`, so
   attribution stays with the shell, exactly as `adb install` presents it.

## Requirements

- Android 12 or newer.
- [Shevery](https://github.com/HmnDev-Tech/shevery) installed, running,
  and granting ParcelHatch access. After a reboot, Shevery needs starting
  again — ParcelHatch says so on its status plate instead of guessing.

## Install

Download the APK from Releases and install it once with the system
installer or ADB — the first install of any installer needs an existing
route. Then open any APK in Files, choose ParcelHatch, and select
**Always** to make it your default. Android keeps that choice;
ParcelHatch cannot set or detect it.

## Privacy

- **No INTERNET permission.** The app cannot make network requests at all.
- No accounts, telemetry, ads, update checks, or APK downloading. It
  installs files you already have; APK bytes never leave the device.
- No `QUERY_ALL_PACKAGES`. If an installed-version lookup is hidden by
  package visibility, the sheet says "Installed status unknown" rather
  than guessing.

## Status

**0.2.1:** Shevery-native pairing, Files flow with install sheet,
streamed installs with real progress, plain-English failures with the raw
`pm` output in Details, in a single dark-gunmetal Depthform design.

Planned, not yet shipped: a Shizuku fallback backend, split-APK sets,
deeper pre-install inspection (signer and permission review). Nothing
listed as planned works today.

## Honest ceilings

- Signature checks, Play Protect, and device policy still apply. This
  changes who installs, not what is allowed.
- ParcelHatch is not a malware scanner and never calls an APK safe. It
  shows the package identity; judgment stays with you.
- If Shevery is stopped or its grant is revoked, installs fail honestly
  with that reason. Nothing retries silently on another route.

## Building

CI is the build path (`.github/workflows/build.yml`): unit tests
including a Robolectric startup gate, a DEX register guard, checksum
verification of the pinned Shevery API artifacts, and a signed release
APK on version tags. Kotlin + Jetpack Compose, single module,
minSdk 31, targetSdk 37.

ParcelHatch is MIT-licensed (see `LICENSE`). Shevery-API is also
MIT-licensed; ParcelHatch states compatibility only and ships no Shevery
branding or artwork.
