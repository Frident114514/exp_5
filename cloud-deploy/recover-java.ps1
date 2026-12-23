# Keep the one-line RDP entry point separate from the offline ZIP.
param([string]$Cloud='C:\MomentsCloud', [switch]$VerifyAdmin)
$ErrorActionPreference='Stop'
$principal=[Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Use Administrator PowerShell.' }
& "$PSScriptRoot\repair-cloud-media-and-funnel.ps1" -Cloud $Cloud -Recover
& "$PSScriptRoot\install-offline.ps1" -Cloud $Cloud -CheckOnly -VerifyOnly:$VerifyAdmin
