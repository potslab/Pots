#Requires -Version 5.1
<#
.SYNOPSIS
  Removes the Pots Device Agent installed by install.ps1.
.PARAMETER Purge
  Also delete the data directory (agent identity, provisioning, audit log).
#>
[CmdletBinding()]
param(
    [string]$InstallDir = "",
    [string]$DataDir = "",
    [switch]$System,
    [switch]$Purge
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Test-IsAdmin {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

$isAdmin = Test-IsAdmin
$useSystem = $System -or $isAdmin
if ($System -and -not $isAdmin) { throw "uninstall.ps1: -System needs an elevated PowerShell." }

if (-not $InstallDir) {
    if ($useSystem) { $InstallDir = Join-Path $env:ProgramFiles "PotsDeviceAgent" }
    else { $InstallDir = Join-Path $env:LOCALAPPDATA "Programs\pots-device-agent" }
}
if (-not $DataDir) {
    if ($useSystem) { $DataDir = Join-Path $env:ProgramData "pots-agent" }
    else { $DataDir = Join-Path $env:LOCALAPPDATA ".pots-agent" }
}

$task = Get-ScheduledTask -TaskName "PotsDeviceAgent" -ErrorAction SilentlyContinue
if ($task) {
    Stop-ScheduledTask -TaskName "PotsDeviceAgent" -ErrorAction SilentlyContinue
    Unregister-ScheduledTask -TaskName "PotsDeviceAgent" -Confirm:$false
    Write-Host "removed scheduled task PotsDeviceAgent"
}
if ($isAdmin -and (Get-NetFirewallRule -DisplayName "Pots Device Agent" -ErrorAction SilentlyContinue)) {
    Remove-NetFirewallRule -DisplayName "Pots Device Agent"
    Write-Host "removed firewall rule Pots Device Agent"
}
if (Test-Path $InstallDir) {
    Remove-Item -Path $InstallDir -Recurse -Force
    Write-Host "removed $InstallDir"
}
if ($Purge -and (Test-Path $DataDir)) {
    Remove-Item -Path $DataDir -Recurse -Force
    Write-Host "purged $DataDir"
} elseif (Test-Path $DataDir) {
    Write-Host "kept $DataDir (identity, provisioning, audit); pass -Purge to delete it"
}
