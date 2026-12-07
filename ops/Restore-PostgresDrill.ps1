#Requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$PgBin,
    [Parameter(Mandatory)][string]$Archive,
    [Parameter(Mandatory)][string]$Server,
    [Parameter(Mandatory)][ValidateRange(1, 65535)][int]$Port,
    [Parameter(Mandatory)][ValidatePattern('^[A-Za-z_][A-Za-z0-9_]{0,62}$')][string]$Database,
    [Parameter(Mandatory)][string]$User,
    [string]$PassFile
)

$ErrorActionPreference = 'Stop'
$bin = (Resolve-Path -LiteralPath $PgBin).Path
$archivePath = (Resolve-Path -LiteralPath $Archive).Path
$manifest = Get-Content -LiteralPath "$archivePath.manifest.json" -Raw | ConvertFrom-Json
if ($manifest.sha256 -ne (Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash) {
    throw 'Backup checksum verification failed.'
}
if ($manifest.sourceServer -ieq $Server -and $manifest.sourcePort -eq $Port) {
    throw 'Use a separate PostgreSQL endpoint for the drill.'
}
$connection = @('--host', $Server, '--port', $Port, '--username', $User, '--no-password')
$previousPassFile = $env:PGPASSFILE
$previousTimeout = $env:PGCONNECT_TIMEOUT
try {
    if ($PassFile) { $env:PGPASSFILE = (Resolve-Path -LiteralPath $PassFile).Path }
    $env:PGCONNECT_TIMEOUT = '15'
    & (Join-Path $bin 'pg_restore.exe') --list $archivePath | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "pg_restore --list failed ($LASTEXITCODE)" }
    # createdb fails if the destination exists, before any restoration can run.
    & (Join-Path $bin 'createdb.exe') @connection --maintenance-db postgres --template template0 $Database
    if ($LASTEXITCODE -ne 0) { throw "Could not create a new recovery database ($LASTEXITCODE)." }
    & (Join-Path $bin 'pg_restore.exe') @connection --dbname $Database --no-owner --no-privileges --single-transaction --exit-on-error $archivePath
    if ($LASTEXITCODE -ne 0) { throw "Restore failed ($LASTEXITCODE). The new database was left for inspection." }
    Write-Output "Restored $Database at ${Server}:$Port"
} finally {
    $env:PGPASSFILE = $previousPassFile
    $env:PGCONNECT_TIMEOUT = $previousTimeout
}
