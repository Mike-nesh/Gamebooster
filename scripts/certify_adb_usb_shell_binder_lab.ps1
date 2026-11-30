# Read-only USB-hosted shell Binder laboratory test.
# Uses the standard Android shell UID 2000 and Gamebooster's ephemeral handoff.
# NOT a test of in-app wireless pairing or unapproved ADB elevation.
param(
    [Parameter(Mandatory=$true)][string]$DeviceId,
    [Parameter(Mandatory=$true)][string]$Tag
)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { throw "ADB executable missing" }
if ($Tag -notmatch '^[A-Za-z0-9_]{3,30}$') { throw "Invalid lab tag" }
$maker = (& $adb -s $DeviceId shell getprop ro.product.manufacturer).Trim()
$model = (& $adb -s $DeviceId shell getprop ro.product.model).Trim()
$api = (& $adb -s $DeviceId shell getprop ro.build.version.sdk).Trim()
$qemu = (& $adb -s $DeviceId shell getprop ro.kernel.qemu).Trim()
if (-not (
    ($maker -ieq "Xiaomi" -and $model -in @("2207117BPG", "23122PCD1G") -and $api -eq "36") -or
    ($DeviceId -match '^emulator-[0-9]+$' -and $qemu -eq "1")
)) { throw "Not one of the explicitly authorized Xiaomi or lab emulators" }
$shellUid = (& $adb -s $DeviceId shell id -u).Trim()
if ($shellUid -ne "2000") { throw "Android shell identity was not UID 2000" }
$before = (& $adb -s $DeviceId shell ps -A -o PID,ARGS 2>&1) -join "\n"
if ($before.Contains("com.thapp.gamebooster.privileged.shell.AdbShellServer")) {
    throw "Pre-existing Gamebooster shell process detected: leave it untouched"
}
$log = Join-Path $root ("build\qa_"+$Tag+"_usb_shell_binder.log")
$err = Join-Path $root ("build\qa_"+$Tag+"_usb_shell_binder_stderr.log")
$remoteLog = "/data/local/tmp/gb_shell_usb_lab_"+$Tag+".log"
$runnerArgs = @('-s',$DeviceId,'shell','am','instrument','-w','-r',
    '-e','class','com.thapp.gamebooster.AdbShellBinderDeviceTest',
    'com.thapp.gamebooster.test/androidx.test.runner.AndroidJUnitRunner')
$runner = $null
$token = $null
try {
    $runner = Start-Process -FilePath $adb -ArgumentList $runnerArgs -PassThru -NoNewWindow -RedirectStandardOutput $log -RedirectStandardError $err
    $lineData = @()
    $start = Get-Date
    while (((Get-Date) - $start).TotalSeconds -lt 20) {
        $output = & $adb -s $DeviceId shell run-as com.thapp.gamebooster cat cache/gb_shell_test_challenge 2>$null
        $lineData = @($output | Where-Object { $_ -ne $null -and "$_".Trim() -ne "" })
        if ($lineData.Count -eq 4) { break }
        if ($runner.HasExited) { break }
        Start-Sleep -Milliseconds 350
    }
    if ($lineData.Count -ne 4) { throw "No private ephemeral challenge from the test app" }
    $uid = $lineData[0].Trim()
    $generation = $lineData[1].Trim()
    $token = $lineData[2].Trim()
    $apk = $lineData[3].Trim()
    if ($uid -notmatch '^\d{5,6}$' -or [int]$uid -lt 10000 -or [int]$uid -gt 199999 -or
        $generation -notmatch '^[1-9][0-9]*$' -or
        $token -notmatch '^[A-Za-z0-9_-]{32,96}$' -or
        $apk -notmatch '^/data/app/[A-Za-z0-9_./=+~@-]+/base\.apk$') {
        throw "Ephemeral handoff challenge failed strict validation"
    }
    Write-Output "VALIDATED_CHALLENGE=true uid=$uid generation=$generation"
    $launch = "CLASSPATH='$apk' /system/bin/app_process /system/bin com.thapp.gamebooster.privileged.shell.AdbShellServer $uid $generation $token </dev/null >$remoteLog 2>&1 &"
    & $adb -s $DeviceId shell $launch | Out-Null
    Write-Output "HOST_STARTED_SHELL_APP_PROCESS=$($LASTEXITCODE -eq 0)"
    if (-not $runner.WaitForExit(55000)) { throw "ADB Binder test timeout" }
    $result = Get-Content $log -Raw
    Write-Output "INSTRUMENTATION_PASS=$($result.Contains('OK (1 test)') -and -not $result.Contains('FAILURES!!!'))"
    Write-Output "=== DEVICE SHELL STAGE (no token) ==="
    & $adb -s $DeviceId shell cat $remoteLog 2>$null | Select-Object -Last 16
    if (-not $result.Contains('OK (1 test)') -or $result.Contains('FAILURES!!!') -or
        $result.Contains('INSTRUMENTATION_STATUS_CODE: -3')) {
        Get-Content $log -Tail 35
        throw "UID 2000 Binder handoff NOT certified"
    }
    Write-Output "USB_SHELL_BINDER_UID2000=PASS"
} finally {
    if ($runner -and -not $runner.HasExited) {
        $runner.WaitForExit(50000) | Out-Null
    }
    # Only remove test-specific shell logs. The Java test owns its challenge.
    & $adb -s $DeviceId shell rm -f $remoteLog | Out-Null
    $lines = @(& $adb -s $DeviceId shell ps -A -o PID,ARGS 2>$null)
    if ($token) {
        foreach($line in $lines) {
            if ($line.Contains("app_process") -and
                $line.Contains("com.thapp.gamebooster.privileged.shell.AdbShellServer") -and
                $line.Contains($token) -and
                $line -match '^\s*(\d+)\s+') {
                $pidToStop = $Matches[1]
                & $adb -s $DeviceId shell kill $pidToStop | Out-Null
                Write-Output "STOPPED_OWN_TEST_SHELL_PROCESS=true"
            }
        }
    }
}
