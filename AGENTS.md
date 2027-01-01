# BimmerDash — agent rules

## Hard rules (maintainer's instructions)
- **No GitHub releases without an explicit command from the maintainer in the current conversation.**
  This includes `gh release create`, pushing tags, uploading APKs as release assets and bumping
  `versionCode` / `versionName` in `app/build.gradle.kts` for a release.
- Never commit signing keys (`*.keystore`, `*.jks`) or passwords.
- Work on feature branches and open a PR; the maintainer merges into `main`.
- Talk to the maintainer in Russian.

## Build
- Android app, Kotlin, AGP 8.5.2, Gradle 8.7 (wrapper), JDK 17+, compileSdk/targetSdk 34, minSdk 26.
- `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
- If `debug.keystore` exists at the repo root it signs debug builds (the maintainer's "AA Dash Debug" key,
  same key as the published releases). The agent VM does not have it, so APKs built here are signed with a
  random key: they are only good for compile checks and cannot update the app on the maintainer's phone.
- The agent VM gets HTTP 429 from Maven Central; `.agents/maven-mirror.gradle` (installed to
  `~/.gradle/init.d/` by `.agents/environment.json`) routes it through Google's mirror.
- CI (`.github/workflows/build.yml`) builds a debug APK artifact on every push. It does not publish releases.

## Installing on the phone
- The agent VM cannot reach the phone. The maintainer runs `tools/deploy.ps1` on Windows:
  git pull → build with the local `debug.keystore` (JDK or Docker) → `adb install -r -i com.android.vending`.
- Android Auto only lists apps whose installer is Google Play, hence `-i com.android.vending`.
- After pushing a branch, tell the maintainer the exact command, e.g. `.\tools\deploy.ps1 -Branch <branch>`.
