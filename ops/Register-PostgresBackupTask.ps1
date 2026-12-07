#Requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$PgBin,
    [Parameter(Mandatory)][string]$BackupDirectory,
    [Parameter(Mandatory)][string]$Server,
    [Parameter(Mandatory)][ValidateRange(1, 65535)][int]$Port,
    [Parameter(Mandatory)][string]$Database,
    [Parameter(Mandatory)][string]$User,
    [string]$PassFile,
    [string]$TaskName = 'Moneybook PostgreSQL Backup',
    [ValidatePattern('^(?:[01]\d|2[0-3]):[0-5]\d$')][string]$LocalTime = '02:00'
)

$ErrorActionPreference = 'Stop'
$script = Join-Path $PSScriptRoot 'Backup-Postgres.ps1'
$bin = (Resolve-Path -LiteralPath $PgBin).Path
$output = [IO.Directory]::CreateDirectory($BackupDirectory).FullName
$arguments = @('-NoProfile', '-NonInteractive', '-File', $script, '-PgBin', $bin, '-BackupDirectory', $output,
    '-Server', $Server, '-Port', [string]$Port, '-Database', $Database, '-User', $User)
if ($PassFile) {
    $arguments += @('-PassFile', (Resolve-Path -LiteralPath $PassFile).Path)
}
if ($arguments.Where({ $_ -match '["\r\n]' }).Count) { throw 'Task arguments cannot contain quotes or newlines.' }
$commandLine = ($arguments | ForEach-Object { '"' + ($_ -replace '(\\+)$', '$1$1') + '"' }) -join ' '
$action = New-ScheduledTaskAction -Execute (Join-Path $PSHOME 'pwsh.exe') -Argument $commandLine
$trigger = New-ScheduledTaskTrigger -Daily -At ([DateTime]::Today.Add([TimeSpan]::Parse($LocalTime)))
$principal = New-ScheduledTaskPrincipal -UserId ([Security.Principal.WindowsIdentity]::GetCurrent().Name) -LogonType Interactive
$options = @{
    StartWhenAvailable = $true
    MultipleInstances = 'IgnoreNew'
    ExecutionTimeLimit = [TimeSpan]::FromHours(2)
    AllowStartIfOnBatteries = $true
    DontStopIfGoingOnBatteries = $true
}
$settings = New-ScheduledTaskSettingsSet @options
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Principal $principal -Settings $settings
