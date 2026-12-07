#Requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$PgBin,
    [Parameter(Mandatory)][string]$BackupDirectory,
    [Parameter(Mandatory)][string]$Server,
    [Parameter(Mandatory)][ValidateRange(1, 65535)][int]$Port,
    [Parameter(Mandatory)][string]$Database,
    [Parameter(Mandatory)][string]$User,
    [string]$PassFile
)

$ErrorActionPreference = 'Stop'
$bin = (Resolve-Path -LiteralPath $PgBin).Path
$out = [IO.Directory]::CreateDirectory($BackupDirectory).FullName
$stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssfffZ')
$base = Join-Path $out "moneybook-$stamp-$PID.dump"
$partial = "$base.partial"
$manifestTemp = "$base.manifest.json.partial"
$previousOptions = $env:PGOPTIONS
$previousPassFile = $env:PGPASSFILE
$previousTimeout = $env:PGCONNECT_TIMEOUT

try {
    if ($PassFile) { $env:PGPASSFILE = (Resolve-Path -LiteralPath $PassFile).Path }
    $env:PGCONNECT_TIMEOUT = '15'
    $env:PGOPTIONS = "$previousOptions -c default_transaction_read_only=on"
    $connection = @('--host', $Server, '--port', $Port, '--username', $User, '--dbname', $Database, '--no-password')
    & (Join-Path $bin 'pg_dump.exe') @connection --format custom --lock-wait-timeout=10s --file $partial
    if ($LASTEXITCODE -ne 0) { throw "pg_dump failed ($LASTEXITCODE)" }

    & (Join-Path $bin 'pg_restore.exe') --list $partial | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "pg_restore --list failed ($LASTEXITCODE)" }
    @{
        sourceServer = $Server
        sourcePort = $Port
        sourceDatabase = $Database
        completedAt = [DateTimeOffset]::UtcNow.ToString('o')
        sha256 = (Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash
    } | ConvertTo-Json | Set-Content -LiteralPath $manifestTemp -Encoding utf8
    [IO.File]::Move($partial, $base)
    [IO.File]::Move($manifestTemp, "$base.manifest.json")
    Write-Output $base
} finally {
    $env:PGOPTIONS = $previousOptions
    $env:PGPASSFILE = $previousPassFile
    $env:PGCONNECT_TIMEOUT = $previousTimeout
    foreach ($temp in @($partial, $manifestTemp)) {
        if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp -Force }
    }
}
