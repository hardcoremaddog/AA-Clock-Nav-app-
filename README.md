<p align="center">
  <strong>English</strong> | <a href="README.ru.md">Русский</a>
</p>

<h1 align="center">BimmerDesk</h1>

<p align="center">
  <strong>Automotive Telemetry Cockpit, Diagnostics, and Media System for Android Auto &amp; Android Smartphones</strong>
</p>

<p align="center">
  <a href="https://github.com/hardcoremaddog/BimmerDesk/releases"><img src="https://img.shields.io/badge/release-v1.2.0-00A8E8?style=flat-square" alt="Release v1.2.0" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue?style=flat-square" alt="License: GPLv3" /></a>
  <a href="#installation"><img src="https://img.shields.io/badge/Platform-Android%20Auto%20%26%20Phone%20(API%2026%2B)-3DDC84?style=flat-square" alt="Platform: Android API 26+" /></a>
  <a href="#technical-stack"><img src="https://img.shields.io/badge/Tech-Kotlin%20%7C%20Car%20App%201.4%20%7C%20Media3%20%7C%20GLES%202.0-7F52FF?style=flat-square" alt="Technical Stack" /></a>
</p>

<p align="center">
  <img src="docs/screenshots/in_car_cockpit.jpg" alt="BimmerDesk running on a BMW head unit via Android Auto" width="100%" />
</p>

---

## Overview

**BimmerDesk** is an open-source automotive instrumentation, OBD-II / BMW UDS telemetry, diagnostics, and multimedia application built for **Android Auto** head units and **standalone Android smartphones**. Designed primarily for BMW E-, F-, and G-series vehicles—while remaining fully compatible with any vehicle implementing standard OBD-II—it delivers low-latency instrumentation with minimal battery and CPU footprint.

In Android Auto, BimmerDesk registers under the `androidx.car.app.category.NAVIGATION` category (`CarAppService` + `NavigationTemplate` + custom `Surface`), allowing it to occupy the primary display slot natively instead of a continuously active 3D map engine. It requires **no GPS permission**, caches micro-dithered background assets to prevent H.264 color banding, and uses an EGL14 / OpenGL ES 2.0 compositor for tear-free video and telemetry overlays.

---

## Operating Modes

Switch between five dedicated operating modes directly from the head unit or smartphone using the single-tap mode-cycle button, Settings, or initial Setup Wizard.

| Mode | Purpose | Key Capabilities |
| :--- | :--- | :--- |
| **Telemetry** | Daily driving cockpit | Live OBD-II & BMW UDS gauges, `3×3` / `4×4` fullscreen layouts, Coolwalk split-screen adaptation, compact `4`/`6`/`8`-sensor Coolwalk tile, integrated `1:1` album-art media card, and automatic Clock & Weather standby when OBD is disconnected. |
| **Clock** | Minimalist standby screen | Clean digital clock, weekday, date, and city weather with hourly forecast. When OBD is inactive, mode cycling automatically skips duplicate standby steps. |
| **Sport / Drag** | Track & acceleration telemetry | 24-segment Shift-Light bar (configurable `4600–7400 RPM` threshold), calculated transmission gear (`D1–D8`), thermal warm-up readiness indicator (`Warming Up` / `Ready`), `0–100` & `100–200 km/h` timer with linear sub-sample interpolation, persistent personal bests, and Demo launch simulation. |
| **G-Force / Power** | Chassis dynamics & output | Real-time accelerometer G-Force radar with 18-point trail, 4-axis peak hold, tap-to-zero calibration, and automatic idle stop; estimated horsepower and torque (`MAF` or `Boost + RPM + Load`), 20-segment bars with peak markers, and a live boost/power sparkline chart. |
| **Video / TV** | Parked multimedia playback | Media3 ExoPlayer 1.4.1 composited with Canvas overlays via OpenGL ES 2.0 (`GlSurfaceCompositor`) onto both Android Auto and smartphone surfaces: IPTV (`M3U`/`M3U8`), YouTube via Android Share, and local video files. Switching away from Video mode stops playback automatically. |

### Video / TV Mode Details

* **IPTV (`M3U` / `M3U8`) Multi-Playlist Manager:** Manage multiple remote playlists (set active, refresh, rename, delete, add), browse channels by group/category, mark favorites (`★`), and access the last 10 watched channels. Head-unit channel lists are paginated to comply with Android Auto template constraints even for large playlists (800+ channels).
* **YouTube via Android Share:** Share any YouTube link (`ACTION_SEND`, `text/plain`) from the YouTube app to BimmerDesk. Includes direct stream resolution with chunked byte-range loading, fallback client queue, and selectable playback quality (`Auto`, `360p`, `480p`, `720p`, `1080p`) while preserving playback position.
* **Local Media Playback:** Play local video files directly from `Movies/BimmerDesk`.
* **Display Scaling & Overlay:** Explicit Fit / Fill (Crop) toggle in settings, Smart-TV OSD banner (channel number, favorite state, next channel, YouTube quality), and an optional bottom-center telemetry mini-HUD displaying coolant, oil, and transmission temperatures without obscuring video content.

---

## Display Styles, Themes & Ergonomics

Layout geometry and color palettes are decoupled so any style can be paired with any theme.

### Layout Styles (`DashStyle`)
* **Standard:** Full-featured glassmorphic cards with arc gauges, bottom telemetry strip, and integrated album-art media card.
* **Minimalism:** Clean typographic instrumentation with reduced visual chrome for nighttime driving.
* **Contrast:** High-legibility 240° dial gauges engineered to stay sharp under Android Auto H.264 4:2:0 video compression without heavy gradients or blur.

### Color Themes (`DashTheme`)
* **Motorsport** (Tricolor accents, OLED black canvas)
* **Monochrome** (Strict black-and-white instrumentation)
* **Classic Amber** (Factory BMW nighttime amber palette)
* **Sport Blue** (Cool blue accent palette)

All backgrounds are cached in memory with subtle micro-dithering to eliminate gradient banding in compressed automotive video streams.

### Android Auto Dual-Bar Controls
* **Top `ActionStrip`:** Contextual mode controls (channel manager / quality picker in Video mode, `0.0G` / `RESET` in G-Force / Power, `0–100` / `100–200` / `RESET` in Sport / Drag), one-tap **Mode Cycle** button, and **Settings**.
* **Side `MapActionStrip`:** Icon-only playback controls (`Previous`, `Play/Pause`, `Next`) for media or video, plus quick IPTV **Favorite (`★`)** toggle when watching live channels.

### Standalone Smartphone Dashboard
* Fullscreen operation without a head unit, with `Auto`, `Landscape`, or `Portrait` orientation lock.
* Display-cutout / notch handling, keep-screen-on lock, and adjustable phone font scaling independent of Android Auto.
* Integrated transport controls aligned with the active mode.

---

## OBD-II, BMW UDS & Diagnostics

* **Adapter Support:** Bluetooth SPP connection to ELM327 / vLinker adapters (`vLinker BM+` recommended). Two-tier polling prioritizes fast engine parameters (RPM, boost, speed, throttle, MAF) over slower thermal, fuel, and UDS queries to keep the vehicle bus responsive.
* **BMW Extended UDS Addressing:** Supports `ATSH6F1` + `ATCEA` with explicit ISO-TP Flow Control (`ATFCSH`, `ATFCSD`, `ATFCSM1`) for multi-frame BMW ECUs including `EGS` (transmission), `IHKA` (climate control), and `KOMBI` (instrument cluster).
* **Vehicle Profiles:** Built-in defaults for **BMW E-Series**, **BMW F-Series**, **BMW G-Series**, and **Generic OBD-II**.
* **Automatic Sensor Discovery & Demo Profile:** Scans supported standard OBD-II PIDs (combining bitmasks `0100`/`0120`/`0140`/`0160` across ECUs) and BMW UDS probes. The discovered profile is stored locally so **Demo Mode** accurately mirrors the sensors available on the last connected vehicle.
* **Custom PID / UDS Sensor Builder:** Define custom 1- or 2-byte OBD-II or BMW UDS (`6F1`) sensors with name, unit, ECU address, hex PID, scale, offset, and min/max bar range.
* **DTC Scanner & Fault Clearing:** Read confirmed (`Mode 03`) and pending (`Mode 07`) OBD-II fault codes with descriptions and clear fault memory (`Mode 04`) behind an explicit confirmation dialog.
* **Engineering UDS Menu:** Override `EGS` / `IHKA` PIDs, scale, and offset; send manual or batch UDS probes; inspect raw hex responses; and capture/copy full ECU dumps for diagnostics.

### Built-In Sensors (30 Total)

| Category | Sensor | Source / PID | Notes |
| :--- | :--- | :--- | :--- |
| **Thermal** | Coolant Temperature | `0105` | 3-stage gradient: `<60 °C` blue, `60–110 °C` amber, `>110 °C` red |
| | Engine Oil Temperature | `015C` | 3-stage thermal gradient |
| | Transmission Oil (ATF) | BMW UDS `EGS` | Profile defaults (`22DA12` / `221940`), overridable |
| | Cabin Temperature | BMW UDS `IHKA` | Default `22D95C`, configurable scale & offset |
| | Intake Air Temperature | `010F` | °C |
| | Ambient Temperature | `0146` | °C |
| | Catalyst Temperature | `013C` | °C |
| | Exhaust Gas Temp (EGT) | `0178` | °C |
| **Boost & Fuel** | Boost Pressure | `010B` (`MAP − Baro`) | Non-negative (`0.00 bar` floor), `0.8–3.0 bar` scale, peak marker, >80% alert |
| | Fuel Rail Pressure | `0123` | bar |
| | Barometric Pressure | `0133` | kPa |
| | Mass Air Flow (MAF) | `0110` | g/s |
| | Fuel Remaining | `012F` | L (scaled by configured tank capacity) |
| | Free Tank Volume | Derived | Tank capacity minus remaining fuel (L) |
| | Instant Fuel Consumption | Derived | `L/100 km` or `L/h` at idle, user-calibrated |
| | Trip Fuel Consumption | Derived | Auto-resets after 4 hours parked |
| | Average Fuel Consumption | Derived | Cumulative average from `MAF + AFR + Speed` |
| | Air-Fuel Ratio (AFR) | `0134` / `0144` | AFR |
| | Short-Term Fuel Trim (STFT) | `0106` | Signed `%` |
| | Long-Term Fuel Trim (LTFT) | `0107` | Signed `%` |
| **Engine & Drive** | Engine RPM | `010C` | rpm |
| | Vehicle Speed | `010D` | km/h |
| | Transmission Gear | Derived | Calculated from `RPM / Speed` (`D1–D8` / `N`) |
| | Engine Load | `0104` | `%` |
| | Absolute Engine Load | `0143` | `%` |
| | Throttle Position | `0111` | `%` |
| | Accelerator Pedal Position | `0149` | `%` |
| | Engine Torque | `0162` | `%` |
| | Ignition Timing Advance | `010E` | ° |
| | Battery Voltage | `0142` | V |

### Voice Alerts (TTS)
Optional bilingual (`RU / EN`) text-to-speech alerts with cooldown protection over the vehicle audio system:
* Engine warm-up ready notification (coolant & oil ≥ 80 °C)
* Overtemperature warnings (oil ≥ 115 °C, coolant ≥ 108 °C, transmission ≥ 110 °C)
* Overboost warning above the configured alert threshold
* Spoken `0–100` / `100–200 km/h` acceleration results and new personal bests

---

## Media Integration & GPS-Free Weather

* **Universal Media Integration:** Automatically detects installed and active `MediaSession` applications (Spotify, Yandex Music, Record UP, and others) via `NotificationListenerService`. Displays edge-to-edge album artwork, track title/artist, playback progress, and transport controls.
* **GPS-Free City Weather:** Fetches current conditions and hourly forecasts by city name via **Open-Meteo** (no API key required) or optional **Yandex Weather API** — with zero location permissions.
* **Bilingual Interface (`RU / EN`):** Full interface, sensor catalog, settings, and voice alerts in Russian and English.

---

## Screenshots

| Fullscreen Cockpit (`4×4`) | Coolwalk Split-Screen |
| :---: | :---: |
| ![Fullscreen](docs/screenshots/fullscreen_4x4.png) | ![Coolwalk Split](docs/screenshots/coolwalk_split.jpg) |

| Compact Coolwalk Tile (`6 / 8` sensors) | Phone Companion & Setup |
| :---: | :---: |
| ![Coolwalk Compact](docs/screenshots/coolwalk_compact.png) | ![Companion App](docs/screenshots/phone_companion.png) |

| Head Unit Menu | Dashboard Settings |
| :---: | :---: |
| ![Menu](docs/screenshots/aa_menu.png) | ![Settings](docs/screenshots/aa_settings.png) |

---

## Installation

### Smartphone vs. Android Auto Requirement

For **standalone smartphone use**, installing the `.apk` file directly works immediately.

For **Android Auto**, standard sideloading is insufficient because Android Auto filters apps by installer package and displays only apps tagged as installed by Google Play (`com.android.vending`). Use **KingInstaller** or **ADB** below so BimmerDesk appears on your head unit.

### Method 1: KingInstaller + Shizuku (Recommended, No Root)

1. Download `BimmerDesk-v1.2.0.apk` from the [Releases](https://github.com/hardcoremaddog/BimmerDesk/releases) page.
2. Install **[Shizuku](https://github.com/RikkaApps/Shizuku)** and start the service via *Wireless Debugging* in Android Developer Options.
3. Download and install **KingInstaller** from the [KingInstaller Repository](https://github.com/fcaronte/KingInstaller).
4. Open **KingInstaller**, grant **Shizuku** permission, select `BimmerDesk-v1.2.0.apk`, and tap **Install as King**.
5. If BimmerDesk does not appear immediately, enable **Unknown sources** in Android Auto developer settings:  
   **Settings → Android Auto** → tap **Version** 10 times → menu (`⋮`) → **Developer settings** → enable **Unknown sources**.

<p align="center">
  <img src="docs/screenshots/install_kinginstaller.png" alt="Installing BimmerDesk via KingInstaller" width="45%" />
</p>

### Method 2: KingInstaller with Root

1. Download `BimmerDesk-v1.2.0.apk` from [Releases](https://github.com/hardcoremaddog/BimmerDesk/releases).
2. Open **KingInstaller**, grant Root access, select the APK, and tap **Install as King**.

### Method 3: Direct ADB Install

```bash
adb install -r -i com.android.vending BimmerDesk-v1.2.0.apk
```

### First-Run Setup Wizard (7 Steps)

1. **Language:** Russian or English.
2. **Vehicle Profile:** BMW F-Series, G-Series, E-Series, or Generic OBD-II.
3. **Permissions & Adapter:** Bluetooth / notification access permissions, adapter pairing selection, OBD-II sensor scan, or Demo Mode.
4. **Appearance:** Operating mode, layout style, color theme, grid layout, and phone orientation.
5. **Sensors & Boost:** Boost gauge maximum scale (`0.8–3.0 bar`) and slot assignments.
6. **Weather & Tank:** City name, optional Yandex Weather key, and fuel tank capacity.
7. **Summary & Launch:** Review configuration and launch the dashboard.

*(If you open BimmerDesk in Android Auto before completing setup, it guides you to finish configuration on your smartphone.)*

---

## Technical Stack

| Component | Technology |
| :--- | :--- |
| Language & Runtime | Kotlin, Android SDK 26–34 (Android 8.0–14) |
| Build System | Gradle 8.7 (wrapper), Android Gradle Plugin 8.5.2, JDK 17+ |
| Automotive Framework | Android for Cars App Library `1.4.0` (`app`, `app-projected`) |
| Multimedia Engine | AndroidX Media3 ExoPlayer `1.4.1` (`exoplayer`, `hls`, `rtsp`, `datasource`) |
| Video Compositing | EGL14 / OpenGL ES 2.0 (`GlSurfaceCompositor`) |
| Vehicle Communication | Bluetooth SPP (RFCOMM), ELM327 AT protocol, ISO-TP / BMW UDS (`6F1`) |
| Weather Providers | Open-Meteo REST API, optional Yandex Weather API |
| CI & Signing | GitHub Actions (`ubuntu-22.04`, JDK 17, persistent keystore via secret) |

---

## Building from Source

### Local Gradle

```bash
git clone https://github.com/hardcoremaddog/BimmerDesk.git
cd BimmerDesk
./gradlew assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`.

### Docker (Android SDK 34)

```bash
docker run --rm -t -v "$(pwd):/project" -w /project ghcr.io/cirruslabs/android-sdk:34 ./gradlew assembleDebug --no-daemon
```

> **Note on signing:** If a local `debug.keystore` is placed in the repository root (git-ignored), Gradle automatically uses it to sign debug builds so updates install cleanly over official releases.

---

## Support the Project

BimmerDesk is free and open-source software maintained independently. If the project is useful to you and you would like to support ongoing development:

* **Boosty (International & RU):** [boosty.to/mddg](https://boosty.to/mddg)

---

## Legal

BimmerDesk is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by BMW AG or Google LLC**.

"BMW", "M", and related marks are registered trademarks of Bayerische Motoren Werke AG. "Android" and "Android Auto" are trademarks of Google LLC. All other product names and trademarks belong to their respective owners and are used strictly to indicate compatibility.

This repository contains no proprietary firmware, no factory diagnostic databases, and no code belonging to BMW AG or Google LLC. Features such as Video / TV playback are intended strictly for use while parked; drivers are solely responsible for obeying local traffic laws and operating the vehicle safely.

---

## License

Copyright (C) 2026–2027 BimmerDesk contributors (as recorded in git history).

BimmerDesk is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License** as published by the Free Software Foundation, either **version 3 of the License**, or (at your option) any later version ([LICENSE](LICENSE)).

It is distributed in the hope that it will be useful, but **WITHOUT ANY WARRANTY**; without even the implied warranty of **MERCHANTABILITY** or **FITNESS FOR A PARTICULAR PURPOSE**. Source files include the SPDX license header (`SPDX-License-Identifier: GPL-3.0-or-later`).

Pursuant to Section 7(e) of GPLv3, this license grants no trademark rights to the name "BimmerDesk" or the project's artwork; modified forks must use a distinct name and icon.