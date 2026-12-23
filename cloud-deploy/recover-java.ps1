# Recover only the MomentsCloud Java backend after an interrupted offline install.
param([string]$Cloud='C:\MomentsCloud')
$ErrorActionPreference='Stop'

$principal=[Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Use Administrator PowerShell.'
}

$logDir=Join-Path $Cloud 'logs'
$private=Join-Path $Cloud 'private'
$config=Join-Path $private 'secrets.json'
$startup=Join-Path $Cloud 'start.ps1'
if (!(Test-Path -LiteralPath $config) -or !(Test-Path -LiteralPath $startup)) {
    throw "Missing $config or $startup."
}
New-Item -ItemType Directory -Force -Path $logDir | Out-Null

function Get-BackendListener {
    @(Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
        Where-Object LocalPort -eq 18080 |
        Select-Object -ExpandProperty OwningProcess -Unique)
}
function Get-BackendProcess {
    $owners=@(Get-BackendListener)
    if ($owners.Count -eq 0) { return $null }
    if ($owners.Count -ne 1) { throw 'Multiple processes listen on 18080.' }
    $p=Get-CimInstance Win32_Process -Filter "ProcessId=$($owners[0])"
    if (!$p -or $p.Name -notin @('java.exe','javaw.exe') -or $p.CommandLine -notmatch '(?i)moments-backend.*\.jar') {
        throw "Unexpected process $($owners[0]) owns 18080."
    }
    return $p
}
function Find-PathFromText([string]$text,[string]$pattern) {
    [regex]::Matches($text,$pattern) | ForEach-Object Value | Sort-Object -Unique
}

$settings=Get-Content -Raw -Encoding UTF8 -LiteralPath $config | ConvertFrom-Json
$live=Get-BackendProcess
$java=$null
$jar=$null
if ($live) {
    $liveProcess=Get-Process -Id $live.ProcessId -ErrorAction Stop
    $java=$liveProcess.Path
    $jarMatch=[regex]::Match($live.CommandLine,'(?i)-jar\s+"?([^"\s]+moments-backend[^"\s]*\.jar)')
    if ($jarMatch.Success) { $jar=$jarMatch.Groups[1].Value }
    Write-Host "FOUND_BACKEND PID=$($live.ProcessId)"
    try {
        $health=Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/posts?page=1&pageSize=1' -TimeoutSec 5
        if ($health.code -eq 'OK') {
            Write-Host "JAVA_ALREADY_READY PID=$($live.ProcessId)"
            exit 0
        }
    } catch {}
    Write-Host "STOP_BACKEND PID=$($live.ProcessId)"
    & taskkill.exe /PID $live.ProcessId /T /F | Out-Host
    Start-Sleep -Seconds 2
    if (@(Get-BackendListener).Count) { throw 'Backend still owns 18080 after taskkill.' }
}

if (!$jar -or !(Test-Path -LiteralPath $jar)) {
    $startupText=Get-Content -Raw -Encoding UTF8 -LiteralPath $startup
    $jarPaths=Find-PathFromText $startupText '(?i)[a-z]:[\\/][^''"\r\n]*moments-backend[^''"\r\n]*\.jar'
    $jarPaths=@($jarPaths | Where-Object { Test-Path -LiteralPath $_ })
    if ($jarPaths.Count -eq 1) { $jar=(Resolve-Path -LiteralPath $jarPaths[0]).Path }
}
if (!$jar -or !(Test-Path -LiteralPath $jar)) {
    $jarCandidates=@(Get-ChildItem -LiteralPath $Cloud -Recurse -Filter 'moments-backend*.jar' -File -ErrorAction SilentlyContinue |
        Where-Object FullName -notlike "$Cloud\offline-1223\*" |
        Sort-Object LastWriteTime -Descending)
    if ($jarCandidates.Count -eq 1) { $jar=$jarCandidates[0].FullName }
    elseif ($jarCandidates.Count -gt 1) { $jar=$jarCandidates[0].FullName }
}
if (!$jar -or !(Test-Path -LiteralPath $jar)) { throw 'Could not locate moments-backend JAR.' }
$jar=(Resolve-Path -LiteralPath $jar).Path

if (!$java -or !(Test-Path -LiteralPath $java)) {
    $startupText=Get-Content -Raw -Encoding UTF8 -LiteralPath $startup
    $javaPaths=Find-PathFromText $startupText '(?i)[a-z]:[\\/][^''"\r\n]*[\\/]java\.exe'
    $javaPaths=@($javaPaths | Where-Object { Test-Path -LiteralPath $_ })
    if ($javaPaths.Count -eq 1) { $java=(Resolve-Path -LiteralPath $javaPaths[0]).Path }
}
if (!$java -or !(Test-Path -LiteralPath $java)) {
    $java=(Get-ChildItem -LiteralPath (Join-Path $Cloud 'tools') -Recurse -Filter 'java.exe' -File -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty FullName)
}
if (!$java -or !(Test-Path -LiteralPath $java)) {
    $java=(Get-Command java.exe -ErrorAction SilentlyContinue).Source
}
if (!$java -or !(Test-Path -LiteralPath $java)) { throw 'Could not locate java.exe.' }
$java=(Resolve-Path -LiteralPath $java).Path

$ffmpeg=Join-Path $Cloud 'tools\ffmpeg-9.0.2\ffmpeg.exe'
if (Test-Path -LiteralPath $ffmpeg) {
    $settings | Add-Member -NotePropertyName MOMENTS_MEDIA_FFMPEG_PATH -NotePropertyValue $ffmpeg -Force
    [IO.File]::WriteAllText($config,($settings | ConvertTo-Json -Depth 32),[Text.UTF8Encoding]::new($true))
}
$settings.PSObject.Properties | ForEach-Object {
    [Environment]::SetEnvironmentVariable($_.Name,[string]$_.Value,'Process')
}

$stamp=Get-Date -Format 'yyyyMMdd-HHmmssfff'
$out=Join-Path $logDir "backend-recovery-$stamp.out.log"
$err=Join-Path $logDir "backend-recovery-$stamp.err.log"
$child=Start-Process -FilePath $java -ArgumentList @('-Xms256m','-Xmx1536m','-jar',$jar) -WorkingDirectory $Cloud -WindowStyle Hidden -PassThru -RedirectStandardOutput $out -RedirectStandardError $err
Write-Host "JAVA_START PID=$($child.Id) JAR=$jar OUT=$out ERR=$err"
$ready=$false
for ($i=1; $i -le 60; $i++) {
    if ($child.HasExited) { throw "Java exited. See $out and $err" }
    try {
        $health=Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/posts?page=1&pageSize=1' -TimeoutSec 3
        if ($health.code -eq 'OK') { $ready=$true; break }
    } catch {}
    if ($i % 5 -eq 0) { Write-Host "WAIT_JAVA $i/60" }
    Start-Sleep -Seconds 2
}
if (!$ready) { throw "Java did not become ready. See $out and $err" }
Write-Host "JAVA_RECOVERY_OK PID=$($child.Id)"

try {
    $caddy=Invoke-RestMethod 'http://127.0.0.1:18081/api/v1/posts?page=1&pageSize=1' -TimeoutSec 8
    if ($caddy.code -eq 'OK') { Write-Host 'CADDY_LOCAL_OK' }
} catch { Write-Host 'CADDY_LOCAL_PENDING' }
try {
    $public=Invoke-RestMethod 'https://iz6zu9k0toofjez.tail68f89b.ts.net/api/v1/posts?page=1&pageSize=1' -TimeoutSec 15
    if ($public.code -eq 'OK') { Write-Host 'PUBLIC_OK' }
} catch { Write-Host 'PUBLIC_PENDING' }
