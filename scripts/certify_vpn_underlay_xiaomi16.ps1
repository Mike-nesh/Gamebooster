# Authorized Xiaomi Android 16 lab: detects VPN failure when Wi-Fi disappears.
# Runs on exactly one physical phone at a time; preserves Wi-Fi and mobile data.
param(
    [Parameter(Mandatory=$true)][string]$DeviceId,
    [Parameter(Mandatory=$true)][string]$Tag
)
$ErrorActionPreference = "Stop"
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { throw "ADB executable missing" }
$model = (& $adb -s $DeviceId shell getprop ro.product.model).Trim()
$maker = (& $adb -s $DeviceId shell getprop ro.product.manufacturer).Trim()
$api = (& $adb -s $DeviceId shell getprop ro.build.version.sdk).Trim()
$qemu = (& $adb -s $DeviceId shell getprop ro.kernel.qemu).Trim()
if ($maker -ine "Xiaomi" -or $model -notin @("2207117BPG","23122PCD1G") -or
    $api -ne "36" -or $qemu -eq "1") {
    throw "Only the two authorized physical Xiaomi API36 lab models are allowed"
}
$initialWifi = (& $adb -s $DeviceId shell settings get global wifi_on).Trim()
$initialMobile = (& $adb -s $DeviceId shell settings get global mobile_data).Trim()
if ($initialWifi -ne "1") { throw "Initial Wi-Fi must be enabled: unchanged" }
$root = Split-Path $PSScriptRoot -Parent
$out = Join-Path $root ("build\vpn_"+$Tag+"_underlay_transition.log")
$err = Join-Path $root ("build\vpn_"+$Tag+"_underlay_transition_stderr.log")
$exeArgs = @('-s',$DeviceId,'shell','am','instrument','-w','-r',
    '-e','class','com.thapp.gamebooster.engines.vpn.RealVpnUnderlayLossDeviceTest',
    'com.thapp.gamebooster.test/androidx.test.runner.AndroidJUnitRunner')
$touched = $false
$marker = $false
$testEnded = $false
$proc = $null
try {
    & $adb -s $DeviceId logcat -c | Out-Null
    $proc = Start-Process -FilePath $adb -ArgumentList $exeArgs -PassThru -NoNewWindow -RedirectStandardOutput $out -RedirectStandardError $err
    $start = Get-Date
    while (((Get-Date) - $start).TotalSeconds -lt 25) {
        $lines = (& $adb -s $DeviceId logcat -d -s 'GbVpnTransition:I' '*:S') -join " "
        if ($lines.Contains('GB_VPN_UNDERLAY_READY')) { $marker = $true; break }
        if ($proc.HasExited) { break }
        Start-Sleep -Milliseconds 500
    }
    if (-not $marker) { throw "No VPN underlay READY marker: Wi-Fi not modified" }
    Write-Output "VPN_READY=true originalWifi=$initialWifi originalMobile=$initialMobile"
    $touched = $true
    & $adb -s $DeviceId shell svc wifi disable | Out-Null
    Write-Output "WIFI_DISABLE_REQUESTED=true"
    if (-not $proc.WaitForExit(55000)) { throw "VPN underlay test timed out" }
    $testEnded = $true
} finally {
    if ($touched) {
        & $adb -s $DeviceId shell svc wifi enable | Out-Null
        Write-Output "WIFI_RESTORE_REQUESTED=true"
    }
}
$wifiEnd = ""
for ($i=0; $i -lt 15; $i++) {
    $wifiEnd = (& $adb -s $DeviceId shell settings get global wifi_on).Trim()
    if ($wifiEnd -eq $initialWifi) { break }
    Start-Sleep -Milliseconds 750
}
$mobileEnd = (& $adb -s $DeviceId shell settings get global mobile_data).Trim()
Write-Output "WIFI_INITIAL=$initialWifi WIFI_FINAL=$wifiEnd MOBILE_INITIAL=$initialMobile MOBILE_FINAL=$mobileEnd"
Get-Content $out -Tail 30
$text = Get-Content $out -Raw
if (-not $testEnded -or -not $marker -or $wifiEnd -ne $initialWifi -or
    $mobileEnd -ne $initialMobile -or -not $text.Contains('OK (1 test)') -or
    $text.Contains('FAILURES!!!') -or $text.Contains('INSTRUMENTATION_STATUS_CODE: -3')) {
    throw "Physical underlay test NOT CERTIFIED; review test and restoration logs"
}
Write-Output "XIAOMI16_UNDERLAY_TRANSITION=PASS"
