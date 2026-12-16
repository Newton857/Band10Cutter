param(
    [switch]$TestOnly
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$toolchain = Join-Path $root '.android-toolchain'

if (-not (Test-Path $toolchain)) {
    $dotGit = Join-Path $root '.git'
    if (Test-Path $dotGit -PathType Leaf) {
        $gitFileLine = Get-Content $dotGit -TotalCount 1
        if ($gitFileLine -match '^gitdir:\s*(.+)$') {
            $gitDir = $matches[1].Trim()
            if (-not [System.IO.Path]::IsPathRooted($gitDir)) {
                $gitDir = [System.IO.Path]::GetFullPath((Join-Path $root $gitDir))
            }
            $probe = $gitDir
            for ($i = 0; $i -lt 4 -and $probe; $i++) {
                $candidate = Join-Path $probe '.android-toolchain'
                if (Test-Path $candidate) {
                    $toolchain = $candidate
                    break
                }
                $probe = Split-Path $probe -Parent
            }
        }
    }
}

$javaHome = Join-Path $toolchain 'jdk17'
$sdkDir = Join-Path $toolchain 'sdk'
$gradleHome = Join-Path $toolchain 'gradle-home'
$gradleBat = Join-Path $toolchain 'gradle\gradle-8.9\bin\gradle.bat'

if (-not (Test-Path (Join-Path $javaHome 'bin\java.exe'))) {
    throw "Missing portable JDK 17 at $javaHome"
}
if (-not (Test-Path (Join-Path $sdkDir 'platforms\android-35\android.jar'))) {
    throw "Missing Android SDK 35 at $sdkDir"
}
if (-not (Test-Path $gradleBat)) {
    throw "Missing Gradle 8.9 at $gradleBat"
}

$env:JAVA_HOME = $javaHome
$env:ANDROID_HOME = $sdkDir
$env:ANDROID_SDK_ROOT = $sdkDir
$env:GRADLE_USER_HOME = $gradleHome
$env:PATH = "$(Join-Path $javaHome 'bin');$(Join-Path $sdkDir 'platform-tools');$env:PATH"

Push-Location $root
try {
    if ($TestOnly) {
        & $gradleBat :app:testDebugUnitTest --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Unit tests failed with exit code $LASTEXITCODE" }
    } else {
        & $gradleBat :app:testDebugUnitTest :app:assembleDebug --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Build failed with exit code $LASTEXITCODE" }

        $apkSrc = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
        $distDir = Join-Path $root 'dist'
        New-Item -ItemType Directory -Force -Path $distDir | Out-Null
        $apkDst = Join-Path $distDir 'Band10Cutter-v0.1.1-demo.apk'
        Copy-Item $apkSrc $apkDst -Force

        $sizeMb = [math]::Round((Get-Item $apkDst).Length / 1MB, 2)
        Write-Output "BUILD_SUCCESS=$apkDst ($sizeMb MB)"
    }
} finally {
    Pop-Location
}
