[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$Markdown,
    [Parameter(Mandatory=$true)][string]$Destino,
    [switch]$Sobrescribir
)
$ErrorActionPreference='Stop'
$source=(Resolve-Path -LiteralPath $Markdown).Path
if(-not(Test-Path -LiteralPath $Destino -PathType Container)){
    New-Item -ItemType Directory -Force -Path $Destino|Out-Null
}
$root=(Resolve-Path -LiteralPath $Destino).Path.TrimEnd('\')
$utf8=New-Object System.Text.UTF8Encoding($false)
$lines=[IO.File]::ReadAllLines($source,$utf8)
$relative=$null
$inside=$false
$builder=New-Object System.Text.StringBuilder
$count=0
$skipped=0
foreach($line in $lines){
    if(-not $inside -and $line -match '^<!-- SOURCE_FILE (.+) -->$'){
        if($null -ne $relative){throw 'Cabecera de archivo anidada o mal cerrada.'}
        $relative=$Matches[1]
        if($relative -match '(^/|^[a-zA-Z]:|(?:^|/)\.\.(?:/|$)|[<>|":*?])'){
            throw ('Ruta insegura: '+$relative)
        }
        $builder.Clear()|Out-Null
        continue
    }
    if($null -eq $relative){continue}
    if(-not $inside){
        if($line -match '^~~~~~~[a-zA-Z0-9_-]*$'){$inside=$true}
        continue
    }
    if($line -eq '~~~~~~'){
        $target=Join-Path $root $relative.Replace('/','\')
        $full=[IO.Path]::GetFullPath($target)
        if(-not $full.StartsWith($root+'\', [System.StringComparison]::OrdinalIgnoreCase)){
            throw ('Ruta fuera de destino: '+$relative)
        }
        $parent=Split-Path -Parent $full
        New-Item -ItemType Directory -Path $parent -Force|Out-Null
        if((Test-Path -LiteralPath $full) -and -not $Sobrescribir){
            $skipped++
        }else{
            [IO.File]::WriteAllText($full,$builder.ToString(),$utf8)
            $count++
        }
        $relative=$null
        $inside=$false
        $builder.Clear()|Out-Null
        continue
    }
    [void]$builder.AppendLine($line)
}
if($inside -or $null -ne $relative){throw 'Markdown incompleto: cierre de archivo o bloque de código faltante.'}
Write-Output ('ARCHIVOS_RESTAURADOS='+$count)
Write-Output ('ARCHIVOS_YA_EXISTENTES_NO_SOBRESCRITOS='+$skipped)
Write-Output ('DESTINO='+$root)
Write-Output 'Los archivos binarios no están incluidos; consulta el inventario del Markdown.'
