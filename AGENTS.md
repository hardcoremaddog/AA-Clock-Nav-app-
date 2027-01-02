# BimmerDesk — agent rules

## Hard rules (maintainer's instructions)
- **Active development branch is `dev`.** Commit and push regular work to `dev` (or feature branches targeting `dev`).
- **Never commit, push, or merge into `main` without an explicit command from the maintainer in the current conversation.** `main` is strictly for releases.
- **No GitHub releases without an explicit command from the maintainer in the current conversation.**
  This includes `gh release create`, pushing tags, uploading APKs as release assets, and bumping
  `versionCode` / `versionName` in `app/build.gradle.kts` for a release.
- Never commit signing keys (`*.keystore`, `*.jks`) or passwords.
- Talk to the maintainer in Russian.
- Read `docs/CONTEXT.md` for architecture overview, completed milestones, and the current prioritized backlog.
- **Trigger words from maintainer**:
  - Message ending with **`ххх`** (or `xxx`) → discussion/analysis mode ONLY: share thoughts, options, and plan, make **no** file edits or commits, and wait for confirmation.
  - Message ending with **`го`** (or standalone `Го` / `го`) → implement immediately, verify `./gradlew --no-daemon assembleDebug`, commit, and push to `origin/dev`.

## Local copy & sync (`C:\BimmerDesk`) — MANDATORY REMINDER
- The maintainer keeps a local working copy on Windows at `C:\BimmerDesk` so they can build with their local `debug.keystore` and push the APK to the phone over ADB.
- The cloud agent VM cannot write directly to `C:\BimmerDesk`; synchronization happens via GitHub (`dev` branch).
- **After EVERY push to `origin/dev`, ALWAYS end the reply with a ready-to-copy PowerShell block** reminding the maintainer to pull `dev` into `C:\BimmerDesk` and push the built APK to the phone's `/sdcard/Download/` folder (via `.\tools\deploy.ps1 -Branch dev -DownloadsOnly`, optionally also noting `.\tools\deploy.ps1 -Branch dev` for direct ADB install).

## Build
- Android app, Kotlin, AGP 8.5.2, Gradle 8.7 (wrapper), JDK 17+, compileSdk/targetSdk 34, minSdk 26.
- `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
- If `debug.keystore` exists at the repo root (`C:\BimmerDesk\debug.keystore`, git-ignored) it signs debug builds (the maintainer's "AA Dash Debug" key, same key as published releases). The cloud agent VM does not have it, so APKs built here are signed with a random key: they are only for compile checks and cannot update the app on the maintainer's phone.
- The cloud VM gets HTTP 429 from Maven Central; the project setup script installs Google's Maven Central mirror into `~/.gradle/init.d/maven-mirror.gradle`.
- CI (`.github/workflows/build.yml`) builds a debug APK artifact on every push. It does not publish releases.

## Installing / pushing APK to the phone
- The cloud agent VM cannot reach the phone. From `C:\BimmerDesk` on Windows, the maintainer runs `tools/deploy.ps1`:
  - Pull `dev` → build with local `debug.keystore` → push APK to `/sdcard/Download/BimmerDesk-debug.apk`:
    `cd C:\BimmerDesk; .\tools\deploy.ps1 -Branch dev -DownloadsOnly`
  - Pull `dev` → build → install directly over ADB with Google Play installer tag (`-i com.android.vending` so Android Auto lists the app):
    `cd C:\BimmerDesk; .\tools\deploy.ps1 -Branch dev`
  - Both (push to Downloads + install directly):
    `cd C:\BimmerDesk; .\tools\deploy.ps1 -Branch dev -PushToDownloads`
