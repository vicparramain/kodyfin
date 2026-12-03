# Runs the Gradle wrapper with the portable toolchain in %LOCALAPPDATA%\kodyfin-launcher-tools
# (Temurin 17, the Android SDK, and Gradle's own cache), so nothing needs installing or admin rights.
#
#   powershell -ExecutionPolicy Bypass -File tools\gradle.ps1 testDebugUnitTest assembleRelease
#
# A live check against the real Jellyfin (GET requests only) reads JELLYFIN_* from kodyfin's .env,
# never printing them:
#   powershell -ExecutionPolicy Bypass -File tools\gradle.ps1 testDebugUnitTest -PkodyfinEnv=C:\...\kodyfin\.env
param([Parameter(ValueFromRemainingArguments = $true)][string[]]$GradleArgs)

$ErrorActionPreference = 'Stop'
$tools = Join-Path $env:LOCALAPPDATA 'kodyfin-launcher-tools'
$jdk = Get-ChildItem (Join-Path $tools 'jdk17') -Directory | Select-Object -First 1
if (-not $jdk) { throw "No JDK under $tools\jdk17" }
$env:JAVA_HOME = $jdk.FullName
$env:ANDROID_HOME = Join-Path $tools 'android-sdk'
$env:GRADLE_USER_HOME = Join-Path $tools 'gradle-home'

$repo = Split-Path -Parent $PSScriptRoot
$local = Join-Path $repo 'local.properties'
if (-not (Test-Path $local)) {
    # local.properties is git-ignored: it only says where this machine's SDK is
    # A properties file: forward slashes, and the drive letter's colon escaped
    $sdk = ($env:ANDROID_HOME -replace '\\', '/') -replace ':', '\:'
    [System.IO.File]::WriteAllText($local, "sdk.dir=$sdk`n")
}

Push-Location $repo
try {
    & (Join-Path $repo 'gradlew.bat') @GradleArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
