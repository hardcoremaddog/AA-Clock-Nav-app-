<p align="center">
  <strong>English</strong> | <a href="README.ru.md">Русский</a>
</p>

# BimmerDash

[![Release](https://img.shields.io/badge/release-v1.1.0-00A8E8?style=flat-square)](https://github.com/angerfist.aka.tr1ton@gmail.com/BimmerDash/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Android%20Auto%20%26%20Phone-API%2026%2B-3DDC84?style=flat-square)](#installation)

**BimmerDash** is a lightweight, open-source OBD-II & UDS telemetry dashboard for **Android Auto** and **standalone smartphones**, tailored primarily for BMW vehicles (with universal OBD-II support for other cars).

<p align="center">
  <img src="docs/screenshots/in_car_cockpit.jpg" alt="BimmerDash on a BMW head unit" width="100%" />
</p>

---

## Why This Project Exists

If you use Android Auto every day on familiar routes, you have probably noticed that Android Auto always keeps a navigation app running in its primary slot. Heavy map apps continuously render 3D graphics, keep GPS active, warm up your phone, and drain the battery even when you do not need directions.

**BimmerDash** originally started as a personal project to solve that exact annoyance — a lightweight placeholder ("stub") app declared with the `androidx.car.app.category.NAVIGATION` tag in its manifest so it can legitimately occupy the Android Auto navigation slot instead of a heavy navigation app. Zero GPS usage, minimal CPU overhead, and a pure OLED-black canvas.

Over time, that slot placeholder grew into a full automotive telemetry cockpit: live OBD-II and BMW UDS gauges over Bluetooth, a seamless media card with playback controls, GPS-free city weather, and a standalone fullscreen dashboard mode directly on the smartphone — while remaining fast and battery-friendly.

---

## Key Features

* **Zero-GPS Navigation Slot Replacement:** Registers as an Android Auto `CarAppService` (`NavigationTemplate` + custom `Surface` renderer) with cached, micro-dithered backdrops to eliminate video-stream color banding and keep CPU/battery load low.
* **Works Both in Android Auto and Directly on Your Phone:** Launch the exact same telemetry dashboard fullscreen on your smartphone (no head unit required) with `Landscape`, `Portrait`, or `Auto` orientation and keep-screen-on support.
* **Live OBD-II & BMW UDS Telemetry:** Connects over Bluetooth SPP to ELM327 / vLinker adapters (`vLinker BM+` recommended). Supports standard OBD-II PIDs plus extended-addressing BMW UDS requests (`ATSH6F1` + `ATCEA` + ISO-TP Flow Control) for multi-frame modules (`EGS`, `IHKA`, `KOMBI`).
* **Smooth Thermal Color Gradation:** Engine and transmission temperature arcs smoothly transition by temperature:
  * **< 60 °C** — Cool Blue (warming up)
  * **60 – 110 °C** — Warm Amber (normal operating range)
  * **> 110 °C** — Vivid Red (high temperature warning)
* **Configurable Boost Gauge (`bar`):** Adjustable scale (`0.8 – 3.0 bar`, default `1.5 bar`), direct peak notch marker on the dial arc, and automatic pulsing alert above 80% of the chosen scale.
* **Adaptive Layouts for Every Screen:**
  * **Fullscreen (`3×3` or `4×4`):** Telemetry on the left (closer to the driver), seamless 1:1 square album-art media card on the right underneath the native playback buttons.
  * **Coolwalk Split-Screen:** Automatically hides the built-in player card when another Android Auto widget is open on the right.
  * **Compact Coolwalk Tile (`4`, `6`, or `8` sensors):** Balanced 2-column telemetry grid when BimmerDash is in the secondary Coolwalk slot.
* **Vehicle Profiles & Custom Sensors:** Built-in profiles for **BMW E-Series**, **F-Series**, **G-Series**, and **Generic OBD-II**, sensor selection directly on both phone and head unit, plus a **Custom PID / UDS Sensor Builder**.
* **Fuel Consumption Computer:** Instant (`L/100` or `L/h` at idle), Trip (auto-resets after 4 hours parked), and Total Average calculated from `MAF + AFR + Speed` with user calibration.
* **Dynamic Media Switcher & GPS-Free Weather:** Automatically discovers installed and active `MediaSession` players (Spotify, Yandex Music, Record UP, etc.) and loads city weather via Open-Meteo or optional Yandex Weather API without location permissions.
* **Bilingual (`RU / EN`) & 7-Step Setup Wizard:** Guided first-run setup on the smartphone (automatically triggered if you launch BimmerDash in Android Auto first).

---

## Screenshots

*(Actual unedited screenshots from the current v1.1.0 build)*

| Fullscreen Cockpit (`4×4`) | Coolwalk Split-Screen |
| :---: | :---: |
| ![Fullscreen](docs/screenshots/fullscreen_4x4.png) | ![Coolwalk Split](docs/screenshots/coolwalk_split.jpg) |

| Compact Coolwalk Tile (`6 / 8` tiles) | Phone Companion & Setup |
| :---: | :---: |
| ![Coolwalk Compact](docs/screenshots/coolwalk_compact.png) | ![Companion App](docs/screenshots/phone_companion.png) |

| Head Unit Menu | Dashboard Settings |
| :---: | :---: |
| ![Menu](docs/screenshots/aa_menu.png) | ![Settings](docs/screenshots/aa_settings.png) |

---

## How It Works (Under the Hood)

1. **Android Auto Surface & Phone Canvas:** Uses Android for Cars (`CarAppService` + `NavigationTemplate`) in the car and a lightweight fullscreen `View` on the phone, sharing the same `DashRenderer` engine.
2. **Smart OBD-II / UDS Polling:** Fast PIDs (boost, RPM, MAF, speed, throttle) poll at higher frequency, while slow thermal/fuel/UDS PIDs poll every few seconds to keep the CAN bus responsive. When OBD is disconnected, BimmerDash switches to a clean clock & weather screen.
3. **Media Integration:** Reads active `MediaSession` metadata, album art, progress, and custom actions through Android's `NotificationListenerService`.

---

## Installation

### Why Standard APK Installation Is Not Enough for Android Auto

If you only want to use **BimmerDash on your smartphone**, a standard APK installation works right away.

However, by default **Android Auto only displays apps installed by Google Play (`com.android.vending`)**. If you tap a downloaded `.apk` in your file manager, BimmerDash will install on your phone, **but it will NOT appear in Android Auto**. To make it visible in Android Auto, install the APK using **KingInstaller** (via **Shizuku** without root, or with **Root**).

### Method 1: KingInstaller + Shizuku (Recommended, No Root)

1. Download `BimmerDash-v1.1.0.apk` from the [Releases](https://github.com/angerfist.aka.tr1ton@gmail.com/BimmerDash/releases) page.
2. Install **[Shizuku](https://github.com/RikkaApps/Shizuku)** (or from Google Play) and start it via *Wireless Debugging* in Android Developer Options.
3. Download and install **KingInstaller** from its repository: [KingInstaller Repository](https://github.com/fcaronte/KingInstaller).
4. Open **KingInstaller**, grant **Shizuku** permission, select `BimmerDash-v1.1.0.apk`, and tap **Install as King**.
5. *(If needed)* Enable **Unknown sources** in Android Auto developer settings:
   * Phone **Settings → Android Auto** → tap **Version** 10 times → menu (`⋮`) → **Developer settings** → check **Unknown sources**.

<p align="center">
  <img src="docs/screenshots/install_kinginstaller.png" alt="Installing BimmerDash via KingInstaller" width="45%" />
</p>

### Method 2: KingInstaller with Root

1. Download `BimmerDash-v1.1.0.apk` from [Releases](https://github.com/angerfist.aka.tr1ton@gmail.com/BimmerDash/releases).
2. Open **KingInstaller**, grant Superuser (Root) access, select the APK, and tap **Install as King**.

### First-Run Setup

1. Pair your Bluetooth OBD-II adapter (e.g. `vLinker BM-Android`) in Android Bluetooth settings.
2. Open **BimmerDash** on your smartphone (or launch it in Android Auto — it will prompt you and open the wizard on your phone automatically).
3. Follow the 7-step setup wizard: Language → Vehicle Profile → Permissions & OBD-II Adapter (or Demo Mode) → Theme, Grid & Orientation → Boost Scale & Sensors → City & Fuel Tank → Launch Dashboard.

---

## Building from Source

```bash
git clone https://github.com/angerfist.aka.tr1ton@gmail.com/BimmerDash.git
cd BimmerDash
./gradlew assembleDebug
```

Or build inside Docker (Android SDK 34):

```bash
docker run --rm -t -v "$(pwd):/project" -w /project ghcr.io/cirruslabs/android-sdk:34 ./gradlew assembleDebug --no-daemon
```

---

## Support the Project

BimmerDash is free and open-source. It was created out of enthusiasm for clean automotive UI and better battery life on Android Auto. If the app helps you on your drives and you'd like to say thanks:

* **Boosty (International & RU):** [boosty.to/mddg](https://boosty.to/mddg)

---

## Legal

BimmerDash is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by BMW AG or Google LLC**.

"BMW", "M", and related marks are registered trademarks of Bayerische Motoren Werke AG. "Android" and "Android Auto" are trademarks of Google LLC. All other product names and trademarks are the property of their respective owners and are used strictly for compatibility and identification purposes.

This repository contains no proprietary firmware, no factory diagnostic databases, and no code belonging to BMW AG or Google LLC.

---

## License

Copyright (C) 2026 BimmerDash contributors (each commit's author, in the git history).

BimmerDash is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License** as published by the Free Software Foundation, either **version 3 of the License**, or (at your option) any later version ([LICENSE](LICENSE)).

It is distributed in the hope that it will be useful, but **WITHOUT ANY WARRANTY**; without even the implied warranty of **MERCHANTABILITY** or **FITNESS FOR A PARTICULAR PURPOSE**. Each source file names its license on its first line (`SPDX-License-Identifier: GPL-3.0-or-later`).

As section 7(e) of the GPL allows, the license grants no rights under trademark law to the name "BimmerDash" or to the project's artwork: modified versions should carry a distinct name and icon of their own.