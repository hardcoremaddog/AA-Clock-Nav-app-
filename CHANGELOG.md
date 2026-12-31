# Changelog

All notable changes to **BimmerDash** will be documented in this file.
The project follows [Semantic Versioning](https://semver.org/).

## [1.1.0] - 2026-12-31

### Added
- **Standalone Smartphone Dashboard (`DashboardActivity`):** Fullscreen cockpit directly on your phone without Android Auto, with screen-awake lock, display-cutout handling, playback controls, and selectable orientation (`Landscape` / `Portrait` / `Auto`).
- **7-Step Setup Wizard (`SetupWizardActivity`):** Fullscreen guided setup covering language, vehicle profile, permissions, Bluetooth OBD-II adapter, theme, grid, phone orientation, boost scale, sensors, weather city, and fuel tank capacity.
- **Head Unit First-Run Handoff:** Launching BimmerDash in Android Auto before setup displays a prompt to check the smartphone and automatically opens the setup wizard on the phone.
- **Head Unit Sensor Selection:** Customize top gauge slots and bottom bar slots directly from Android Auto Settings.
- **Configurable Boost Gauge Scale:** Adjustable range from `0.8` to `3.0 bar` (default `1.5 bar`) with automatic red overboost alert threshold at 80% of the chosen scale.
- **Manual OBD-II Connect/Disconnect Button** in smartphone settings and clean green-underline status indicators.

## [1.0.0] - 2026-12-31

### Added
- Initial architecture of **BimmerDash** (`com.zheludov.bimmerdash`) under GPL-3.0.
- Lightweight Android Auto `CarAppService` (`NAVIGATION` category) replacing heavy navigation apps in the primary slot.
- Live OBD-II & BMW UDS telemetry over Bluetooth SPP (ELM327 / vLinker) with ISO-TP Flow Control (`ATFCSH6F1` / `ATFCSD` / `ATFCSM1`) for multi-frame modules (`EGS`, `IHKA`, `KOMBI`).
- Smooth 3-stage thermal gradient (`<60 °C` cool blue -> `60-110 °C` warm amber -> `>110 °C` vivid red).
- Boost gauge (`bar`) with peak tick marker directly on the arc.
- Fullscreen `3x3` / `4x4` layouts, Coolwalk split-screen adaptation, and compact Coolwalk tile (`4` / `6` / `8` sensors).
- Vehicle profiles (`BMW E-Series`, `F-Series`, `G-Series`, `Generic OBD-II`), Custom PID / UDS sensor builder, dynamic media switcher, GPS-free city weather, and `RU / EN` localization.