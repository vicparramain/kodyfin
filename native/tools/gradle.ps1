# Runs Vesper's Gradle wrapper with the portable toolchain in %LOCALAPPDATA%\kodyfin-launcher-tools
# (Temurin 17, the Android SDK, and Gradle's own cache, shared with companion/), so nothing needs
# installing or admin rights.
#
#   powershell -ExecutionPolicy Bypass -File native\tools\gradle.ps1 testReleaseUnitTest assembleRelease assemblePlain
#
# The APKs: app\build\outputs\apk\release\app-release.apk (R8, what the TV measures) and
# app\build\outputs\apk\plain\app-plain.apk (no R8, the fallback if the minified one misbehaves).
param([Parameter(ValueFromRemainingArguments = $true)][string[]]$GradleArgs)

$ErrorActionPreference = 'Stop'
$tools = Join-Path $env:LOCALAPPDATA 'kodyfin-launcher-tools'
$jdk = Get-ChildItem (Join-Path $tools 'jdk17') -Directory | Select-Object -First 1
if (-not $jdk) { throw "No JDK under $tools\jdk17" }
$env:JAVA_HOME = $jdk.FullName
$env:ANDROID_HOME = Join-Path $tools 'android-sdk'
$env:GRADLE_USER_HOME = Join-Path $tools 'gradle-home'

$project = Split-Path -Parent $PSScriptRoot
$local = Join-Path $project 'local.properties'
if (-not (Test-Path $local)) {
    # local.properties is git-ignored: it only says where this machine's SDK is
    # A properties file: forward slashes, and the drive letter's colon escaped
    $sdk = ($env:ANDROID_HOME -replace '\\', '/') -replace ':', '\:'
    [System.IO.File]::WriteAllText($local, "sdk.dir=$sdk`n")
}

Push-Location $project
try {
    & (Join-Path $project 'gradlew.bat') @GradleArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
