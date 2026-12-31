## New features

- Shizuku fallback backend: if Shevery is absent, stopped, or has not
  granted access, ParcelHatch automatically installs through Shizuku
  instead. Shevery stays the primary pairing, a granted backend always
  wins, and you are never asked to choose.
- Honest guidance for every backend state — stopped, not granted, too
  old, and neither installed — with Pair, Open, and Get actions that
  follow the automatic selection.

## Improvements

- The status plate always names the active backend, and an install that
  loses its backend mid-stream fails with that reason instead of
  silently retrying on the other route.

## Bug fixes

- Various bug fixes and stability improvements.

## Maintenance

- General maintenance.
