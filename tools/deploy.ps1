# SPDX-License-Identifier: GPL-3.0-or-later
<#
.SYNOPSIS
    Pull the latest code, build the debug APK and install it on a phone via ADB.

.DESCRIPTION
    Dev loop for BimmerDesk on Windows:
      1. git pull (optionally switching to -Branch)
      2. build app-debug.apk with .\gradlew.bat (local JDK 17+) or Docker
      3. adb install -r -i com.android.vending  (so Android Auto shows the app)
      4. launch the app on the phone

    Put your signing key at the repo root as debug.keystore (git-ignored).
    Without it the APK is signed with a different key and cannot be installed
    over the existing BimmerDesk build on the phone.

.EXAMPLE
    .\tools\deploy.ps1
.EXAMPLE
    .\tools\deploy.ps1 -Branch dev
.EXAMPLE
    .\tools\deploy.ps1 -Branch dev -DownloadsOnly
.EXAMPLE
    .\tools\deploy.ps1 -Connect 192.168.1.50:5555 -NoPull
#>
[CmdletBinding()]
param(
    [string]$Branch,            # switch to this branch before pulling
    [string]$Device,            # adb serial / ip:port when several devices are attached
    [string]$Connect,           # ip:port for wireless ADB (adb connect)
    [switch]$NoPull,            # build the current working tree as-is
    [switch]$NoBuild,           # use the already built APK
    [switch]$Docker,            # force the Docker build even if a JDK is installed
    [switch]$Reinstall,         # uninstall first (WIPES app settings) - for key mismatch
    [switch]$NoLaunch,          # do not start the app after install
    [switch]$PushToDownloads,   # also copy APK to /sdcard/Download/<DownloadName> via adb push
    [switch]$DownloadsOnly,     # copy APK to /sdcard/Download/<DownloadName> and skip adb install
    [switch]$NoInstall,         # skip adb install and launch
    [string]$DownloadName = "BimmerDesk-debug.apk"
)

if ($DownloadsOnly) {
    $PushToDownloads = $true
    $NoInstall = $true
}

$ErrorActionPreference = "Stop"
$Package = "com.zheludov.bimmerdesk"
$DockerImage = "ghcr.io/cirruslabs/android-sdk:34"
$Root = Split-Path -Parent $PSScriptRoot
$Apk = Join-Path $Root "app\build\outputs\apk\debug\app-debug.apk"
Set-Location $Root

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Fail($msg) { Write-Host "ERROR: $msg" -ForegroundColor Red; exit 1 }
function Invoke-Native {
    param([string]$Exe, [string[]]$ArgList)
    & $Exe @ArgList
    if ($LASTEXITCODE -ne 0) { Fail "'$Exe $($ArgList -join ' ')' exited with code $LASTEXITCODE" }
}

# ---------------------------------------------------------------- keystore
if (-not (Test-Path (Join-Path $Root "debug.keystore"))) {
    Write-Host "WARNING: debug.keystore not found in $Root." -ForegroundColor Yellow
    Write-Host "         The APK will be signed with a random key and will not update the installed app." -ForegroundColor Yellow
}

# ---------------------------------------------------------------- git
if (-not $NoPull) {
    Step "Updating code from GitHub"
    Invoke-Native git @("fetch", "--prune", "origin")
    if ($Branch) {
        Invoke-Native git @("checkout", $Branch)
        Invoke-Native git @("pull", "--ff-only", "origin", $Branch)
    } else {
        Invoke-Native git @("pull", "--ff-only")
    }
    Write-Host ("Now at: " + (git log -1 --format="%h %s (%an)"))
}

# ---------------------------------------------------------------- build
if (-not $NoBuild) {
    $haveJava = $env:JAVA_HOME -or (Get-Command java -ErrorAction SilentlyContinue)
    $useDocker = $Docker -or -not $haveJava
    if ($useDocker) {
        if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
            Fail "No JDK and no Docker found. Install JDK 17+ or Docker Desktop."
        }
        Step "Building debug APK in Docker ($DockerImage)"
        # local.properties holds a Windows sdk.dir that breaks the Linux container.
        $lp = Join-Path $Root "local.properties"
        $lpBak = "$lp.deploy-bak"
        if (Test-Path $lp) { Move-Item $lp $lpBak -Force }
        try {
            Invoke-Native docker @("run", "--rm", "-t",
                "-v", "${Root}:/project",
                "-v", "bimmerdesk-gradle:/root/.gradle",
                "-w", "/project", $DockerImage,
                "sh", "./gradlew", "assembleDebug", "--no-daemon")
        } finally {
            if (Test-Path $lpBak) { Move-Item $lpBak $lp -Force }
        }
    } else {
        if (-not ($env:ANDROID_HOME -or $env:ANDROID_SDK_ROOT -or (Test-Path (Join-Path $Root "local.properties")))) {
            Fail "Android SDK not found: set ANDROID_HOME or create local.properties with sdk.dir=..."
        }
        Step "Building debug APK with Gradle"
        Invoke-Native (Join-Path $Root "gradlew.bat") @("assembleDebug")
    }
}
if (-not (Test-Path $Apk)) { Fail "APK not found: $Apk" }

# ---------------------------------------------------------------- adb
$adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
if (-not $adb) {
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")) {
        if ($sdk -and (Test-Path "$sdk\platform-tools\adb.exe")) { $adb = "$sdk\platform-tools\adb.exe"; break }
    }
}
if (-not $adb) { Fail "adb not found. Add platform-tools to PATH or set ANDROID_HOME." }

if ($Connect) {
    Step "Connecting to $Connect over Wi-Fi"
    Invoke-Native $adb @("connect", $Connect)
    if (-not $Device) { $Device = $Connect }
}

$lines = & $adb devices | Select-Object -Skip 1 | Where-Object { $_.Trim() }
$ready = @($lines | Where-Object { $_ -match "\tdevice$" } | ForEach-Object { ($_ -split "\t")[0] })
$bad = @($lines | Where-Object { $_ -notmatch "\tdevice$" })
if ($bad) { Write-Host "Not ready: $($bad -join ', ')  (unauthorized = confirm the prompt on the phone)" -ForegroundColor Yellow }
if (-not $Device) {
    if ($ready.Count -eq 0) { Fail "No phone connected. Enable USB debugging, plug in the cable and accept the prompt." }
    if ($ready.Count -gt 1) { Fail "Several devices: $($ready -join ', '). Pick one with -Device <serial>." }
    $Device = $ready[0]
}
$adbArgs = @("-s", $Device)

if ($PushToDownloads) {
    $RemotePath = "/sdcard/Download/$DownloadName"
    Step "Pushing APK to $Device ($RemotePath)"
    Invoke-Native $adb ($adbArgs + @("push", $Apk, $RemotePath))
}

if (-not $NoInstall) {
    if ($Reinstall) {
        Step "Uninstalling $Package (settings will be lost)"
        & $adb @adbArgs uninstall $Package | Out-Host
    }

    Step "Installing on $Device"
    # -i com.android.vending marks Google Play as the installer: Android Auto then
    # lists the app without KingInstaller/Shizuku.
    function Invoke-AdbCapture([string[]]$ArgList) {
        # PS 5.1 turns redirected native stderr into terminating errors under "Stop".
        $old = $ErrorActionPreference; $ErrorActionPreference = "Continue"
        try { return ((& $adb @adbArgs @ArgList 2>&1) | ForEach-Object { "$_" }) -join "`n" }
        finally { $ErrorActionPreference = $old }
    }
    $out = Invoke-AdbCapture @("install", "-r", "-i", "com.android.vending", $Apk)
    Write-Host $out
    if ($out -notmatch "Success") {
        if ($out -match "UPDATE_INCOMPATIBLE|signatures do not match") {
            Fail "Signature mismatch with the installed app. Use the same debug.keystore, or re-run with -Reinstall (wipes settings)."
        }
        Write-Host "Install with Play installer tag failed, retrying plain install (app may be hidden in Android Auto)..." -ForegroundColor Yellow
        $out = Invoke-AdbCapture @("install", "-r", $Apk)
        Write-Host $out
        if ($out -notmatch "Success") { Fail "adb install failed." }
    }

    & $adb @adbArgs shell pm list packages -i $Package | Out-Host

    if (-not $NoLaunch) {
        Step "Launching BimmerDesk"
        & $adb @adbArgs shell monkey -p $Package -c android.intent.category.LAUNCHER 1 | Out-Null
    }
}
Write-Host "`nDone." -ForegroundColor Green
