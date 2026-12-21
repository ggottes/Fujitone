# Rebuilds the committed Go core AAR (app/libs/fujitone-core.aar).
#
# Requirements:
#   - Go toolchain on PATH (or in -GoBin)
#   - gomobile + gobind installed from the pinned golang.org/x/mobile commit
#   - Android SDK with NDK r28+ (16 KB page alignment; the NDK picks its own
#     linker, so the default 4 KB-page toolchain must not be used)
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools\build-core.ps1
param(
    [string]$GoBin = "$env:USERPROFILE\go\bin",
    [string]$AndroidHome = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }),
    [string]$NdkVersion = "28.2.13676358",
    [string]$Target = "android/arm64"
)

$ErrorActionPreference = "Stop"
$repo = Split-Path -Parent $PSScriptRoot

$env:ANDROID_HOME = $AndroidHome
$env:ANDROID_NDK_HOME = Join-Path $AndroidHome "ndk\$NdkVersion"
if (-not (Test-Path (Join-Path $env:ANDROID_NDK_HOME "toolchains"))) {
    throw "Android NDK not found at $env:ANDROID_NDK_HOME (NDK r28 or newer is required for 16 KB pages)."
}
if (Test-Path $GoBin) {
    $env:Path = "$GoBin;$env:Path"
}
foreach ($tool in @("go", "gomobile", "gobind")) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
        throw "$tool was not found on PATH (or in $GoBin)."
    }
}

$out = Join-Path $repo "app\libs\fujitone-core.aar"
Push-Location (Join-Path $repo "core")
try {
    gomobile bind `
        "-target=$Target" `
        "-androidapi" "26" `
        "-javapkg" "app.fujitone.core" `
        "-ldflags=-extldflags=-Wl,-z,max-page-size=16384" `
        "-o" $out `
        "./fujitone"
    if ($LASTEXITCODE -ne 0) {
        throw "gomobile bind failed with exit code $LASTEXITCODE"
    }
    Write-Host "Built $out ($((Get-Item $out).Length) bytes)"
} finally {
    Pop-Location
}
