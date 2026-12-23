# Use the prebuilt offline bundle. No downloads and no changes to MySQL or the JAR.
param([string]$Cloud='C:\MomentsCloud', [switch]$Recover, [string]$Bundle=$PSScriptRoot)
$ErrorActionPreference='Stop'
function Report([string]$line) {
    Write-Host $line
    if ($Recover -and $PSScriptRoot.StartsWith('\\tsclient\', [StringComparison]::OrdinalIgnoreCase)) {
        try { Add-Content "$PSScriptRoot\recovery-status.txt" -Value ("$(Get-Date -Format s) $line") -Encoding UTF8 -ErrorAction Stop } catch {}
    }
}
function Get-BackendOwner {
    @(Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object LocalPort -eq 18080 | Select-Object -ExpandProperty OwningProcess -Unique)
}
function Find-MomentsJava {
    Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | Where-Object {
        $_.CommandLine -match '(?i)-jar\s+' -and $_.CommandLine.IndexOf($jar,[StringComparison]::OrdinalIgnoreCase) -ge 0
    }
}
$mutex=New-Object System.Threading.Mutex($false,'Global\MomentsCloudJavaMaintenance')
if (!$mutex.WaitOne(0)) { throw 'A backend restart is already in progress.' }
try {
Report "JAVA_CHECK PID=$PID"
$ErrorActionPreference='Stop'
$private=Join-Path $Cloud 'private'
$config=Join-Path $private 'secrets.json'
$settings=Get-Content -Raw -Encoding UTF8 -LiteralPath $config | ConvertFrom-Json
$startup=Get-Content -LiteralPath "$Cloud\start.ps1" -Raw
$stamp=Get-Date -Format 'yyyyMMdd-HHmmssfff'
$api='http://127.0.0.1:18080/api/v1/posts?page=1&pageSize=1'
$listener=@(Get-BackendOwner)
if ($listener.Count -gt 1) { throw 'Multiple owners on port 18080.' }
$old=$null
if ($listener.Count -eq 1) {
    $old=Get-CimInstance Win32_Process -Filter "ProcessId=$($listener[0])"
    $match=[regex]::Match($old.CommandLine,'^("[^"]+"|\S+)\s+(?<opts>.*?-jar\s+(?:"(?<jar>[^"]+)"|(?<jar>\S+))\s*)$')
    if ($old.Name -ne 'java.exe' -or !$match.Success -or !$old.ExecutablePath) { throw 'Unexpected backend command. No restart.' }
    $jar=(Resolve-Path -LiteralPath $match.Groups['jar'].Value).Path
    $java=$old.ExecutablePath
    $javaArgs=$match.Groups['opts'].Value
    if ((Invoke-RestMethod $api -TimeoutSec 8).code -ne 'OK') { throw 'Existing listener is unhealthy. No restart.' }
    Report "EXISTING_API_OK PID=$($old.ProcessId)"
    if ($Recover) { Report 'RECOVERY_SKIPPED_HEALTHY'; return }
} else {
    Report 'PORT_18080_FREE'
    # Extract the paths from the persistent startup script, never run it (it also starts MySQL and Caddy).
    $jars=[regex]::Matches($startup,'(?i)[a-z]:[\\/][^''"\r\n]*?[\\/]moments-backend[^''"\\/\r\n]*?\.jar(?=[''"\s)])') | ForEach-Object Value | Sort-Object -Unique
    $jvms=[regex]::Matches($startup,'(?i)[a-z]:[\\/][^''"\r\n]*?[\\/]java\.exe(?=[''"\s])') | ForEach-Object Value | Sort-Object -Unique
    if (@($jars).Count -ne 1 -or @($jvms).Count -ne 1) { throw 'Could not uniquely identify the backend in start.ps1.' }
    $jar=(Resolve-Path -LiteralPath ([string]$jars)).Path
    $java=(Resolve-Path -LiteralPath ([string]$jvms)).Path
    $javaArgs='-Xms256m -Xmx1536m -jar "'+$jar+'"'
    if (Find-MomentsJava) { throw 'Backend JVM exists without a listener. Wait for startup and check logs.' }
}
if (!$jar.StartsWith("$Cloud\",[StringComparison]::OrdinalIgnoreCase) -or (Split-Path $jar -Leaf) -notlike 'moments-backend*.jar' -or $startup.IndexOf($jar,[StringComparison]::OrdinalIgnoreCase) -lt 0 -or $startup -notmatch 'secrets\.json' -or $settings.SERVER_PORT -ne '18080' -or $settings.SERVER_ADDRESS -ne '127.0.0.1') { throw 'Live Java and startup settings disagree. No restart.' }

if ($Recover) { $Bundle="$Cloud\offline-1223\release" }
$source=Join-Path $bundle 'ffmpeg.exe'
$dir=Join-Path $Cloud 'tools\ffmpeg-9.0.2'
$exe=Join-Path $dir 'ffmpeg.exe'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
if (!(Test-Path -LiteralPath $exe)) { Copy-Item -LiteralPath $source -Destination $exe }
if ((Get-Item -LiteralPath $exe).Length -ne (Get-Item -LiteralPath $source).Length) { throw "Incomplete FFmpeg binary at $exe" }
$version=& $exe -version
if ($LASTEXITCODE -ne 0 -or $version[0] -notmatch '^ffmpeg version') { throw 'FFmpeg version check failed.' }
Write-Host $version[0]
if (!$Recover) {
$sample=Join-Path $bundle 'sample.mp4'
$probe=Join-Path $Cloud "logs\media-check-$stamp"
New-Item -ItemType Directory -Path $probe | Out-Null
& $exe -v error -ss 0.5 -i $sample -frames:v 1 -vf scale=512:-1 "$probe\cover.jpg"
if ($LASTEXITCODE -or !(Test-Path "$probe\cover.jpg")) { throw 'Frame probe failed.' }
& $exe -v error -i $sample -codec copy -hls_time 4 -hls_list_size 0 -hls_segment_filename "$probe\seg_%03d.ts" -f hls "$probe\index.m3u8"
if ($LASTEXITCODE -or !(Test-Path "$probe\seg_000.ts")) { throw 'HLS probe failed.' }
Write-Host "FFMPEG_BINARY_OK frame+HLS $probe"
}
if ($old -and $settings.MOMENTS_MEDIA_FFMPEG_PATH -eq $exe -and (Test-Path "$dir\ready.txt") -and (Get-Content "$dir\ready.txt" -First 1) -eq [string]$old.ProcessId) {
    Report "FFMPEG_ALREADY_CONFIGURED PID=$($old.ProcessId)"
    return
}

function Start-MomentsBackend($options, $label) {
    $options.PSObject.Properties | ForEach-Object { [Environment]::SetEnvironmentVariable($_.Name,[string]$_.Value,'Process') }
    $log="$Cloud\logs\backend-$label-$stamp"
    if (@(Get-BackendOwner).Count -or (Find-MomentsJava)) { throw 'Refusing to start a duplicate backend.' }
    $script:child=Start-Process -FilePath $java -ArgumentList $javaArgs -WorkingDirectory $Cloud -WindowStyle Hidden -PassThru -RedirectStandardOutput "$log.out.log" -RedirectStandardError "$log.err.log"
    Report "JAVA_PID=$($child.Id) OUT=$log.out.log ERR=$log.err.log"
    for ($i=1; $i -le 45; $i++) {
        if ($child.HasExited) { throw "Java exited. See $log.out.log and $log.err.log" }
        try {
            if ((Invoke-RestMethod $api -TimeoutSec 2).code -eq 'OK' -and @(Get-BackendOwner) -contains $child.Id) { return }
        } catch {}
        if ($i % 5 -eq 0) { Report "WAIT_JAVA $i/45" }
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
    if ($old) {
        Report "RESTARTING_JAVA PID=$($old.ProcessId) BACKUP=$backup"
        $process=Get-Process -Id $old.ProcessId -ErrorAction Stop
        if ($process.Path -ne $java -or @(Get-BackendOwner) -notcontains $process.Id) { throw 'Listener changed during preflight.' }
        $process.Kill()
        if (!$process.WaitForExit(30000)) { throw 'Backend process exit timed out.' }
        for ($n=0; $n -lt 40; $n++) {
            if (@(Get-BackendOwner).Count -eq 0 -and !(Find-MomentsJava)) { break }
            Start-Sleep -Milliseconds 500
        }
    }
    Start-MomentsBackend $settings 'ffmpeg'
} catch {
    $problem=$_.Exception.Message
    Copy-Item -LiteralPath $backup -Destination $config -Force
    if ($child -and !$child.HasExited) { $child.Kill(); [void]$child.WaitForExit(20000) }
    if (@(Get-BackendOwner).Count -eq 0 -and !(Find-MomentsJava)) {
        [Environment]::SetEnvironmentVariable('MOMENTS_MEDIA_FFMPEG_PATH',$null,'Process')
        Start-MomentsBackend (Get-Content -LiteralPath $backup -Raw | ConvertFrom-Json) 'rollback'
        Report 'BACKEND_ROLLBACK_OK'
    }
    throw $problem
}
Report "BACKEND_READY PID=$($child.Id) MOMENTS_MEDIA_FFMPEG_PATH=$exe"
try { Set-Content -LiteralPath "$dir\ready.txt" -Value $child.Id -Encoding Ascii } catch { Report 'READY_MARKER_PENDING' }
$migration=Select-String -LiteralPath "$Cloud\logs\backend-ffmpeg-$stamp.out.log" -Pattern 'Current version of schema .*?:\s*(\d+)' -ErrorAction SilentlyContinue | Select-Object -Last 1
if ($migration) { Report "FLYWAY_START_VERSION=$($migration.Matches[0].Groups[1].Value)" }
try {
    if ((Invoke-RestMethod 'http://127.0.0.1:18081/api/v1/posts?page=1&pageSize=1' -TimeoutSec 8).code -ne 'OK') { throw 'API' }
    Report 'CADDY_API_OK'
} catch { Report 'CADDY_API_PENDING' }
} catch {
    Report "JAVA_FAILED LINE=$($_.InvocationInfo.ScriptLineNumber)"
    throw
} finally {
    $mutex.ReleaseMutex()
    $mutex.Dispose()
}
