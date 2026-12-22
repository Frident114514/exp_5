param(
    [string]$Cloud = 'C:\MomentsCloud',
    [string]$FfmpegDownload = 'https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip'
)

$ErrorActionPreference = 'Stop'
$principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Open Administrator PowerShell on the cloud server.'
}

$logDir = Join-Path $Cloud 'logs'
$backupDir = Join-Path $Cloud ('backups\media-funnel-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
$secretsPath = Join-Path $Cloud 'private\secrets.json'
$caddyPath = Join-Path $Cloud 'Caddyfile'
New-Item -ItemType Directory -Force $logDir, $backupDir | Out-Null
if (-not (Test-Path $secretsPath) -or -not (Test-Path $caddyPath)) {
    throw "Expected $secretsPath and $caddyPath."
}
Copy-Item -LiteralPath $secretsPath -Destination $backupDir -Force
Copy-Item -LiteralPath $caddyPath -Destination $backupDir -Force

# Keep a local, explicit FFmpeg executable. Java probes this path once at startup.
$ffmpegRoot = Join-Path $Cloud 'tools\ffmpeg'
$ffmpeg = Get-ChildItem $ffmpegRoot -Filter 'ffmpeg.exe' -File -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $ffmpeg) {
    $download = Join-Path $Cloud 'downloads\ffmpeg-release-essentials.zip'
    New-Item -ItemType Directory -Force (Split-Path $download), $ffmpegRoot | Out-Null
    if (-not (Test-Path $download)) {
        Write-Host "Downloading FFmpeg to $download"
        & curl.exe -fsSL --connect-timeout 20 --speed-limit 1024 --speed-time 90 --max-time 1800 -o $download $FfmpegDownload
        if ($LASTEXITCODE -ne 0) { throw "FFmpeg download failed with exit $LASTEXITCODE." }
    }
    Expand-Archive -LiteralPath $download -DestinationPath $ffmpegRoot -Force
    $ffmpeg = Get-ChildItem $ffmpegRoot -Filter 'ffmpeg.exe' -File -Recurse | Select-Object -First 1
}
if (-not $ffmpeg) { throw 'ffmpeg.exe was not found after extraction.' }
$ffmpegPath = $ffmpeg.FullName
& $ffmpegPath -version | Select-Object -First 1 | Write-Host
if ($LASTEXITCODE -ne 0) { throw 'FFmpeg executable did not run.' }

$secrets = Get-Content -LiteralPath $secretsPath -Raw -Encoding UTF8 | ConvertFrom-Json
$secrets | Add-Member -NotePropertyName MOMENTS_MEDIA_FFMPEG_PATH -NotePropertyValue $ffmpegPath -Force
$secrets | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $secretsPath -Encoding UTF8

# Reuse backend connections under Funnel bursts.
$caddy = Get-ChildItem (Join-Path $Cloud 'tools\caddy') -Filter 'caddy.exe' -File -Recurse | Select-Object -First 1
if (-not $caddy) { throw 'caddy.exe was not found.' }
$config = Get-Content -LiteralPath $caddyPath -Raw -Encoding UTF8
$transport = @(
    '            transport http {',
    '                dial_timeout 10s',
    '                response_header_timeout 300s',
    '                keepalive 2m',
    '                keepalive_idle_conns 128',
    '                keepalive_idle_conns_per_host 128',
    '            }'
) -join "`r`n"
$pattern = '(?ms)\s+transport http \{.*?\n\s+\}'
if ($config -match $pattern) {
    $config = [regex]::Replace($config, $pattern, "`r`n$transport", 1)
} elseif ($config -match '(?m)^(\s*)reverse_proxy\s+127\.0\.0\.1:18080\s*\{') {
    $config = [regex]::Replace($config, '(?m)^(\s*)reverse_proxy\s+127\.0\.0\.1:18080\s*\{', ('$1reverse_proxy 127.0.0.1:18080 {' + "`r`n" + $transport.TrimEnd()), 1)
} else {
    throw 'Could not find the Caddy reverse_proxy 127.0.0.1:18080 block.'
}
$candidate = "$caddyPath.media-funnel-candidate"
$config | Set-Content -LiteralPath $candidate -Encoding UTF8
& $caddy.FullName validate --config $candidate --adapter caddyfile | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Caddy validation failed. Candidate retained at $candidate" }

# Stop only the backend Java process, preserving MySQL and Caddy.
$javaProcess = Get-CimInstance Win32_Process | Where-Object {
    $_.Name -in @('java.exe', 'javaw.exe') -and $_.CommandLine -match 'moments-backend.*\.jar'
} | Select-Object -First 1
if (-not $javaProcess) { throw 'Running moments-backend Java process was not found.' }
$jarMatch = [regex]::Match($javaProcess.CommandLine, '(?i)(?:-jar\s+"?)([^" ]+moments-backend[^" ]*\.jar)')
if (-not $jarMatch.Success) { throw 'Backend JAR path was not found in the running command line.' }
$jar = $jarMatch.Groups[1].Value
$java = (Get-Process -Id $javaProcess.ProcessId).Path
if (-not $java) {
    $java = (Get-ChildItem (Join-Path $Cloud 'tools') -Filter 'java.exe' -File -Recurse | Select-Object -First 1).FullName
}
if (-not $java) { throw 'java.exe path was not available.' }
Stop-Process -Id $javaProcess.ProcessId -Force
Wait-Process -Id $javaProcess.ProcessId -Timeout 20 -ErrorAction SilentlyContinue

$secrets.PSObject.Properties | ForEach-Object {
    [Environment]::SetEnvironmentVariable($_.Name, [string]$_.Value, 'Process')
}
$backendLog = Join-Path $logDir ('backend-media-funnel-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
$newProcess = Start-Process -FilePath $java -ArgumentList @('-Xms256m', '-Xmx1536m', '-jar', $jar) -WorkingDirectory $Cloud -WindowStyle Hidden -PassThru -RedirectStandardOutput "$backendLog.out.log" -RedirectStandardError "$backendLog.err.log"
Write-Host "BACKEND_RESTART_PID=$($newProcess.Id) OUT=$backendLog.out.log ERR=$backendLog.err.log"

Move-Item -LiteralPath $candidate -Destination $caddyPath -Force
& $caddy.FullName reload --config $caddyPath --adapter caddyfile
if ($LASTEXITCODE -ne 0) { throw 'Caddy reload failed. Restore the backup Caddyfile and inspect caddy.err.log.' }

$ready = $false
for ($try = 0; $try -lt 60; $try++) {
    try {
        $health = Invoke-RestMethod -Uri 'http://127.0.0.1:18080/api/v1/posts?page=1&pageSize=1' -TimeoutSec 3
        if ($health.code -eq 'OK') { $ready = $true; break }
    } catch { }
    Start-Sleep -Seconds 2
}
if (-not $ready) {
    Get-Content "$backendLog.err.log" -Tail 30 -ErrorAction SilentlyContinue
    throw 'Backend did not become ready. Keep the backup and logs for diagnosis.'
}
Write-Host "MEDIA_FFMPEG_CONFIGURED=$ffmpegPath"
Write-Host 'BACKEND_READY=true'
Write-Host "BACKUP=$backupDir"
Write-Host 'Now run admin/media/stats and require ffmpegAvailable=true, then repeat the 10-VU read mix.'
