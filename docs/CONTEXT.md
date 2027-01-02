# BimmerDesk — Контекст проекта и бэклог

## 1. Общая информация о проекте
- **Приложение:** BimmerDesk (ранее BimmerDash) — автомобильная приборная панель (OBD-II + BMW UDS + медиаплеер + погода).
- **Платформы:** Android-смартфон (портрет и альбом) + Android Auto (`CarAppService` / `NavigationTemplate` + `SurfaceCallback`).
- **Репозиторий:** `https://github.com/hardcoremaddog/BimmerDesk`
- **Локальный путь на Windows:** `C:\BimmerDesk`
- **Пакет / `applicationId`:** `com.zheludov.bimmerdesk` (`app/src/main/java/com/zheludov/bimmerdesk/`)
- **Активная ветка Git:** `dev` (в `main` — только релизы и только по явной команде мейнтейнера).
- **Языки интерфейса:** RU / EN (переключаются в настройках, локализация в `Strings.kt`).

---

## 2. Сборка, деплой и особенности окружения

### Сборка APK и отправка на телефон (Windows + Docker/JDK + ADB)
Основной скрипт — `tools/deploy.ps1` (поддерживает локальный JDK 17+ и автоматический fallback на Docker `ghcr.io/cirruslabs/android-sdk:34` с `./gradlew assembleDebug`, динамически определяет устройство из `adb devices`, в том числе по беспроводному ADB / mDNS):
```powershell
cd C:\BimmerDesk
.\tools\deploy.ps1 -Branch dev -DownloadsOnly
```
- Готовый файл: `C:\BimmerDesk\app\build\outputs\apk\debug\app-debug.apk`.
- Подписывается локальным ключом `C:\BimmerDesk\debug.keystore` (git-ignored).
- Для тестирования в Android Auto через **KingInstaller** APK копируется в `/sdcard/Download/BimmerDesk-debug.apk` (`-DownloadsOnly` или `-PushToDownloads`).
- Прямая установка через ADB с тегом Google Play (`adb install -r -i com.android.vending`) доступна через `.\tools\deploy.ps1 -Branch dev`.

### Сохранение настроек
- `SharedPreferences` (`bimmerdesk_prefs`) сохраняются через **Android Auto Backup** — после переустановки адаптер (`vLinker BM-Android`) и слоты восстанавливаются автоматически.
- **Доступ к уведомлениям (медиа)** Android при переустановке сбрасывает — его нужно включать вручную, иначе реальные треки не подхватываются.

---

## 3. Ключевые файлы архитектуры

| Файл | Назначение |
|---|---|
| `Prefs.kt` | Хранение настроек (`bimmerdesk_prefs`). Разделены `DashTheme` (цвета) и `DashStyle` (геометрия: `STANDARD`, `MINIMAL`). `PhoneOrientation` (`AUTO`, `LANDSCAPE`, `PORTRAIT`), `isPlayerFullscreenWithoutObd`, масштаб шрифта, слоты датчиков. |
| `DashRenderer.kt` | Основной Canvas-рендерер. Кэширование фона, стиль `STANDARD`, карточка плеера (`drawPlayerCard`, `drawNoMediaCard`, процедурная демо-обложка `getDemoCoverArt`), метод `isPlayerVisible(...)`. |
| `DashStyleRenderer.kt` | Отдельный рендерер для стиля `MINIMAL` (полноэкранный и компактный/портретный режимы). |
| `DashboardActivity.kt` | Экран дашборда на смартфоне, панель кнопок (`prevBtn`, `playPauseBtn`, `nextBtn`, настройки). |
| `ClockCarAppService.kt` | Android Auto сервис (`DashScreen`, `ActionStrip`, экраны настроек `AppearanceScreen`, `StylePickerScreen` и т. д.). |
| `MainActivity.kt` | Экран настроек на смартфоне (зелёные галочки статусов, ориентация, масштаб шрифта, раздельные кнопки стиля и темы). |
| `SetupWizardActivity.kt` | Мастер первоначальной настройки (7 шагов). На 4-м шаге добавлен выбор стиля дизайна. |
| `MediaManager.kt` | Работа с системными `MediaSession`, демо-трек `Night Drive — BimmerDesk`, заглушка `Нет медиа`. |
| `ObdManager.kt` | Bluetooth SPP + ELM327 + BMW UDS, расчёт расхода, отслеживание `peakBoost`, демо-режим. |
| `Strings.kt` | Локализация (`S.t`, `styleTitle`, `themeTitle`, названия датчиков и единиц). |

---

## 4. Что уже реализовано

1. **Настройки и UI смартфона:**
   - Статусы в `MainActivity.kt` переведены на зелёные галочки справа (`✓`).
   - Порядок ориентации: `Авто -> Альбомная -> Портретная`, дефолт — `AUTO`.
   - Кнопки управления плеером (`⏮ / ⏯ / ⏭`) скрываются в портретном режиме смартфона (остаётся шестерёнка).
2. **Шрифты, портрет и пик наддува:**
   - Масштаб шрифта на смартфоне работает и в портрете, и в альбоме (не затрагивая Android Auto).
   - Увеличены часы и погода в портретном режиме.
   - В портретной плитке «Наддув» добавлен полупрозрачный `Пик +X.XX`.
3. **Медиаплеер:**
   - Обложка тянется на всю карточку плеера (edge-to-edge) с градиентным затемнением снизу под текст и прогресс-бар.
   - В демо-режиме — трек `Night Drive — BimmerDesk` с процедурной ночной обложкой (BMW Angel Eyes + M-трейлы).
   - Без активной музыки (вне демо) — заглушка `Нет медиа` / `No Media` с винилом и нотой без пустого прогресс-бара.
4. **Стили дизайна и темы:**
   - `DashStyle` и `DashTheme` полностью разделены.
   - Актуальные стили (3): `STANDARD` («Стандартный»), `MINIMAL` («Минимализм») и `CONTRAST` («Контрастный» — чёткие 240° шкалы в духе BMW F30 NBT Sport Displays без размытия и тёмных градиентов, оптимизирован под сжатие H.264 4:2:0 в Android Auto). Промежуточные стили (`CarPlay Glass`, `BMW Live Cockpit`, `Bento Grid`) удалены.
   - Выбор стиля добавлен в `MainActivity.kt`, `ClockCarAppService.kt` (AA) и `SetupWizardActivity.kt` (шаг 4 из 7).
5. **Режим ожидания без OBD и экран первичной настройки в AA:**
   - Когда OBD не подключён (и не демо), вместо плеера рисуется стильный дашборд ожидания поверх текущего фона темы: крупные часы, M-полоска / акцент, день недели, дата и полупрозрачная карточка погоды (с почасовым прогнозом на широком и портретном экране).
   - Кнопки плеера (`DashboardActivity` и `ActionStrip` в AA) автоматически скрываются без OBD (`isPlayerVisible(...) == false`), а `ActionStrip` в `ClockCarAppService.kt` реактивно обновляется через `invalidate()` при изменении видимости кнопок.
   - В `SetupOnPhoneScreen` убрана неработающая (заблокированная Android 10+ BAL) кнопка «Открыть на телефоне», текст сокращён под 2 строки Coolwalk, оставлена кнопка «Пропустить».
6. **Инфраструктура и ребрендинг (выполнено в `dev`):**
   - Исправлены ошибки сборки в `DashboardActivity.kt` (`onResume`) и `ClockCarAppService.kt` (`visW: Float`).
   - Добавлены Gradle Wrapper 8.7, `tools/deploy.ps1` (включая `-DownloadsOnly` для KingInstaller) и `AGENTS.md`.
   - Проект, пакет (`com.zheludov.bimmerdesk`), настройки (`bimmerdesk_prefs`) и GitHub-репозиторий переименованы в **BimmerDesk**.
7. **Сканирование датчиков OBD-II / BMW UDS и Демо-профиль последнего авто (как в Car Scanner):**
   - Исправлены баги в `ObdManager.kt` (`executeProbeItems` больше не режет 3-символьные адреса `7DF`/`7E1` до 2 символов, таймаут первого OBD-запроса увеличен до 4500 мс под `SEARCHING...`, объединение битовых масок `0100`/`0120`/`0140`/`0160` со всех ЭБУ, исправлены пропущенные `$` в `saveCarDumpFromLog` и `SetupWizardActivity.kt`, устранена гонка Bluetooth-сокетов).
   - Добавлено авто-определение поддерживаемых датчиков при подключении к реальному авто и по ходу езды (включая BMW UDS `ATF` и `CABIN`).
   - В Демо-режиме (`startDemo`) при наличии профиля последнего авто оживляются только датчики этого автомобиля (остальные честно показывают `--`); в выборе датчиков (`SetupWizardActivity` и `MainActivity`) найденные датчики поднимаются вверх с `✓`, а рядом с Демо показывается статус профиля с кнопкой сброса.

---

## 5. Текущие задачи и бэклог (что делать дальше)

### [x] Приоритет 1 — Проверить сборку и запушить `dev`
- Выполнено: ошибки компиляции в `DashboardActivity.kt` и `ClockCarAppService.kt` исправлены, чистая сборка `./gradlew clean assembleDebug` проходит, изменения запушены в `origin/dev`.

### [ ] Приоритет 2 — Управление плеером в демо-режиме
- **Проблема:** в демо-режиме, когда нет активного реального плеера (`activeController == null`), кнопки `⏮ / ⏯ / ⏭` ничего не делают.
- **Задача:** в `MediaManager.kt` реализовать переключение паузы/воспроизведения и перелистывание нескольких демо-треков при отсутствии реальной `MediaSession`. Как только появляется реальный трек (при включённом доступе к уведомлениям), управление и отображение должны мгновенно переключаться на него.

### [x] Приоритет 3 — Реактивность `ActionStrip` в Android Auto
- Выполнено: `DashScreen` отслеживает изменение `showPlayerControls` в `onRedraw` / `onMediaChange` / `onVisibleAreaChanged` / `onSurfaceAvailable` и вызывает `invalidate()`.

### [ ] Приоритет 4 — Полировка дашборда ожидания «без OBD»
- Проверить визуально на реальном ГУ BMW и смартфоне новый экран ожидания (часы, день недели, дата, погода) во всех темах (`TRICOLOR`, `STRICT_BW`, `AMBER`, `SPORT_BLUE`) и в Coolwalk split/compact.

---

## 6. Ветка `experimental` (экспериментальный функционал)
Разработка ведётся строго в отдельной ветке **`experimental`** (не мержится в `dev` / `main` без явной команды).

- **Режимы экрана (`DashMode`):** `TELEMETRY`, `LOUNGE`, `SPORT_DRAG`, `DYNO`, `VIDEO` (объединённый «Видео / ТВ»: IPTV + YouTube + локальные; переключение с `VIDEO` на другой режим останавливает воспроизведение; быстрый цикл кнопкой `ic_aa_mode` слева от `⚙`).
- **Шаблоны дизайна (`DashStyle`, независимые от темы):** `STANDARD`, `MINIMAL`, `CONTRAST`, `SPORT_DIALS` (круглые шкалы со стрелкой BMW/Porsche), `PRO_BARS` (горизонтальные сегментные полосы с `MIN/MAX` за поездку).
- **Android Auto (`ClockCarAppService.kt`):** `NavigationTemplate` с **двумя панелями** — верхняя `ActionStrip` (контекст + смена режима + `⚙`) и боковая `MapActionStrip` (управление треками `[⏮] [▶/⏸] [⏭]` всегда при включённом плеере / играющей музыке, а в `VIDEO` + кнопка менеджера каналов).
- **Композитор Android Auto (`GlSurfaceCompositor.kt`):** EGL14 / OpenGL ES 2.0 `HandlerThread`, смешивающий OES-текстуру `ExoPlayer` и Canvas-оверлей (мини-HUD внизу по центру **без часов** + Smart-TV OSD-баннер с номером канала, `★`, `След:` и бейджем качества YouTube) без конфликта продюсеров; поддержка **Fit / Fill (Crop)** (только явный тумблер в настройках, без случайного долгого тапа).
- **Видео и IPTV (`VideoEngine.kt`, `YouTubeChunkedDataSource.kt`, `IptvRepository.kt`, `IptvPlaylistManagerDialog.kt`, `IptvPickerDialog.kt`, `YouTubeResolver.kt`, `ShareReceiverActivity.kt`):**
  - Media3 ExoPlayer 1.4.1 (`hls`, `rtsp`, `datasource`) с `YouTubeChunkedDataSource` (2 МБ byte-range чанки для `googlevideo.com/videoplayback` против `HTTP 403` на длинных роликах), выбором качества YouTube (`Авто / 360p / 480p / 720p / 1080p` с сохранением позиции), `MergingMediaSource` и очередью fallback.
  - Менеджер плейлистов M3U (`IptvPlaylistManagerDialog.kt`: активный, обновить, переименовать, удалить, добавить), тег `playlistName`, избранное `★` и история последних 10 каналов; в AA — `IptvManagerScreen`, `IptvPlaylistsScreen`, `IptvChannelListScreen` (6 строк + пагинация `◀/▶`), `YouTubeQualityScreen`.
  - Извлечение ссылок YouTube через InnerTube (`ANDROID_VR 1.62.27` → `IOS 20.10.4` HLS → `ANDROID 20.10.38`, без `thirdParty`, сбор кандидатов с 2 рабочих клиентов), «Поделиться» (`ACTION_SEND`, `text/plain`), локальные видео из `Movies/BimmerDesk`.
- **G-Метр / Дино (`GForceManager.kt`, `DynoRenderer.kt`):**
  - Экран `DYNO` (анти-H.264 `#050608`): живой **G-Force радар (G-Ball)** с акселерометра (без разрешений, авто-стоп при простое, калибровка нуля тапом, симуляция в демо-режиме), 18-точечным шлейфом и пиками по 4 осям.
  - **BMW M Sport Displays (Л.С. / Нм)** по OBD-II (`MAF` / `Boost+RPM+Load`), 20-сегментные полосы с пик-метками и живой график-спарклайн наддува/мощности.
- **Спорт / Драг и диагностика (`SportDragRenderer.kt`, `DragRaceManager.kt`, `VoiceAlertManager.kt`, `ObdManager.kt`):**
  - Экран `SPORT_DRAG` (анти-H.264 `#050608`): 24-сегментный M Shift-Light bar (с настраиваемым порогом `4600..7400 RPM`), расчёт передачи **ZF 8HP50** (`RPM / SPEED`), Warm-up Guard (`ПРОГРЕВ` / `READY`), Dragy-таймер `0–100` / `100–200` с линейной интерполяцией, рекордами и демо-симуляцией заезда.
  - Голосовые TTS-алерты с cooldown (прогрев, перегрев масла/ОЖ/АКПП, передув, финиш драг-заезда).
  - 6 новых OBD-II датчиков: `STFT` (`0106`), `LTFT` (`0107`), `ABS_LOAD` (`0143`), `PEDAL` (`0149`), `EGT` (`0178`), расчётный `GEAR`.
  - Сканер и сброс ошибок ЭБУ (**OBD-II Mode 03 / 07 / 04**) в `MainActivity.kt` с диалогом подтверждения.

