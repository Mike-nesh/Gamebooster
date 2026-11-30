# Gamebooster: opt-in Android smoke-test runner, no root or VPN auto-activation.
# Example:
# powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\ValidarGameboosterEnTelefono.ps1 -Serial SERIAL -Instalar -Instrumentacion
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Serial,
    [switch]$Instalar,
    [switch]$Instrumentacion
)
$ErrorActionPreference = 'Stop'
$root = (Split-Path -Parent $PSScriptRoot)
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (!(Test-Path -LiteralPath $adb)) {
    throw 'No existe adb.exe en el SDK local. Configura Android Studio SDK Platform Tools.'
}
if ($Serial -notmatch '^[a-zA-Z0-9._:-]{4,128}$') {
    throw 'El serial ADB no tiene un formato válido.'
}
$serialArg = @('-s', $Serial)
$found = (& $adb devices -l | Where-Object {
    $_ -match ('^' + [regex]::Escape($Serial) + '\s+device(?:\s|$)')
})
if (!$found) {
    throw 'El teléfono no aparece autorizado en adb devices. Conecta USB y acepta la depuración.'
}
Write-Output 'GAMEBOOSTER_VALIDACION_ANDROID'
Write-Output ('SDK_API=' + (& $adb @serialArg shell getprop ro.build.version.sdk).Trim())
Write-Output ('MODELO=' + (& $adb @serialArg shell getprop ro.product.model).Trim())
Write-Output 'No se solicita PIN ni se cambian ajustes root/kernel.'
$apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
if ($Instalar) {
    if (!(Test-Path -LiteralPath $apk)) {
        throw 'No existe APK debug. Ejecuta antes gradlew.bat :app:assembleDebug.'
    }
    $result = & $adb @serialArg install -r $apk 2>&1
    $result | ForEach-Object { Write-Output $_ }
    if ($LASTEXITCODE -ne 0 -or (($result -join ' ') -notmatch 'Success')) {
        throw 'La actualización no terminó. NO se desinstalará la aplicación ni se borrarán datos.'
    }
    Write-Output 'APK_INSTALADO=SI'
}
$package = 'com.thapp.gamebooster'
$installed = & $adb @serialArg shell pm path $package
Write-Output ('APP_INSTALADA=' + [bool](@($installed | Where-Object {$_ -match '^package:'}).Count))
if ($Instrumentacion) {
    $testApk = Join-Path $root 'app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk'
    if (!(Test-Path -LiteralPath $testApk)) {
        throw 'No existe APK de pruebas. Ejecuta gradlew.bat :app:assembleDebugAndroidTest y repite.'
    }
    $installTest = & $adb @serialArg install -r $testApk 2>&1
    $installTest | ForEach-Object { Write-Output $_ }
    if ($LASTEXITCODE -ne 0 -or (($installTest -join ' ') -notmatch 'Success')) {
        throw 'No se pudo instalar el APK de instrumentación.'
    }
    # These tests do not start the VPN, root, network shaping or kernel tuning.
    $classes = @(
        'com.thapp.gamebooster.ExampleInstrumentedSmokeTest',
        'com.thapp.gamebooster.ExampleInstrumentedTest',
        'com.thapp.gamebooster.di.ArchitectureBindingsTest',
        'com.thapp.gamebooster.engines.session.TypedServiceReadTest',
        'com.thapp.gamebooster.ui.tools.SimpleComposeSmokeTest',
        'com.thapp.gamebooster.MainActivityEspressoTest',
        'com.thapp.gamebooster.engines.vpn.VpnServiceBoundaryInstrumentedTest'
    ) -join ','
    $runner = 'com.thapp.gamebooster.test/androidx.test.runner.AndroidJUnitRunner'
    $lines = & $adb @serialArg shell am instrument -w -r -e class $classes $runner 2>&1
    $lines | Where-Object {
        $_ -match '^(INSTRUMENTATION_STATUS: (test|class|stack)=|OK \(|FAILURES|Time:|INSTRUMENTATION_CODE:)'
    } | ForEach-Object { Write-Output $_ }
    $report = $lines -join [Environment]::NewLine
    # adb shell may exit 0 even when AndroidJUnitRunner reports failures.
    if ($report -match 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_STATUS_CODE: -2' -or
        $report -notmatch 'OK \([0-9]+ tests?\)') {
        throw 'Fallaron las pruebas Android. Consulta el resultado antes de usar la VPN.'
    }
    Write-Output 'PRUEBAS_INSTRUMENTADAS=OK'
}
Write-Output 'VPN_TRAFICO_REAL=NO_PROBADO_POR_ESTE_SCRIPT'
Write-Output 'Para BLOCK abre Gamebooster > Escudo > Prueba BLOCK (solo debug); elige una app prescindible, confirma y autoriza la VPN desde Android.'
Write-Output 'El proxy TCP/UDP/THROTTLE avanzado no se habilita ni se certifica mediante este script.'
