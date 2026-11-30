# One-shot emulator-only underlay-loss test; never touches a physical phone.
param([string]$DeviceId = "emulator-5554")
$ErrorActionPreference = "Stop"
if ($DeviceId -notmatch '^emulator-[0-9]+$') { throw "Only emulator supported" }
$root = Split-Path $PSScriptRoot -Parent
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { throw "ADB unavailable" }
$qemu = (& $adb -s $DeviceId shell getprop ro.kernel.qemu).Trim()
if ($qemu -ne "1") { throw "Not a verified Android emulator" }
$originalWifi = (& $adb -s $DeviceId shell settings get global wifi_on).Trim()
if ($originalWifi -ne "1") { throw "Wi-Fi must already be ON; no state changed" }
$runnerLog = Join-Path $root 'build\vpn_emulator_underlay_loss.log'
$errLog = Join-Path $root 'build\vpn_emulator_underlay_loss_stderr.log'
$arguments = @(
    '-s', $DeviceId, 'shell', 'am', 'instrument', '-w', '-r',
    '-e', 'class',
    'com.thapp.gamebooster.engines.vpn.RealVpnUnderlayLossDeviceTest',
    'com.thapp.gamebooster.test/androidx.test.runner.AndroidJUnitRunner'
)
$wifiTouched = $false
$runner = $null
$markerFound = $false
try {
    & $adb -s $DeviceId logcat -c | Out-Null
    $runner = Start-Process -FilePath $adb -ArgumentList $arguments -NoNewWindow -PassThru -RedirectStandardOutput $runnerLog -RedirectStandardError $errLog
    $start = Get-Date
    while (((Get-Date) - $start).TotalSeconds -lt 35) {
        $logs = (& $adb -s $DeviceId logcat -d -s 'GbVpnTransition:I' '*:S') -join " "
        if ($logs.Contains('GB_VPN_UNDERLAY_READY')) {
            $markerFound = $true
            break
        }
        if ($runner.HasExited) { break }
        Start-Sleep -Milliseconds 650
    }
    if (-not $markerFound) {
        Write-Output "READY_MARKER_NOT_FOUND (Wi-Fi untouched)"
    } else {
        Write-Output "READY_MARKER_FOUND; disabling Wi-Fi ON VERIFIED EMULATOR only"
        $wifiTouched = $true
        & $adb -s $DeviceId shell svc wifi disable | Out-Null
        Write-Output "WIFI_DISABLED"
    }
    if ($runner -ne $null) {
        if (-not $runner.WaitForExit(65000)) {
            Write-Output "RUNNER_TIMEOUT: restoring Wi-Fi; test is unverified"
        }
    }
} finally {
    if ($wifiTouched) {
        & $adb -s $DeviceId shell svc wifi enable | Out-Null
        Write-Output "WIFI_RESTORE_REQUESTED"
    }
}
Start-Sleep -Seconds 2
$nowWifi = (& $adb -s $DeviceId shell settings get global wifi_on).Trim()
Write-Output "WIFI_BEFORE=$originalWifi WIFI_AFTER=$nowWifi"
if (Test-Path $runnerLog) {
    Get-Content $runnerLog -Tail 35
    $contents = Get-Content $runnerLog -Raw
    if (-not $markerFound -or $nowWifi -ne $originalWifi -or
        -not $contents.Contains('OK (1 test)') -or
        $contents.Contains('FAILURES!!!') -or
        $contents.Contains('INSTRUMENTATION_STATUS_CODE: -3')) {
        throw "Underlay transition NOT certified; inspect logs"
    }
} else {
    throw "Missing instrumentation log"
}
Write-Output "EMULATOR_UNDERLAY_TEST=PASS"
