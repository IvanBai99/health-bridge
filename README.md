# Health Bridge

[简体中文](README.zh-CN.md) · [Original upstream README](README.upstream.md) · [MIT License](LICENSE)

An experimental Android bridge that imports supported Xiaomi health-cloud records into Android Health Connect while keeping the official Mi Fitness app and existing wearable pairing in place. No root or separate server is required.

> **Acknowledgment:** Health Bridge is a modified **fork** of [OhiyoX/xiaomi-health-connect-bridge](https://github.com/OhiyoX/xiaomi-health-connect-bridge), originally authored by OhiyoX. The changes in this fork build on upstream commit [9738511](https://github.com/OhiyoX/xiaomi-health-connect-bridge/commit/9738511c4869d9a4711ccda64e9b2f619a39795b). The original MIT license and copyright notice are preserved in [LICENSE](LICENSE); third-party protocol references and notices are preserved in [NOTICE.md](NOTICE.md). This is not an official Xiaomi or Google product.

## What's different in 0.9.5

- Fixed an entire-day activity-source gate: hourly gaps can now sync even if an old bridge has earlier records. With explicit Xiaomi cloud preference, step/distance records may coexist with other sources; overlapping official Mi Fitness and unrecognized same-app records still block their affected hours. Keep Health Bridge above legacy sources in Health Connect's Activity priority. Raw record readers may still see duplicates. No foreign data is deleted.
- Active calories now use stable per-hour IDs and increasing versions, instead of stopping after the first record of the day. Conservative overlap protection remains.
- Dashboard steps/distance honor Health Connect aggregate priorities; the sleep card shows the main session of the latest wake date, actual measured sleep when stages are present, and oxygen saturation shows its latest sample time. The activity card labels active rather than total energy.

### 0.9.4 login fix

- Fixed the Xiaomi account login page's loading issue: the official page's essential scripts/styles are served from a dedicated Xiaomi CDN. The new rule allows only verified HTTPS static-resource paths on that exact host for GET/HEAD subrequests; login navigation and credential-host rules remain unchanged. Actual account sign-in still requires device verification.

### 0.9.3 features

- Redesigned light/dark dashboard and adaptive launcher icon, Chinese/English interface.
- QR sign-in and a user-controlled Xiaomi HTTPS sign-in page; account sessions are encrypted on-device.
- Per-metric sync status with observed timestamps, fetched counts, write submissions, skip reasons, and elapsed time.
- Coalesced and serialized synchronization, cancellation handling, bounded retries, automatic sync pause/resume, and removal of a fixed 25-second wait and redundant requests. Actual speed depends on the device and Xiaomi cloud; no end-to-end speedup claim is made.
- Source-aware steps and distance synchronization, with conservative default behavior, optional Xiaomi cloud preference, and stable record IDs/version handling. No automatic deletion of records owned by other apps.
- Date-based 1–365-day historical backfill, 30-day slices, persisted checkpoints, pause/resume, and reports of dates for which no valid samples were observed.
- Local diagnostics and an explicitly triggered, sanitized debug export. Remote/MCP features and automatic public log export from upstream are **disabled in the Android app**.

The upstream server and MCP-related source remains in the repository for attribution/history. It is not a supported component of this fork's Android workflow; do not use upstream deployment instructions to infer that those features are enabled here.

## Install and use

This is an experimental build; Android 9 (API 28) or newer is required, with Health Connect available on the device.

1. Keep Mi Fitness installed and your wearable paired. Verify that it has synchronized to Xiaomi's cloud.
2. Install a build of Health Bridge. Grant the appropriate Health Connect read/write permissions in Settings.
3. Sign in yourself using QR or Xiaomi's login page. **Never send anyone your password, verification code, token, or login QR code.**
4. Tap **Sync now**. Inspect the per-metric report before starting large historical imports.
5. If another app writes steps, inspect the source report first. To use Xiaomi cloud preference, enable the corresponding option and adjust Android's Health Connect data sources and priority yourself.

If replacing a previous bridge build, stop its automatic sync or revoke its write access to avoid multiple bridges writing simultaneously. Do not delete or re-pair Mi Fitness merely to install this fork. Android aggregate priority applies only to relevant aggregated data types; apps reading raw records may behave differently.

### Troubleshooting

- **No new samples:** A successful request does not guarantee Xiaomi has uploaded fresh records. Check the official Mi Fitness app's last sample time.
- **Debug report:** In Settings, tap the Health Bridge icon five times within four seconds. Android 10+ saves a text report in Downloads/HealthBridge; Android 9 uses the system save dialog. It contains status, timestamps, counters and categorized errors, not raw health measurements or credentials. Review it before sharing; do not post personal or sensitive reports in public issues.
- **Login compatibility:** Xiaomi's private API or official webpage can change. The restricted web login may fail if an authentication resource is blocked; QR is an alternative. The actual device/region sign-in flow has not been verified.
- **History and permissions:** Missing historical permissions, source-read failures, or partial metric failures stop rather than silently advance a backfill slice.

## Build from source

Requirements: JDK 17, Android SDK Platform 36 (and matching Android build tools), Gradle wrapper 8.13.

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease :app:assembleDebugAndroidTest
```

The release output is unsigned unless you configure your own signing key. Keep signing keys, credentials, local SDK configuration, generated logs and build artifacts out of source control.

### Verification

Version 0.9.3 was built successfully with the above tasks. **549 JVM unit tests across 47 suites passed**, release lint passed and the instrumentation-test APK compiled. The app's release manifest and APK signature were checked. No Xiaomi account, physical wearable, Android runtime UI, live Health Connect write or real device end-to-end benchmark was exercised by the build environment. The China-region Mi Fitness / Mi Band 11 Ceramic Edition target is a use case, not a universal compatibility claim.

## Automated releases

See [RELEASE.md](RELEASE.md) for the tag-triggered GitHub Actions build and signed beta release workflow, including one-time private signing configuration.

## License and credit

- Original project: [OhiyoX/xiaomi-health-connect-bridge](https://github.com/OhiyoX/xiaomi-health-connect-bridge). Original copyright © 2026 OhiyoX; MIT.
- This fork preserves the original [LICENSE](LICENSE), [NOTICE.md](NOTICE.md), commit history and [upstream README](README.upstream.md).
- Xiaomi's cloud protocol is an unofficial implementation based on public research. It may break at any time. It is only intended for accessing health data that you are authorized to access. The software is provided as-is; no medical or security guarantee is made.
