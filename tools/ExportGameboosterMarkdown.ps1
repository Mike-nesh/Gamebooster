[CmdletBinding()]
param(
    [string]$Raiz = (Split-Path -Parent $PSScriptRoot),
    [string]$Salida = (Join-Path (Split-Path -Parent $PSScriptRoot) 'docs\export')
)
$ErrorActionPreference='Stop'
$raiz=(Resolve-Path -LiteralPath $Raiz).Path.TrimEnd('\')
New-Item -ItemType Directory -Force -Path $Salida|Out-Null
$destino=(Resolve-Path -LiteralPath $Salida).Path
$utf8=New-Object System.Text.UTF8Encoding($false)
$ext=@('.kt','.java','.cpp','.cc','.c','.h','.hpp','.aidl','.xml','.svg',
 '.kts','.gradle','.toml','.pro','.cmake','.sh','.bat','.cmd','.ps1',
 '.mjs','.js','.ts','.tsx','.json','.html','.css','.sql','.yml','.yaml',
 '.proto','.properties','.txt','.md','.gitignore')
$rootFiles=@('build.gradle.kts','settings.gradle.kts','gradle.properties',
 'gradlew','gradlew.bat','REWARDS_CONFIG.example.properties','PROYECTO_Y_ESTRUCTURA.md','.gitignore')
$excludeDirs='(?i)(^|/)(?:build|\.gradle|\.idea|\.kotlin|\.git|\.cxx|node_modules|generated|dist|coverage|out|secrets|\.wrangler|test-results|reports)(/|$)'
$excludeFile='(?i)(?:^local\.properties$|^\.env(?:\..*)?$|^google-services\.json$|(?:\.jks|\.keystore|\.p12|\.pfx|\.pem|\.key|\.der)$|^service-account.*\.json$|^.*credential.*\.json$|^.*secret.*\.json$)'
$secretContent='(?i)-----BEGIN (?:RSA |EC |OPENSSH |ENCRYPTED )?PRIVATE KEY-----|AIza[0-9A-Za-z_-]{35}|gh[pousr]_[A-Za-z0-9_]{25,}|sk-(?:live|test)-[A-Za-z0-9_-]{16,}|AKIA[0-9A-Z]{16}'
$sources=New-Object System.Collections.Generic.List[object]
$assets=New-Object System.Collections.Generic.List[object]
foreach($module in @('app','core','privileged','native','cloudflare','gradle','tools')){
    $dir=Join-Path $raiz $module
    if(-not(Test-Path -LiteralPath $dir -PathType Container)){continue}
    foreach($file in Get-ChildItem -LiteralPath $dir -Recurse -File -ErrorAction SilentlyContinue){
        $rel=$file.FullName.Substring($raiz.Length+1).Replace('\','/')
        if($rel -match $excludeDirs -or $file.Name -match $excludeFile){continue}
        if(($ext -contains $file.Extension.ToLowerInvariant()) -or
           $file.Name -in @('CMakeLists.txt','gradlew','Dockerfile')){
            $sources.Add([pscustomobject]@{Ruta=$rel;Fichero=$file})
        } elseif($file.Extension -match '(?i)^\.(png|webp|jpg|jpeg|gif|ico|ttf|otf|bin|jar)$'){
            $assets.Add([pscustomobject]@{Ruta=$rel;Fichero=$file})
        }
    }
}
foreach($name in $rootFiles){
    $p=Join-Path $raiz $name
    if(Test-Path -LiteralPath $p -PathType Leaf){
        $sources.Add([pscustomobject]@{Ruta=$name;Fichero=(Get-Item -LiteralPath $p)})
    }
}
$sources=@($sources|Sort-Object Ruta -Unique)
$assets=@($assets|Sort-Object Ruta -Unique)
$interfaz=@($sources|Where-Object{
    $r=$_.Ruta
    $r -match '^app/src/main/res/' -or
    $r -match '^app/src/main/AndroidManifest\.xml$' -or
    $r -match '^app/src/(debug|main)/java/com/thapp/gamebooster/(ui|presentation|screens|widgets|compat|app|domain|features|shared|entities|session|ads|privileged|core)/' -or
    $r -match '^app/src/(debug|main)/java/com/thapp/gamebooster/engines/(vpn|whitelist|session)/' -or
    $r -match '^app/src/(debug|main)/java/com/thapp/gamebooster/infrastructure/' -or
    $r -match '^cloudflare/' -or
    $r -match '^native/' -or
    $r -match '^app/src/main/java/com/thapp/gamebooster/(MainActivity|GameBoosterApp)\.kt$' -or
    $r -match '^app/build\.gradle\.kts$' -or
    $r -match '^core/src/main/' -or
    $r -match '^privileged/src/main/' -or
    $r -match '^(core|privileged)/build\.gradle\.kts$' -or
    $r -match '^(build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|gradle/libs\.versions\.toml)$'
}|Sort-Object Ruta -Unique)

function Language([string]$rel) {
    switch([IO.Path]::GetExtension($rel).ToLowerInvariant()){
        '.kt' {'kotlin';break} '.kts' {'kotlin';break} '.java' {'java';break}
        '.cpp' {'cpp';break} '.cc' {'cpp';break} '.c' {'c';break}
        '.h' {'cpp';break} '.hpp' {'cpp';break} '.xml' {'xml';break}
        '.svg' {'xml';break} '.json' {'json';break} '.toml' {'toml';break}
        '.ps1' {'powershell';break} '.sh' {'bash';break}
        '.bat' {'bat';break} '.cmd' {'bat';break}
        '.mjs' {'javascript';break} '.js' {'javascript';break}
        '.ts' {'typescript';break} '.tsx' {'typescript';break}
        '.sql' {'sql';break} '.yml' {'yaml';break}
        '.yaml' {'yaml';break} '.html' {'html';break}
        '.css' {'css';break} '.md' {'markdown';break}
        default {'text'}
    }
}

function Export-Markdown([object[]]$files,[string]$path,[bool]$soloInterfaz) {
    $writer=New-Object System.IO.StreamWriter($path,$false,$utf8)
    try {
        if($soloInterfaz){
            $writer.WriteLine('# Gamebooster — Interfaz y conectores por separado')
            $writer.WriteLine('')
            $writer.WriteLine('Este archivo incluye el código real de interfaz Compose, navegación, estados, ViewModels, recursos, Hilt, compatibilidad Android, VPN, VIP, sesiones y conectores asociados. Las rutas sirven para extraerlo a otro proyecto.')
            $writer.WriteLine('')
            $writer.WriteLine('## Cómo reutilizarlo')
            $writer.WriteLine('')
            $writer.WriteLine('1. **Entradas:** `MainActivity.kt`, `GameBoosterApp.kt`, `AndroidManifest.xml`.')
            $writer.WriteLine('2. **Interfaz:** `app/src/main/java/com/thapp/gamebooster/ui/` (incluye `ui/boost/GameBoosterControlCenter.kt` y `ui/vpn/VpnHybridPanels.kt`), componentes, diseño y navegación.')
            $writer.WriteLine('3. **Conectores y estados:** `compat/`, `session/`, `ads/`, `engines/vpn/`, `privileged/`, `core/src/main/`, adaptadores Hilt y `gradle/libs.versions.toml`.')
            $writer.WriteLine('3a. **VIP servidor:** `ads/backend/RewardHttpClient.kt` y `cloudflare/src/index.mjs` + migraciones D1. El Worker necesita despliegue propio, App Signing SHA-256, AdMob y secretos vía Wrangler; los valores del ejemplo no sirven como credenciales reales.')
            $writer.WriteLine('3b. **ADB y Root:** `ui/adb/`, `infrastructure/adb_wireless/`, `privileged/` y `native/` (daemon C++20). Requieren el consentimiento del teléfono y compilación de ABI adecuada; no copiar claves ADB de otro teléfono.')
            $writer.WriteLine('3c. **Cortafuegos:** `engines/vpn/NetBlockerVpnService.kt`, `infrastructure/system_apis/LoopbackVpnFirewallService.kt`, `core/net/`. Android exige una única VPN activa y consentimiento explícito.')
            $writer.WriteLine('4. **Recursos:** `app/src/main/res/`. Los PNG/WebP y otros archivos binarios se enumeran al final y deben copiarse del proyecto original.')
            $writer.WriteLine('5. **Restaurar fuentes:** `powershell -NoProfile -File .\tools\RestaurarDesdeMarkdown.ps1 -Markdown .\docs\export\GAMEBOOSTER_INTERFAZ_Y_CONECTORES.md -Destino C:\MiInterfazSeparada`. Utiliza una carpeta nueva, no sobrescribas otro proyecto.')
            $writer.WriteLine('6. Ajusta `namespace`, `applicationId`, Hilt, permisos Android, servicios foreground y certificados **antes de compilar**; este Markdown no es por sí mismo un proyecto independiente listo para ejecutar.')
            $writer.WriteLine('')
            $writer.WriteLine('### Estado técnico de las conexiones')
            $writer.WriteLine('')
            $writer.WriteLine('- El cortafuegos `BLOCK` es la única VPN con backend productivo; `BYPASS`/`ALLOW` van directos y `THROTTLE`/DNS avanzado siguen siendo prototipos que **no se deben habilitar sin validar flujos reales**.')
            $writer.WriteLine('- VIP exige verificación de servidor; no se incluyen credenciales, fichas de acceso ni claves privadas.')
            $writer.WriteLine('- La autorización ADB/root no se hereda al copiar el código: cada dispositivo debe confirmar sus permisos.')
        } else {
            $writer.WriteLine('# Gamebooster — Código del proyecto, instantánea integral')
            $writer.WriteLine('')
            $writer.WriteLine('Contiene los **archivos fuente de texto actuales** (Kotlin, Java, C++/C, XML, Gradle, Cloudflare, scripts y configuración) con sus rutas exactas. Para regenerar: `powershell -NoProfile -File .\tools\ExportGameboosterMarkdown.ps1`.')
            $writer.WriteLine('')
            $writer.WriteLine('No incluye documentación histórica duplicada de `docs/`, dependencias externas, directorios generados `build/`, cachés de IDE, binarios, datos de teléfono ni secretos/`local.properties`.')
            $writer.WriteLine('')
            $writer.WriteLine('**El código fuente completo no significa que los relés experimentales estén certificados para producción.** La aplicación debug se instaló y probó, pero el proxy TCP/UDP/THROTTLE/DNS avanzado sigue desactivado.')
            $writer.WriteLine('')
            $writer.WriteLine('Para reconstruir los archivos de texto en una carpeta vacía: `powershell -NoProfile -File .\tools\RestaurarDesdeMarkdown.ps1 -Markdown .\docs\export\GAMEBOOSTER_CODIGO_COMPLETO.md -Destino C:\CopiaGamebooster`.')
        }
        $writer.WriteLine('')
        $writer.WriteLine('## Índice de archivos')
        $writer.WriteLine('')
        $writer.WriteLine('Fecha: '+(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')+'; número de archivos de texto: **'+$files.Count+'**.')
        $writer.WriteLine('')
        $grupo=''
        foreach($f in $files){
            $nuevo=$f.Ruta.Split('/')[0]
            if($nuevo -ne $grupo){$writer.WriteLine('');$writer.WriteLine('### '+$nuevo);$grupo=$nuevo}
            $writer.WriteLine('- `'+$f.Ruta+'`')
        }
        $writer.WriteLine('')
        $writer.WriteLine('---')
        $writer.WriteLine('')
        $writer.WriteLine('## Fuentes, una por archivo')
        $writer.WriteLine('')
        $copiados=0
        $ocultos=0
        foreach($f in $files){
            $rel=$f.Ruta
            $writer.WriteLine('<!-- SOURCE_FILE '+$rel+' -->')
            $writer.WriteLine('### `'+$rel+'`')
            $writer.WriteLine('~~~~~~'+(Language $rel))
            try {
                $body=[IO.File]::ReadAllText($f.Fichero.FullName,$utf8)
                if($body -match $secretContent){
                    $writer.WriteLine('# CONTENIDO OMITIDO: patrón de clave o secreto; consulta el original en tu PC.')
                    $ocultos++
                }else{
                    $writer.Write($body)
                    if(-not $body.EndsWith([char]10)){$writer.WriteLine()}
                    $copiados++
                }
            }catch{
                $writer.WriteLine('# ERROR DE LECTURA; consultar archivo original.')
            }
            $writer.WriteLine('~~~~~~')
            $writer.WriteLine('<!-- END_SOURCE_FILE -->')
            $writer.WriteLine('')
        }
        $writer.WriteLine('## Cobertura y archivos binarios')
        $writer.WriteLine('')
        $writer.WriteLine('Archivos de texto incluidos íntegros: '+$copiados+'. Archivos con posible secreto censurado: '+$ocultos+'.')
        $writer.WriteLine('')
        $writer.WriteLine('Los archivos de iconos, imágenes, tipografías y JAR no pueden recuperarse de esta representación de texto. Cópialos del proyecto Windows utilizando la lista siguiente.')
        $writer.WriteLine('')
        $writer.WriteLine('| Ruta original | Bytes |')
        $writer.WriteLine('|---|---:|')
        foreach($a in $assets){$writer.WriteLine('| '+$a.Ruta.Replace('|','\|')+' | '+$a.Fichero.Length+' |')}
    } finally {$writer.Dispose()}
    return (Get-Item -LiteralPath $path)
}
$full=Export-Markdown -files $sources -path (Join-Path $destino 'GAMEBOOSTER_CODIGO_COMPLETO.md') -soloInterfaz:$false
$ui=Export-Markdown -files $interfaz -path (Join-Path $destino 'GAMEBOOSTER_INTERFAZ_Y_CONECTORES.md') -soloInterfaz:$true
'PROJECT_SOURCE_FILES='+$sources.Count
'UI_CONNECTOR_FILES='+$interfaz.Count
'BINARY_ASSETS='+$assets.Count
'FULL_MD='+$full.FullName+';bytes='+$full.Length
'INTERFACE_MD='+$ui.FullName+';bytes='+$ui.Length
