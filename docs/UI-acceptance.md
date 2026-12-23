# UI acceptance checklist

Use the approved light/dark design concepts in `docs/media/` as visual references. They contain example data only. The Android app must show real records or an empty state.

## Overview
- Title and one overflow menu; no second editing or synchronization-details button.
- Compact connection/status card: icon, state, last sync, and action. Partial failures use a subdued warning color, not an oversized red panel. Tap the state for recovery.
- Date picker with fixed-width previous/next actions; future dates disabled.
- Default four metrics in a two-column, equal-width/equal-height grid. Card height derives from available width, with extra space at larger font sizes.
- A missing value, missing chart, or longer unit never shrinks a card. Actual chart data is bottom-aligned. Sleep mini-strip uses recorded intervals and leaves unknown gaps unfilled.

## Data tab
- One date control, categorized compact horizontal cards. No repeated editing explanation, orphan half-width card, or unnecessary raw samples.
- Clicking a metric opens that date; historical dates use a strict date range. Sparse measurements on the present day carry their actual measurement date.
- Hidden/reordered metrics remain independent from synchronization.

## Detail screens
- Small date navigation and 1/7/30-day controls; selected state uses the metric color.
- Metric-colored value card, distinct neutral chart card, readable axis labels, concise statistics and data source. No list of individual samples.
- Step goal reflects the existing app target only for single-day views. No inferred sleep intervals or extrapolated heart-rate/SpO₂ points.

## Settings and bridge mode
- Compact grouped list, leading outline icons, dividers, language and mode controls retained.
- Bridge mode shows both endpoints, connection status and one primary sync/recovery action, then automation and history.
- New launcher icon supports adaptive masks and Android monochrome theming.
- Every screen supports two languages and system light/dark appearance. System dynamic color remains optional; semantic metric and warning colors stay consistent.

## Verification
- Run JVM tests, release lint, APK build, and Android test APK compilation.
- Run `OverviewTileLayoutTest` on a device/emulator to check equal measured card dimensions with full and missing synthetic values.
- On a real device, compare each screen to the concept at standard and increased font size, both color modes, and both languages. Record actual screenshots privately; never publish user health screenshots.
- Test date selection, metric hiding, simple/full mode, chart interaction, back navigation, login recovery and existing-data sync. A successful build is not proof of visual fidelity or device behavior.
