<div align="center">

<img src="docs/media/health-bridge-icon.svg" width="92" alt="Health Bridge app icon">

# Health Bridge

**Your Xiaomi health data, connected to Android.**

[![Android build](https://github.com/IvanBai99/health-bridge/actions/workflows/android-release.yml/badge.svg)](https://github.com/IvanBai99/health-bridge/actions/workflows/android-release.yml)
[![Releases](https://img.shields.io/github/v/release/IvanBai99/health-bridge?include_prereleases&label=release)](https://github.com/IvanBai99/health-bridge/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE)

[Download APK](https://github.com/IvanBai99/health-bridge/releases) · [简体中文](README.zh-CN.md) · [Build from source](#build-from-source)

</div>

Health Bridge is an unofficial, open-source Android app that brings supported records from **Xiaomi's health cloud into Health Connect**. Keep the official Mi Fitness app and your existing wearable pairing. No root, separate server, or direct Bluetooth connection is required.

> **Beta:** Xiaomi's private cloud API and regional sign-in can change. This fork is experimental, not an official Xiaomi or Google product.

## A bridge, or a health dashboard. Your choice.

| Full mode | Bridge-only mode |
| :--- | :--- |
| Browse your Health Connect data, trends, and recorded sleep stages. Choose and reorder the metrics shown on the Overview and Data tabs. | A focused page for connection, sync status, automatic sync, and history import. No personal metrics or charts on the home page. |

Both modes share the same sync engine. Switching modes or hiding a metric does **not** stop its synchronization or delete existing records.

<details open>
<summary>Design previews · light and dark</summary>

![Full-mode design concept in light and dark](docs/media/full-mode-concept.webp)

![Bridge-only design concept](docs/media/bridge-mode-concept.webp)

*Design concepts use fictional sample values; actual Android screens and available data may differ.*

</details>

## Interface update (v0.9.7)

Equal-sized overview cards, a compact date selector and sync status, a concise data list, and structured metric summaries. Sleep displays the recorded stage strip when available; missing stages are not inferred. The raw sample list is intentionally omitted from the normal interface. The new adaptive icon supports themed Android launchers.

## Features

- **One-way sync:** Xiaomi cloud → Android Health Connect, with manual and periodic background sync.
- **History import:** choose a 1–365-day date range, or use 90/365-day presets; pause and resume persisted progress.
- **Source-aware activity:** fill missing hours or opt into Xiaomi cloud priority for steps and distance. Existing records from other apps are protected.
- **Health data views:** real recorded measurements, date/range navigation, sleep stages and bedtime/wake-time history, discrete blood oxygen samples, and heart-rate charts that preserve sampling gaps.
- **Personalization:** full/bridge-only modes, individual metric visibility and ordering, English and Simplified Chinese, and system-following light/dark appearance.
- **Privacy-first:** locally encrypted Xiaomi credentials; no MCP, NAS, remote admin, or independent health-data server. Sanitized diagnostics are exported only by a deliberate user gesture.

## How it works

```mermaid
flowchart LR
  W[Wearable] --> M[Official Mi Fitness]
  M --> X[Xiaomi health cloud]
  X -->|Authorized HTTPS reads| B[Health Bridge]
  B -->|Supported records| H[Android Health Connect]
  H --> A[Authorized health apps]
```

Health Bridge does not replace Mi Fitness or change your wearable's pairing. Mi Fitness must first upload its records to Xiaomi's cloud. A successful bridge sync does not guarantee every metric has a fresh cloud sample.

## Supported data

The bridge has code paths for the following **15 Health Connect record types**. Availability depends on your device, available Xiaomi cloud fields, Android permissions, and Health Connect version.

| Group | Data types |
| :--- | :--- |
| Activity | Steps, distance, active calories |
| Vital signs & sleep | Heart rate, oxygen saturation, sleep (including stages when available), respiratory rate, HRV |
| Body composition | Weight, body fat, basal metabolic rate, bone mass, lean body mass, body water mass, height |

Respiratory rate and HRV are derived from available nightly sleep observations. Height may be inferred from available scale data; BMI is calculated from weight and height, not imported independently. Some devices do not provide scale data or sleep stages. Missing measurements are shown as unavailable, not invented.

The bridge currently does not import individual exercise sessions, all-day total calories, proprietary stress/vitality scores, or exercise routes from Xiaomi's cloud.

## Get started

1. Download the **signed release APK** from [Releases](https://github.com/IvanBai99/health-bridge/releases).
2. Keep Mi Fitness installed and ensure the wearable's records are uploaded.
3. Open Health Bridge on Android 9+ with an available Health Connect provider. Connect your Xiaomi account through QR or the official account page, then grant the relevant Health Connect permissions.
4. Tap **Sync now**. Start with today's data before importing longer history.
5. Optional: go to Settings → Data sources if another app also writes activity. When using Xiaomi cloud preference, set the appropriate source order in Android Health Connect; raw-record readers can still see overlaps.

Updates signed with the same release certificate can be installed over the current Health Bridge build. No need to unpair your wearable. If an older bridge app is separately installed, stop its automatic sync to avoid two bridges writing concurrently.

### Privacy and troubleshooting

- Authentication is performed by you on your phone. Never share passwords, verification codes, session tokens, or login QR images.
- A redacted debug report is available by tapping the Health Bridge logo in Settings five times within four seconds. It is saved locally (Downloads/HealthBridge on Android 10+; Android 9 uses the save dialog). The report omits raw health measurements and credentials. Review it before sharing; do not post personal reports in public issues.
- If the cloud has not uploaded new data, open Mi Fitness and wait for it to synchronize. If account access expires, sign in again. QR login is an alternative when the official sign-in page has a compatibility issue.
- Android can defer background synchronization for network and battery constraints; intervals are requested schedules, not exact alarms.
- See [Security and privacy](SECURITY.md) for reporting potential security issues.

## Build from source

Requirements: JDK 17, Android SDK Platform 36, Android build tools, Gradle wrapper 8.13.

```bash
git clone https://github.com/IvanBai99/health-bridge.git
cd health-bridge
bash ./gradlew :app:testDebugUnitTest :app:assembleRelease :app:assembleDebugAndroidTest
```

The local release build is unsigned until signed with your own key. Keep all keystores, credentials and diagnostic logs out of Git. [Automated build and signing](RELEASE.md) describes the GitHub Actions workflow and release verification.

**Verification scope:** v0.9.7's 172 local JVM tests, release lint, APK build, and Android instrumented-test APK compilation passed. That is not the same as running the instrumented tests on a phone. Regional account sign-in, device-specific Health Connect behavior, and the new interface still require device testing. See [UI acceptance checklist](docs/UI-acceptance.md) for the visual verification gate.

## Acknowledgment and license

Health Bridge is a modified fork of [OhiyoX/xiaomi-health-connect-bridge](https://github.com/OhiyoX/xiaomi-health-connect-bridge), built on [upstream commit 9738511](https://github.com/OhiyoX/xiaomi-health-connect-bridge/commit/9738511c4869d9a4711ccda64e9b2f619a39795b). The original project and its authors made the bridge possible.

Original copyright © 2026 OhiyoX. The [MIT license](LICENSE), [third-party notices](NOTICE.md), and [original README](README.upstream.md) are preserved. Use this project only with health data you are authorized to access. It provides no medical advice or guarantee of completeness.
