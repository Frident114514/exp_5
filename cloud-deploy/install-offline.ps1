# Run on the server from the RDP share or a folder containing this script and moments-offline.zip.
param([string]$Cloud='C:\MomentsCloud',[switch]$VerifyOnly,[switch]$CheckOnly)
$ErrorActionPreference='Stop'
$principal=[Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Use Administrator PowerShell.' }
if (!(Test-Path "$Cloud\Caddyfile")) { throw 'Check MomentsCloud directory.' }
$name='moments-offline.zip'
$dir=Join-Path $Cloud 'offline-1223'
$zip=Join-Path $dir $name
$stage=Join-Path $dir 'release'
$log=Join-Path $Cloud 'logs\offline-1223.log'
New-Item -ItemType Directory -Path $dir,"$Cloud\logs" -Force | Out-Null
$mutex=New-Object System.Threading.Mutex($false, 'Global\MomentsCloudOfflineInstall')
if (!$mutex.WaitOne(0)) { throw "Already running. See $log" }
function Write-Status([string]$line) {
    Write-Host $line
    if ($PSScriptRoot.StartsWith('\\tsclient\', [StringComparison]::OrdinalIgnoreCase)) {
        try { Add-Content -LiteralPath "$PSScriptRoot\online-status.txt" -Value ("$(Get-Date -Format s) $line") -Encoding UTF8 } catch {}
    }
}
function Test-Entry([string]$url) {
    $p=Invoke-WebRequest -UseBasicParsing -Uri "$url/ui-preview/" -TimeoutSec 10
    if (!$p.Content.Contains($asset)) { throw 'Unexpected H5 version.' }
    $api=Invoke-RestMethod "$url/api/v1/posts?page=1&pageSize=1" -TimeoutSec 10
    if ($api.code -ne 'OK') { throw 'API failed.' }
}
function Test-LocalReads([string]$label, [int]$port) {
    Add-Type -AssemblyName System.Net.Http
    $handler=[Net.Http.HttpClientHandler]::new()
    $handler.UseProxy=$false
    $handler.MaxConnectionsPerServer=10
    $client=[Net.Http.HttpClient]::new($handler)
    $client.Timeout=[TimeSpan]::FromSeconds(8)
    try {
        $timer=[Diagnostics.Stopwatch]::StartNew()
        $jobs=foreach ($i in 1..10) {
            $client.GetStringAsync("http://127.0.0.1:$port/api/v1/posts?page=1&pageSize=1")
        }
        $ok=0
        foreach ($job in $jobs) {
            try {
                $data=$job.GetAwaiter().GetResult() | ConvertFrom-Json
                if ($data.code -eq 'OK') { $ok++ }
            } catch {}
        }
        Write-Status "$label READ_OK=$ok/10 BATCH_MS=$($timer.ElapsedMilliseconds)"
    } finally { $client.Dispose() }
}
try {
    Start-Transcript -Path $log -Append | Out-Null
    Write-Status "PID=$PID LOG=$log"
    if (!$VerifyOnly -and !$CheckOnly) {
        $source=Get-Item -LiteralPath (Join-Path $PSScriptRoot $name)
        if (!(Test-Path -LiteralPath $zip) -or (Get-Item $zip).Length -ne $source.Length) {
            Write-Status "COPY bytes=$($source.Length)"
            & robocopy.exe $PSScriptRoot $dir $name /Z /R:2 /W:2 /ETA
            if ($LASTEXITCODE -gt 7 -or (Get-Item $zip).Length -ne $source.Length) { throw 'Copy interrupted. Run the same command to resume.' }
        }
        if (!(Test-Path "$stage\revision.txt")) {
            Write-Status 'EXTRACT'
            $temp=Join-Path $dir ('unpack-'+(Get-Date -Format 'yyyyMMdd-HHmmssfff'))
            Expand-Archive -LiteralPath $zip -DestinationPath $temp
            if (!(Test-Path "$temp\revision.txt")) { throw 'Incomplete package. Check the ZIP.' }
            Rename-Item -LiteralPath $temp -NewName 'release'
        }
    }
    $revision=(Get-Content "$stage\revision.txt" -Raw).Trim()
    $asset=[regex]::Match((Get-Content "$stage\site\index.html" -Raw),'/ui-preview/assets/index-[A-Za-z0-9_-]+\.js').Value
    if (!$asset) { throw 'Missing H5 asset.' }
    $local='http://127.0.0.1:18081'
    if (!$VerifyOnly -and !$CheckOnly) {
        Write-Status "H5_START $revision"
        $ready=$false
        try { Test-Entry $local; $ready=$true } catch {}
        if (!$ready) { & "$stage\deploy-h5-revision.ps1" -Cloud $Cloud -Revision $revision }
        Write-Status "H5_READY $asset"
        Write-Status 'FFMPEG_START'
        $repair=Join-Path $PSScriptRoot 'repair-cloud-media-and-funnel.ps1'
        if (Test-Path -LiteralPath $repair) { & $repair -Cloud $Cloud -Bundle $stage }
        else { & "$stage\repair-cloud-media-and-funnel.ps1" -Cloud $Cloud }
        Write-Status 'FFMPEG_CONFIGURED'
    }
    Test-Entry $local
    Write-Status "LOCAL_OK $asset API=OK"
    try {
        Test-LocalReads 'JAVA' 18080
        Test-LocalReads 'CADDY' 18081
    } catch { Write-Status 'READ_COMPARISON_PENDING' }
    try {
        Test-Entry 'https://iz6zu9k0toofjez.tail68f89b.ts.net'
        Write-Status "PUBLIC_OK $asset API=OK"
    } catch { Write-Status 'PUBLIC_PENDING (check from a separate network, no redeploy)' }
    if ($VerifyOnly) {
        $cred=Get-Credential -Message 'Moments admin account for localhost verification'
        if (!$cred) { throw 'Admin stats verification cancelled.' }
        $api='http://127.0.0.1:18080/api/v1'
        $body=@{account=$cred.UserName; password=$cred.GetNetworkCredential().Password} | ConvertTo-Json -Compress
        $auth=Invoke-RestMethod "$api/auth/login" -Method Post -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 15
        $stats=Invoke-RestMethod "$api/admin/media/stats" -Headers @{Authorization="Bearer $($auth.data.accessToken)"} -TimeoutSec 15
        if ($stats.code -ne 'OK' -or $stats.data.ffmpegAvailable -ne $true) { throw 'FFmpeg not confirmed by admin stats.' }
        Write-Status 'ADMIN_STATS_OK ffmpegAvailable=true'
    }
} catch {
    Write-Status "FAILED at $($_.InvocationInfo.ScriptName) line $($_.InvocationInfo.ScriptLineNumber)"
    Write-Host $_.Exception.Message
    exit 1
} finally {
    $mutex.ReleaseMutex()
    $mutex.Dispose()
    Stop-Transcript -ErrorAction SilentlyContinue | Out-Null
}
