$ErrorActionPreference = 'Stop'
$environmentFile = Join-Path (Split-Path $PSScriptRoot -Parent) '.env'
$allowedNames = @(
    'ORACLE_SYS_PASSWORD',
    'CUSTOMER_DB_PASSWORD',
    'ACCOUNTS_DB_PASSWORD',
    'PAYMENTS_DB_PASSWORD',
    'ACCESS_DB_PASSWORD',
    'KEYCLOAK_ADMIN_USERNAME',
    'KEYCLOAK_ADMIN_PASSWORD'
)

if (-not (Test-Path -LiteralPath $environmentFile)) {
    throw 'Create .env from .env.example before importing local settings.'
}

foreach ($line in Get-Content -LiteralPath $environmentFile) {
    if ($line -match '^\s*#' -or $line -notmatch '^\s*([A-Z_]+)=(.*)$') {
        continue
    }
    $name = $Matches[1]
    if ($name -notin $allowedNames) {
        throw "Unsupported variable in .env: $name"
    }
    [Environment]::SetEnvironmentVariable($name, $Matches[2], 'Process')
}

$missing = $allowedNames | Where-Object { [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($_, 'Process')) }
if ($missing) {
    throw "Missing values in .env: $($missing -join ', ')"
}
