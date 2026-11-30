# Opt-in emulator-only mobile-underlay VPN acceptance test.
# Verifies TCP/UDP DNS/HTTPS on simulated cellular after Wi-Fi is disabled.
# Wi-Fi is restored in finally even if the instrumented test fails.
param([string]$DeviceId = "emulator-5554")
$ErrorActionPreference = "Stop"
if ($DeviceId -notmatch '^emulator-[0-9]+$') { throw "Only emulator IDs are allowed" }
$root = Split-Path $PSScriptRoot -Parent
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if ((& $adb -s $DeviceId shell getprop ro.kernel.qemu).Trim() -ne "1") {
    throw "Refusing a non-emulator device"
}
$wifiBefore = (& $adb -s $DeviceId shell settings get global wifi_on).Trim()
if ($wifiBefore -ne "1") { throw "Wi-Fi must be ON before test" }
$log = Join-Path $root 'build\vpn_emulator_cellular_native_allow.log'
$testCompleted = $false
try {
    & $adb -s $DeviceId shell svc wifi disable | Out-Null
    Start-Sleep -Seconds 3
    $cellularOnly = (& $adb -s $DeviceId shell settings get global wifi_on).Trim()
    if ($cellularOnly -ne "0") { throw "Wi-Fi did not switch OFF" }
    Write-Output "SIMULATED_CELLULAR_WITH_WIFI_OFF=1"
    & $adb -s $DeviceId logcat -c | Out-Null
    $result = & $adb -s $DeviceId shell am instrument -w -r -e gbTcpHost 1.1.1.1 -e class com.thapp.gamebooster.engines.vpn.RealVpnNativeAllowDeviceTest com.thapp.gamebooster.test/androidx.test.runner.AndroidJUnitRunner
    $result | Set-Content -Path $log -Encoding UTF8
    $text = $result -join "\n"
    $testCompleted = $text.Contains('OK (1 test)') -and
        -not $text.Contains('FAILURES!!!') -and
        -not $text.Contains('INSTRUMENTATION_STATUS_CODE: -3')
    $probe = (& $adb -s $DeviceId logcat -d -s 'GbVpnProbe:I' '*:S') -join "\n"
    $probe | Add-Content -Path $log -Encoding UTF8
    if (-not $testCompleted -or -not $probe.Contains('VPN_NETWORK=true') -or
        -not $probe.Contains('UDP_DNS53=PASS') -or
        -not $probe.Contains('TCP80=PASS') -or
        -not $probe.Contains('HTTPS443=PASS')) {
        throw "Simulated cellular VPN acceptance failed; see log"
    }
    Write-Output "SIMULATED_CELLULAR_TCP_UDP_DNS_HTTPS=PASS"
} finally {
    & $adb -s $DeviceId shell svc wifi enable | Out-Null
    Start-Sleep -Seconds 2
    $wifiAfter = (& $adb -s $DeviceId shell settings get global wifi_on).Trim()
    Write-Output "WIFI_BEFORE=$wifiBefore WIFI_AFTER=$wifiAfter"
    if ($wifiAfter -ne $wifiBefore) {
        Write-Output "WARNING: Wi-Fi restoration not yet confirmed; retry manually"
    }
}
if (-not $testCompleted) { throw "No successful lab result" }
Write-Output "EMULATOR_CELLULAR_TEST=PASS"
