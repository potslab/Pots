#Requires -Version 5.1
<#
.SYNOPSIS
  Installs the Pots Device Agent from this unpacked distribution (bundled JRE included).

.DESCRIPTION
  Defaults follow privileges honestly:
    * elevated (Administrator) -> machine-wide install + autostart at boot as SYSTEM
    * normal user              -> per-user install + autostart at logon
  Pass -User to force a per-user install when elevated, -System to require machine-wide.
  The script never elevates itself: run PowerShell as Administrator if you want SYSTEM mode.

  Files are copied to the install directory, the provisioning block (if given) is placed in the
  data directory, and a Scheduled Task named PotsDeviceAgent is registered. In system mode an
  inbound firewall rule for TCP 47100 on the Private profile is added as well. In user mode no
  firewall rule can be added without elevation: the first start of javaw.exe triggers the
  Windows Defender Firewall prompt and the LAN endpoint stays unreachable until it is allowed.
  Core discovery does not use mDNS on Windows (UDP 5353 stays closed in both modes); Pots finds
  LAN agents by scanning the private subnet for TCP 47100.
#>
[CmdletBinding()]
param(
    [string]$ProvisioningFile = "",
    [string]$InstallDir = "",
    [string]$DataDir = "",
    [switch]$User,
    [switch]$System,
    [switch]$NoStart
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Test-IsAdmin {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

$isAdmin = Test-IsAdmin
if ($System -and $User) { throw "install.ps1: -System and -User are mutually exclusive." }
$useSystem = $false
if ($System) {
    if (-not $isAdmin) { throw "install.ps1: -System needs an elevated PowerShell (Run as Administrator)." }
    $useSystem = $true
} elseif ($User) {
    $useSystem = $false
} else {
    $useSystem = $isAdmin
}

if ($useSystem) {
    if (-not $InstallDir) { $InstallDir = Join-Path $env:ProgramFiles "PotsDeviceAgent" }
    if (-not $DataDir) { $DataDir = Join-Path $env:ProgramData "pots-agent" }
    $mode = "system (SYSTEM at startup)"
} else {
    if (-not $InstallDir) { $InstallDir = Join-Path $env:LOCALAPPDATA "Programs\pots-device-agent" }
    if (-not $DataDir) { $DataDir = Join-Path $env:LOCALAPPDATA ".pots-agent" }
    $mode = "user (current user at logon)"
}

Write-Host "Pots Device Agent installer"
Write-Host "  mode:     $mode"
Write-Host "  install:  $InstallDir"
Write-Host "  data dir: $DataDir"

$source = $PSScriptRoot
if (-not (Test-Path (Join-Path $source "runtime\bin\java.exe"))) {
    throw "install.ps1: bundled runtime not found next to this script ($source\runtime). Extract the whole zip first."
}

# 1. Copy the payload (runtime included).
New-Item -ItemType Directory -Force -Path $InstallDir | Out-Null
foreach ($item in @("bin", "lib", "runtime", "README.txt", "LICENSE.txt", "install.ps1", "uninstall.ps1")) {
    $path = Join-Path $source $item
    if (Test-Path $path) {
        Copy-Item -Path $path -Destination $InstallDir -Recurse -Force
    }
}

# 2. Data directory + optional provisioning block.
New-Item -ItemType Directory -Force -Path $DataDir | Out-Null
if ($useSystem) {
    # System data dir: only SYSTEM and Administrators may read the agent identity.
    & icacls $DataDir /inheritance:r /grant:r "SYSTEM:(OI)(CI)F" "Administrators:(OI)(CI)F" | Out-Null
}
if ($ProvisioningFile) {
    if (-not (Test-Path $ProvisioningFile)) { throw "install.ps1: provisioning file not found: $ProvisioningFile" }
    Copy-Item -Path $ProvisioningFile -Destination (Join-Path $DataDir "provisioning.json") -Force
    Write-Host "  provisioning: installed into $DataDir\provisioning.json"
}

# 3. Autostart via the built-in Task Scheduler (no extra software, no third-party service wrapper).
$java = Join-Path $InstallDir "runtime\bin\javaw.exe"
$classpath = Join-Path $InstallDir "lib\*"
$arguments = "-cp `"$classpath`" com.pusios.pots.devicecontrol.DeviceAgentMain --data-dir `"$DataDir`""
$action = New-ScheduledTaskAction -Execute $java -Argument $arguments
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable `
    -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero)

if ($useSystem) {
    $trigger = New-ScheduledTaskTrigger -AtStartup
    $principal = New-ScheduledTaskPrincipal -UserId "SYSTEM" -LogonType ServiceAccount -RunLevel Highest
    Register-ScheduledTask -TaskName "PotsDeviceAgent" -Action $action -Trigger $trigger -Settings $settings `
        -Principal $principal -Force | Out-Null
    # Inbound port for the LAN MCP endpoint (Private profile only).
    if (-not (Get-NetFirewallRule -DisplayName "Pots Device Agent" -ErrorAction SilentlyContinue)) {
        New-NetFirewallRule -DisplayName "Pots Device Agent" -Direction Inbound -Action Allow -Protocol TCP `
            -LocalPort 47100 -Profile Private | Out-Null
    }
    Write-Host "  firewall: TCP 47100 allowed on the Private profile (mDNS UDP 5353 stays closed; Pots finds agents by subnet scan)"
} else {
    $trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
    Register-ScheduledTask -TaskName "PotsDeviceAgent" -Action $action -Trigger $trigger -Settings $settings `
        -RunLevel Limited -Force | Out-Null
    Write-Host "  firewall: no rule added (needs Administrator). On first start Windows Defender Firewall asks to allow javaw.exe on Private networks; LAN access stays blocked until you allow it. mDNS is not available on Windows; Pots scans the subnet for TCP 47100."
}
Write-Host "  autostart: scheduled task PotsDeviceAgent registered"

if ($NoStart) {
    Write-Host "  -NoStart: task registered but not started"
} else {
    Start-ScheduledTask -TaskName "PotsDeviceAgent"
    Write-Host "  service:   scheduled task started"
}
Write-Host "Done. In Pots open Settings -> Device control and run Find devices on the network."
