# BimmerDash — agent rules

## Hard rules (maintainer's instructions)
- **Active development branch is `dev`.** Commit and push regular work to `dev` (or feature branches targeting `dev`).
- **Never commit, push, or merge into `main` without an explicit command from the maintainer in the current conversation.** `main` is strictly for releases.
- **No GitHub releases without an explicit command from the maintainer in the current conversation.**
  This includes `gh release create`, pushing tags, uploading APKs as release assets, and bumping
  `versionCode` / `versionName` in `app/build.gradle.kts` for a release.
- Never commit signing keys (`*.keystore`, `*.jks`) or passwords.
- Talk to the maintainer in Russian.

## Local copy & sync (`C:\BimmerDesk`)
- The maintainer also keeps a local working copy on Windows at `C:\BimmerDesk` and wants it to stay up to date.
- The cloud agent VM cannot write directly to `C:\BimmerDesk`; synchronization happens via GitHub (`dev` branch).
- Always push finished changes to `origin/dev` and tell the maintainer the exact command to sync locally in `C:\BimmerDesk` (e.g., `git pull origin dev` or `.\tools\deploy.ps1 -Branch dev`).

## Build
- Android app, Kotlin, AGP 8.5.2, Gradle 8.7 (wrapper), JDK 17+, compileSdk/targetSdk 34, minSdk 26.
- `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
- If `debug.keystore` exists at the repo root (`C:\BimmerDesk\debug.keystore`, git-ignored) it signs debug builds (the maintainer's "AA Dash Debug" key, same key as published releases). The cloud agent VM does not have it, so APKs built here are signed with a random key: they are only for compile checks and cannot update the app on the maintainer's phone.
- The cloud VM gets HTTP 429 from Maven Central; the project setup script installs Google's Maven Central mirror into `~/.gradle/init.d/maven-mirror.gradle`.
- CI (`.github/workflows/build.yml`) builds a debug APK artifact on every push. It does not publish releases.

## Installing on the phone
- The cloud agent VM cannot reach the phone. From `C:\BimmerDesk` on Windows, the maintainer runs `tools/deploy.ps1`:
  `git pull` → build with the local `debug.keystore` (JDK or Docker) → `adb install -r -i com.android.vending`.
- Android Auto only lists apps whose installer is Google Play, hence `-i com.android.vending`.
- After pushing to `dev`, remind the maintainer they can sync and deploy with `.\tools\deploy.ps1 -Branch dev` (or just `git pull` to update files without building/installing).
