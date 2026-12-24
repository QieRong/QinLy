<#
.SYNOPSIS
    青律（Qinly）Windows 一键纯 ASCII 目录构建与真机安装脚本。
.DESCRIPTION
    Windows 源码路径包含中文时，AGP/AAPT2 可能异常；本脚本自动通过 robocopy 镜像同步 app/ 到纯 ASCII 临时目录，
    再调用 Gradle Wrapper（或指定 Gradle）执行测试、Lint、Debug/Release 打包与 ADB 覆盖安装。
.EXAMPLE
    .\scripts\build.ps1 -Task test
    .\scripts\build.ps1 -Task all
    .\scripts\build.ps1 -Task install -Serial <device_serial>
#>
[CmdletBinding()]
param(
    [ValidateSet('test', 'lint', 'debug', 'release', 'install', 'all')]
    [string]$Task = 'debug',
    [string]$JavaHome = $(if ($env:JAVA_HOME) { $env:JAVA_HOME } else { '' }),
    [string]$AndroidHome = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { '' }),
    [string]$GradleBin = '',
    [string]$BuildDir = (Join-Path $env:TEMP 'qinly-ascii-build'),
    [string]$Serial = '',
    [int]$AdbPort = 5037
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$appSrc = Join-Path $repoRoot 'app'

if (-not (Test-Path $appSrc)) {
    throw "未找到 app/ 工程目录：$appSrc"
}

Write-Host "==> 检查 Kotlin 源码行数上限（<= 800 行）..."
$overLimit = Get-ChildItem -Recurse (Join-Path $appSrc 'app\src') -Filter '*.kt' |
    ForEach-Object { [pscustomobject]@{ File = $_.Name; Lines = (Get-Content $_.FullName).Count } } |
    Where-Object { $_.Lines -gt 800 }
if ($overLimit) {
    $overLimit | Format-Table -AutoSize
    throw '存在超过 800 行的 Kotlin 文件，请先拆分后再构建。'
}

Write-Host "==> 同步源码到纯 ASCII 构建目录：$BuildDir"
New-Item -ItemType Directory -Force -Path $BuildDir | Out-Null
robocopy $appSrc $BuildDir /MIR /XD build .gradle .idea /XF *.iml | Out-Null
if ($LASTEXITCODE -ge 8) {
    throw "robocopy 同步失败，退出码：$LASTEXITCODE"
}

if (-not [string]::IsNullOrWhiteSpace($JavaHome)) { $env:JAVA_HOME = $JavaHome }
if (-not [string]::IsNullOrWhiteSpace($AndroidHome)) {
    $env:ANDROID_HOME = $AndroidHome
    $env:ANDROID_SDK_ROOT = $AndroidHome
}

$wrapperBat = Join-Path $BuildDir 'gradlew.bat'
if (-not [string]::IsNullOrWhiteSpace($GradleBin) -and (Test-Path $GradleBin)) {
    $gradleExe = $GradleBin
} elseif (Test-Path $wrapperBat) {
    $gradleExe = $wrapperBat
} else {
    $gradleExe = 'gradle'
}

$gradleTasks = switch ($Task) {
    'test'    { @(':app:testDebugUnitTest') }
    'lint'    { @(':app:lintDebug') }
    'debug'   { @(':app:testDebugUnitTest', ':app:assembleDebug') }
    'release' { @(':app:testDebugUnitTest', ':app:assembleRelease') }
    'install' { @(':app:testDebugUnitTest', ':app:assembleDebug') }
    'all'     { @(':app:testDebugUnitTest', ':app:lintDebug', ':app:assembleDebug', ':app:assembleRelease') }
}

Write-Host "==> 执行 Gradle 任务：$($gradleTasks -join ' ')"
& $gradleExe -p $BuildDir @gradleTasks --console=plain
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

$debugApk = Join-Path $BuildDir 'app\build\outputs\apk\debug\app-debug.apk'
$releaseApk = Join-Path $BuildDir 'app\build\outputs\apk\release\app-release-unsigned.apk'
$signedReleaseApk = Join-Path $BuildDir 'app\build\outputs\apk\release\app-release.apk'

if (Test-Path $debugApk) {
    $h = (Get-FileHash $debugApk -Algorithm SHA256).Hash
    Write-Host "Debug APK: $((Get-Item $debugApk).Length) B | SHA-256: $h"
}
$targetRelease = if (Test-Path $signedReleaseApk) { $signedReleaseApk } elseif (Test-Path $releaseApk) { $releaseApk } else { $null }
if ($targetRelease) {
    $size = (Get-Item $targetRelease).Length
    $h = (Get-FileHash $targetRelease -Algorithm SHA256).Hash
    Write-Host "Release APK: $size B ($([math]::Round($size / 1MB, 2)) MB) | SHA-256: $h"
    $zipalign = Get-ChildItem (Join-Path $AndroidHome 'build-tools') -Recurse -Filter 'zipalign.exe' -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending | Select-Object -First 1
    if ($zipalign) {
        & $zipalign.FullName -c -P 16 4 $targetRelease
        if ($LASTEXITCODE -ne 0) { throw 'Release APK 16 KB 页对齐检查失败！' }
        Write-Host '16 KB 页对齐检查：PASS'
    }
}

if ($Task -eq 'install') {
    $adb = Join-Path $AndroidHome 'platform-tools\adb.exe'
    $adbArgs = @('-P', "$AdbPort")
    if (-not [string]::IsNullOrWhiteSpace($Serial)) { $adbArgs += @('-s', $Serial) }
    Write-Host "==> 保留数据覆盖安装 Debug APK..."
    & $adb @adbArgs install -r -t --user 0 $debugApk
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
