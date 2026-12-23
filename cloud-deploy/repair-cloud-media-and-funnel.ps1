# Use the prebuilt offline bundle. No downloads and no changes to MySQL or the JAR.
param([string]$Cloud='C:\MomentsCloud')
$ErrorActionPreference='Stop'
$private=Join-Path $Cloud 'private'
$config=Join-Path $private 'secrets.json'
$settings=Get-Content -Raw -Encoding UTF8 -LiteralPath $config | ConvertFrom-Json
$startup=Get-Content -LiteralPath "$Cloud\start.ps1" -Raw
$stamp=Get-Date -Format 'yyyyMMdd-HHmmssfff'
$listener=@(Get-NetTCPConnection -LocalPort 18080 -State Listen | Select-Object -ExpandProperty OwningProcess -Unique)
if ($listener.Count -ne 1) { throw 'Expected one backend on 18080.' }
$old=Get-CimInstance Win32_Process -Filter "ProcessId=$($listener[0])"
$match=[regex]::Match($old.CommandLine,'^("[^"]+"|\S+)\s+(?<opts>.*?-jar\s+(?:"(?<jar>[^"]+)"|(?<jar>\S+))\s*)$')
if ($old.Name -ne 'java.exe' -or !$match.Success -or !$old.ExecutablePath) { throw 'Unexpected backend command. No restart.' }
$jar=(Resolve-Path -LiteralPath $match.Groups['jar'].Value).Path
if (!$jar.StartsWith("$Cloud\",[StringComparison]::OrdinalIgnoreCase) -or (Split-Path $jar -Leaf) -notlike 'moments-backend*.jar' -or $startup.IndexOf($jar,[StringComparison]::OrdinalIgnoreCase) -lt 0 -or $startup -notmatch 'secrets\.json' -or $settings.SERVER_PORT -ne '18080' -or $settings.SERVER_ADDRESS -ne '127.0.0.1') { throw 'Live Java and startup settings disagree. No restart.' }
$api='http://127.0.0.1:18080/api/v1/posts?page=1&pageSize=1'
if ((Invoke-RestMethod $api -TimeoutSec 8).code -ne 'OK') { throw 'Current API unhealthy. No restart.' }

$source=Join-Path $PSScriptRoot 'ffmpeg.exe'
$dir=Join-Path $Cloud 'tools\ffmpeg-9.0.2'
$exe=Join-Path $dir 'ffmpeg.exe'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
if (!(Test-Path -LiteralPath $exe)) { Copy-Item -LiteralPath $source -Destination $exe }
if ((Get-Item -LiteralPath $exe).Length -ne (Get-Item -LiteralPath $source).Length) { throw "Incomplete FFmpeg binary at $exe" }
$version=& $exe -version
if ($LASTEXITCODE -ne 0 -or $version[0] -notmatch '^ffmpeg version') { throw 'FFmpeg version check failed.' }
Write-Host $version[0]
$sample=Join-Path $PSScriptRoot 'sample.mp4'
$probe=Join-Path $Cloud "logs\media-check-$stamp"
New-Item -ItemType Directory -Path $probe | Out-Null
& $exe -v error -ss 0.5 -i $sample -frames:v 1 -vf scale=512:-1 "$probe\cover.jpg"
if ($LASTEXITCODE -or !(Test-Path "$probe\cover.jpg")) { throw 'Frame probe failed.' }
& $exe -v error -i $sample -codec copy -hls_time 4 -hls_list_size 0 -hls_segment_filename "$probe\seg_%03d.ts" -f hls "$probe\index.m3u8"
if ($LASTEXITCODE -or !(Test-Path "$probe\seg_000.ts")) { throw 'HLS probe failed.' }
Write-Host "FFMPEG_BINARY_OK frame+HLS $probe"
if ($settings.MOMENTS_MEDIA_FFMPEG_PATH -eq $exe -and (Test-Path "$dir\ready.txt") -and (Get-Content "$dir\ready.txt" -First 1) -eq [string]$old.ProcessId) {
    Write-Host "FFMPEG_ALREADY_CONFIGURED PID=$($old.ProcessId)"
    return
}

function Start-MomentsBackend($options, $label) {
    $options.PSObject.Properties | ForEach-Object { [Environment]::SetEnvironmentVariable($_.Name,[string]$_.Value,'Process') }
    $log="$Cloud\logs\backend-$label-$stamp"
    $script:child=Start-Process -FilePath $old.ExecutablePath -ArgumentList $match.Groups['opts'].Value -WorkingDirectory $Cloud -WindowStyle Hidden -PassThru -RedirectStandardOutput "$log.out.log" -RedirectStandardError "$log.err.log"
    Write-Host "JAVA_PID=$($child.Id) OUT=$log.out.log ERR=$log.err.log"
    for ($i=1; $i -le 45; $i++) {
        if ($child.HasExited) { throw "Java exited. See $log.out.log and $log.err.log" }
        try {
            if ((Invoke-RestMethod $api -TimeoutSec 2).code -eq 'OK') { return }
        } catch {}
        if ($i % 5 -eq 0) { Write-Host "WAIT_JAVA $i/45" }
        Start-Sleep 2
    }
    throw "Java timed out. See $log.out.log"
}
$backup="$private\secrets-before-ffmpeg-$stamp.json"
Copy-Item -LiteralPath $config -Destination $backup
$settings | Add-Member -NotePropertyName MOMENTS_MEDIA_FFMPEG_PATH -NotePropertyValue $exe -Force
$temp="$private\ffmpeg-$stamp.tmp"
[IO.File]::WriteAllText($temp,($settings | ConvertTo-Json -Depth 32),[Text.UTF8Encoding]::new($true))
if ((Get-Content -Raw -LiteralPath $temp | ConvertFrom-Json).MOMENTS_MEDIA_FFMPEG_PATH -ne $exe) { throw 'FFmpeg configuration check failed.' }
$script:child=$null
try {
    [IO.File]::Replace($temp,$config,"$private\ffmpeg-$stamp.previous")
    Write-Host "RESTARTING_JAVA PID=$($old.ProcessId) BACKUP=$backup"
    Stop-Process -Id $old.ProcessId -Force -ErrorAction Stop
    Wait-Process -Id $old.ProcessId -Timeout 20 -ErrorAction SilentlyContinue
    if (Get-Process -Id $old.ProcessId -ErrorAction SilentlyContinue) { throw 'Old Java did not stop.' }
    Start-MomentsBackend $settings 'ffmpeg'
    Set-Content -LiteralPath "$dir\ready.txt" -Value $child.Id -Encoding Ascii
    Write-Host "BACKEND_READY PID=$($child.Id) MOMENTS_MEDIA_FFMPEG_PATH=$exe"
} catch {
    $problem=$_.Exception.Message
    Copy-Item -LiteralPath $backup -Destination $config -Force
    if ($child -and !$child.HasExited) { $child.Kill(); [void]$child.WaitForExit(20000) }
    if (!(Get-Process -Id $old.ProcessId -ErrorAction SilentlyContinue)) {
        [Environment]::SetEnvironmentVariable('MOMENTS_MEDIA_FFMPEG_PATH',$null,'Process')
        Start-MomentsBackend (Get-Content -LiteralPath $backup -Raw | ConvertFrom-Json) 'rollback'
        Write-Host 'BACKEND_ROLLBACK_OK'
    }
    throw $problem
}
