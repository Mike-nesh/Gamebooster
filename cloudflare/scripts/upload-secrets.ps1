param([Parameter(Mandatory=$true)][string]$ServiceAccountJson)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$account = Get-Content -LiteralPath $ServiceAccountJson -Raw | ConvertFrom-Json
if (-not $account.client_email -or -not $account.private_key) { throw 'JSON de cuenta de servicio incompleto.' }
if (-not (Test-Path -LiteralPath 'secrets/receipt-private.pem')) { throw 'Ejecuta npm run keys primero.' }
$values = [ordered]@{
    GOOGLE_SERVICE_ACCOUNT_EMAIL = $account.client_email
    GOOGLE_PRIVATE_KEY = $account.private_key
    RECEIPT_PRIVATE_KEY = (Get-Content -LiteralPath 'secrets/receipt-private.pem' -Raw)
    CHALLENGE_SECRET = (Get-Content -LiteralPath 'secrets/challenge-secret.txt' -Raw).Trim()
}
foreach ($name in $values.Keys) {
    $values[$name] | npx wrangler secret put $name
    if ($LASTEXITCODE -ne 0) { throw "No se pudo guardar el secreto $name." }
}
Write-Host 'Secretos configurados. No copies la cuenta de servicio ni las claves privadas al proyecto Android.'
