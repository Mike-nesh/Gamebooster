# DEBUG ONLY. Rebuild a pinned MIT/BSD-licensed lwIP tun2socks dependency.
# This does not activate the VPN. Android 7 support uses APP_PLATFORM=android-24.
param(
 [string]$Sdk = (Join-Path $env:LOCALAPPDATA 'Android\Sdk'),
 [string]$Work = (Join-Path $env:TEMP 'gb_vpn_hev_20261115')
)
$ErrorActionPreference='Stop'
$sha='75dbc1e9ace6c70d3d1b94df7c283efe1de7effc'
$src=Join-Path $Work 'jni'
$project=(Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$expected=@{
 'src/core'='b43fa857fb39c854da01d13bc55eded66b4f4a3b';
 'third-part/hev-task-system'='ded55c412b3951bc7decb5cb3b9135701e762998';
 'third-part/lwip'='8115cd6150ab32500db3d4d8bd8ad7ec6648534c';
 'third-part/yaml'='0c82efd10dc67b9e7f159d2c7f5d1dc3c1b5bc11'
}
New-Item -ItemType Directory -Force -Path $Work | Out-Null
if(!(Test-Path (Join-Path $src '.git'))){
 & git clone --no-checkout 'https://github.com/heiher/hev-socks5-tunnel.git' $src
 if($LASTEXITCODE -ne 0){throw 'Clone failed'}
}
& git -C $src fetch --depth 1 origin $sha
if($LASTEXITCODE -ne 0){throw 'Fetch failed'}
& git -C $src checkout --detach --force $sha
if($LASTEXITCODE -ne 0){throw 'Checkout failed'}
& git -C $src submodule update --init --recursive
if($LASTEXITCODE -ne 0){throw 'Submodule init failed'}
if((& git -C $src rev-parse HEAD).Trim() -ne $sha){throw 'Untrusted upstream revision'}
foreach($entry in $expected.GetEnumerator()){
 if((& git -C (Join-Path $src $entry.Key) rev-parse HEAD).Trim() -ne $entry.Value){
  throw "Unexpected submodule: $($entry.Key)"
 }
}
# Exact reviewable patch on top of the pinned upstream revision. Without
# this patch, lwIP ERR_MEM advances the zero-copy TCP buffer and loses bytes.
$fix=Join-Path $project 'scripts\patches\hev-tcp-backpressure.patch'
if(!(Test-Path $fix)){throw 'Missing reviewed native TCP backpressure patch'}
& git -C $src apply --check $fix
if($LASTEXITCODE -ne 0){throw 'Native TCP patch does not apply cleanly'}
& git -C $src apply $fix
if($LASTEXITCODE -ne 0){throw 'Native TCP patch application failed'}
& git -C $src diff --check
if($LASTEXITCODE -ne 0){throw 'Native patch whitespace check failed'}
$ndk=Join-Path $Sdk 'ndk\28.2.13676358\ndk-build.cmd'
if(!(Test-Path $ndk)){throw 'NDK 28.2.13676358 unavailable'}
& $ndk "NDK_PROJECT_PATH=$Work" 'APP_PLATFORM=android-24' 'APP_ABI=armeabi-v7a arm64-v8a x86 x86_64' '-j4'
if($LASTEXITCODE -ne 0){throw 'Native build failed'}
foreach($abi in @('armeabi-v7a','arm64-v8a','x86','x86_64')){
 $binary=Join-Path $Work "libs\$abi\libhev-socks5-tunnel.so"
 if(!(Test-Path $binary)){throw "Missing $abi"}
 $dir=Join-Path $project "app\src\debug\jniLibs\$abi"
 New-Item -ItemType Directory -Force -Path $dir | Out-Null
 Copy-Item $binary (Join-Path $dir 'libhev-socks5-tunnel.so') -Force
 $sha256=[System.Security.Cryptography.SHA256]::Create()
 try {
  $digest=$sha256.ComputeHash([System.IO.File]::ReadAllBytes($binary))
  $hash=[BitConverter]::ToString($digest).Replace('-','')
 } finally {
  $sha256.Dispose()
 }
 Write-Host "$abi SHA256 $hash"
}
$java=Join-Path $project 'app\src\debug\java\hev\htproxy'
New-Item -ItemType Directory -Force -Path $java | Out-Null
Copy-Item (Join-Path $src 'android\hev\htproxy\TProxyService.java') (Join-Path $java 'TProxyService.java') -Force
$licenses=Join-Path $project 'app\src\debug\assets\licenses\tun2socks'
New-Item -ItemType Directory -Force -Path $licenses | Out-Null
foreach($entry in @{
 'LICENSE'='hev-socks5-tunnel-MIT.txt';
 'src\core\LICENSE'='hev-socks5-core-MIT.txt';
 'third-part\hev-task-system\LICENSE'='hev-task-system-MIT.txt';
 'third-part\lwip\LICENSE'='lwip-license.txt';
 'third-part\yaml\LICENSE'='yaml-MIT.txt'
}.GetEnumerator()){
 Copy-Item (Join-Path $src $entry.Key) (Join-Path $licenses $entry.Value) -Force
}
Write-Host 'Native JNI ready for debug smoke tests; VPN traffic remains unchanged.'
