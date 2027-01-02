# Changelog

All notable changes to **BimmerDesk** will be documented in this file.
The project follows [Semantic Versioning](https://semver.org/).

## [1.2.0] - 2027-01-02

### Added
- **Operating Modes (`DashMode`):** Five dedicated modes — **Telemetry**, **Clock**, **Sport / Drag**, **G-Force / Power**, and **Video / TV** — switchable with a single tap from the head unit, smartphone, Settings, or Setup Wizard.
- **Sport / Drag Mode (`SportDragRenderer`, `DragRaceManager`):** 24-segment Shift-Light bar (configurable `4600–7400 RPM`), calculated transmission gear (`D1–D8`), thermal warm-up readiness indicator, `0–100` / `100–200 km/h` acceleration timer with sub-sample linear interpolation, persistent personal bests, and Demo launch simulation.
- **G-Force / Power Mode (`DynoRenderer`, `GForceManager`):** Real-time accelerometer G-Force radar with 18-point trail, 4-axis peak hold, tap-to-zero calibration, automatic idle stop, estimated horsepower/torque (`MAF` or `Boost + RPM + Load`), 20-segment peak-hold bars, and live boost/power sparkline.
- **Video / TV Mode (`VideoEngine`, `GlSurfaceCompositor`, `IptvRepository`, `YouTubeResolver`, `YouTubeChunkedDataSource`, `ShareReceiverActivity`):** Media3 ExoPlayer 1.4.1 composited via EGL14 / OpenGL ES 2.0 onto Android Auto and smartphone surfaces with IPTV (`M3U`/`M3U8` multi-playlist manager, groups, favorites, recent history, Smart-TV OSD banner), YouTube playback via Android Share (`ACTION_SEND`) with selectable quality (`Auto / 360p / 480p / 720p / 1080p`), local video playback (`Movies/BimmerDesk`), explicit Fit / Fill (Crop) scaling toggle, and optional bottom-center telemetry mini-HUD.
- **High-Contrast Layout Style (`DashStyle.CONTRAST`):** Decoupled 240° dial layout optimized for crisp readability under Android Auto H.264 4:2:0 video compression, alongside **Standard** and **Minimalism**.
- **Android Auto Dual-Bar Ergonomics:** Top `ActionStrip` (contextual actions, one-tap mode cycle, Settings) paired with side `MapActionStrip` (icon-only playback controls and IPTV favorite toggle) and paginated channel lists safe for 800+ channels.
- **OBD-II Diagnostics & Sensor Expansion:** Read (`Mode 03`/`07`) and clear (`Mode 04`) fault codes with confirmation dialog; 6 new built-in parameters (`STFT`, `LTFT`, `ABS_LOAD`, `PEDAL`, `EGT`, calculated `GEAR`) bringing total built-in sensors to 30; automatic OBD-II/UDS sensor discovery and persistent Last-Connected-Car Demo profile.
- **Voice Alerts (`VoiceAlertManager`):** Optional bilingual (`RU / EN`) cooldown-protected TTS alerts for warm-up readiness, oil/coolant/transmission overheat, overboost, and drag finish times.
- **Clock & Weather Standby Screen:** Automatic clean standby dashboard when OBD is disconnected or in Clock mode.
- **Project Infrastructure:** Gradle 8.7 wrapper, Windows deployment script (`tools/deploy.ps1`), and persistent debug keystore restoration in GitHub Actions (`DEBUG_KEYSTORE_BASE64`).

### Changed
- Rebranded repository, package (`com.zheludov.bimmerdesk`), preferences (`bimmerdesk_prefs`), and documentation to **BimmerDesk**.
- Simplified layout styles to **Standard**, **Minimalism**, and **Contrast**.
- Standardized UI copy and sensor labels across smartphone and Android Auto interfaces in Russian and English.
- Stopped Video / TV playback automatically when switching to any other operating mode.
- Updated `README.md` and `README.ru.md` with comprehensive product documentation.

### Fixed
- Clamped boost pressure display to `>= 0.00 bar` and removed the leading `+` sign.
- Fixed single-tap mode cycling off the Clock screen when OBD is disconnected and Demo Mode is off (skipped duplicate standby step).
- Fixed Android Auto crash on large (800+ channel) IPTV lists by switching pagination buttons to icon-only actions and clamping template list limits and stack depth.
- Deduplicated channel list button between `ActionStrip` and `MapActionStrip` and synced YouTube quality action updates.
- Resolved YouTube HTTP 403 errors on standard videos via chunked byte-range loading, fallback client queue, and stream probing.
- Fixed OBD-II sensor scanner 3-character header handling, multi-ECU bitmask merging, and initial query timeout.

## [1.1.0] - 2026-12-31

### Added
- **Standalone Smartphone Dashboard (`DashboardActivity`):** Fullscreen cockpit directly on your phone without Android Auto, with screen-awake lock, display-cutout handling, playback controls, and selectable orientation (`Landscape` / `Portrait` / `Auto`).
- **7-Step Setup Wizard (`SetupWizardActivity`):** Fullscreen guided setup covering language, vehicle profile, permissions, Bluetooth OBD-II adapter, theme, grid, phone orientation, boost scale, sensors, weather city, and fuel tank capacity.
- **Head Unit First-Run Handoff:** Launching BimmerDesk in Android Auto before setup displays a prompt to check the smartphone and automatically opens the setup wizard on the phone.
- **Head Unit Sensor Selection:** Customize top gauge slots and bottom bar slots directly from Android Auto Settings.
- **Configurable Boost Gauge Scale:** Adjustable range from `0.8` to `3.0 bar` (default `1.5 bar`) with automatic red overboost alert threshold at 80% of the chosen scale.
- **Manual OBD-II Connect/Disconnect Button** in smartphone settings and clean green-underline status indicators.

## [1.0.0] - 2026-12-31

### Added
- Initial architecture of **BimmerDesk** (`com.zheludov.bimmerdesk`) under GPL-3.0.
- Lightweight Android Auto `CarAppService` (`NAVIGATION` category) replacing heavy navigation apps in the primary slot.
- Live OBD-II & BMW UDS telemetry over Bluetooth SPP (ELM327 / vLinker) with ISO-TP Flow Control (`ATFCSH6F1` / `ATFCSD` / `ATFCSM1`) for multi-frame modules (`EGS`, `IHKA`, `KOMBI`).
- Smooth 3-stage thermal gradient (`<60 °C` cool blue -> `60-110 °C` warm amber -> `>110 °C` vivid red).
- Boost gauge (`bar`) with peak tick marker directly on the arc.
- Fullscreen `3x3` / `4x4` layouts, Coolwalk split-screen adaptation, and compact Coolwalk tile (`4` / `6` / `8` sensors).
- Vehicle profiles (`BMW E-Series`, `F-Series`, `G-Series`, `Generic OBD-II`), Custom PID / UDS sensor builder, dynamic media switcher, GPS-free city weather, and `RU / EN` localization.