param([string]$Revision='', [string]$Cloud = 'C:\MomentsCloud', [int]$Port = 18081)
$ErrorActionPreference = 'Stop'
$source = Join-Path $PSScriptRoot 'site'
$built = (Get-Content "$PSScriptRoot\revision.txt" -Raw).Trim()
if ($built -notmatch '^[a-f0-9]{7,40}$' -or ($Revision -and !$built.StartsWith($Revision))) { throw 'Unexpected prebuilt revision.' }
$Revision = $built.Substring(0,7)
$config = Join-Path $Cloud 'Caddyfile'
$release = Join-Path $Cloud ("h5-$Revision-" + (Get-Date -Format 'yyyyMMdd-HHmmssfff'))
$candidate = "$release.candidate"
$backup = "$release.Caddyfile.backup"
$caddy = Get-ChildItem (Join-Path $Cloud 'tools\caddy') -Filter caddy.exe -File -Recurse | Select-Object -First 1
if (!$caddy) { throw 'Caddy executable not found.' }

$original = Get-Content -LiteralPath $config -Raw
$route = [regex]::new('(?m)(^[ \t]*handle_path[ \t]+/ui-preview/\*[ \t]*\{[ \t]*\r?\n[ \t]*root[ \t]+\*[ \t]+)[^\r\n]+')
if ($route.Matches($original).Count -ne 1) { throw 'Expected one /ui-preview route with a static root on its next line.' }
$asset = [regex]::Match((Get-Content "$source\index.html" -Raw), '/ui-preview/assets/index-[A-Za-z0-9_-]+\.js').Value
if (!$asset -or !(Test-Path -LiteralPath (Join-Path $source $asset.Substring(12)))) { throw 'Missing prebuilt JS asset.' }
# Rewriting only index.html leaves Vite's lazy imports pointing at /assets/.
$entry = Get-Content -LiteralPath (Join-Path $source $asset.Substring(12)) -Raw -Encoding UTF8
if (!$entry.Contains('BASE_URL:"/ui-preview/"') -or !$entry.Contains('return"/ui-preview/"+')) {
    throw 'Wrong H5 lazy asset base. Run pnpm run build:h5:cloud.'
}
$lazyCss = [regex]::Match($entry, 'assets/CampusCover-[A-Za-z0-9_-]+\.css').Value
if (!$lazyCss -or !(Test-Path -LiteralPath (Join-Path $source $lazyCss))) { throw 'Missing CampusCover stylesheet.' }
Copy-Item -LiteralPath $source -Destination $release -Recurse
$webRoot = $release.Replace('\','/')
$next = $route.Replace($original, { param($m) $m.Groups[1].Value + '"' + $webRoot + '"' }, 1)
# Tomcat closes idle HTTP connections after 15 s. Scope changes to the Java upstream only.
$proxy = [regex]::new('(?m)(^[ \t]*reverse_proxy[ \t]+127\.0\.0\.1:18080[ \t]*\{[ \t]*\r?\n[ \t]*transport[ \t]+http[ \t]*\{[ \t]*\r?\n)([^{}]*)(^[ \t]*\})')
$next = $proxy.Replace($next, {
    param($m)
    if ($m.Groups[2].Value -match '(?m)^[ \t]*keepalive[ \t]+(off|[1-9]s)\s*$') { return $m.Value }
    $body = $m.Groups[2].Value -replace '(?m)^[ \t]*keepalive[ \t]+\S+[ \t]*\r?\n',''
    $m.Groups[1].Value + $body + "                keepalive 10s" + [Environment]::NewLine + $m.Groups[3].Value
})
Write-Host "JAVA_PROXY_BLOCKS=$($proxy.Matches($original).Count)"
[IO.File]::WriteAllText($candidate, $next)

function Invoke-Caddy([string]$Verb, [string]$File) {
    $log = "$candidate.$Verb.log"
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = $caddy.FullName
    $info.Arguments = '{0} --config "{1}" --adapter caddyfile' -f $Verb,$File
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardError = $true
    $process = [Diagnostics.Process]::Start($info)
    try {
        Write-Host "CADDY_$Verb PID=$($process.Id) LOG=$log"
        $read = $process.StandardError.ReadToEndAsync()
        if (!$process.WaitForExit(20000)) {
            $process.Kill()
            $process.WaitForExit()
            [IO.File]::WriteAllText($log, $read.GetAwaiter().GetResult())
            throw "Caddy $Verb timed out. See $log"
        }
        [IO.File]::WriteAllText($log, $read.GetAwaiter().GetResult())
        if ($process.ExitCode -ne 0) {
            Get-Content -LiteralPath $log -Tail 20 | Out-Host
            throw "Caddy $Verb failed with exit code $($process.ExitCode). See $log"
        }
    } finally { $process.Dispose() }
}

Invoke-Caddy validate $candidate
Copy-Item -LiteralPath $config -Destination $backup
try {
    Invoke-Caddy reload $candidate
    $base = "http://127.0.0.1:$Port"
    foreach ($path in '/', '/ui-preview/') {
        $page = Invoke-WebRequest -UseBasicParsing -Uri ($base + $path) -TimeoutSec 15
        if (!$page.Content.Contains($asset)) { throw "Wrong H5 build at $path." }
    }
    $js = Invoke-WebRequest -UseBasicParsing -Uri ($base + $asset) -TimeoutSec 15
    if ($js.Headers['Content-Type'] -notmatch 'javascript') { throw 'H5 JavaScript was not served.' }
    $css = Invoke-WebRequest -UseBasicParsing -Uri "$base/ui-preview/$lazyCss" -TimeoutSec 15
    if ($css.Headers['Content-Type'] -notmatch 'text/css') { throw 'H5 lazy stylesheet was not served.' }
    $admin = Invoke-WebRequest -UseBasicParsing -Uri "$base/admin/" -TimeoutSec 15
    if ($admin.StatusCode -ne 200) { throw 'Admin entry check failed.' }
    $api = Invoke-RestMethod -Uri "$base/api/v1/posts?page=1&pageSize=1" -TimeoutSec 15
    if ($api.code -ne 'OK') { throw 'Shared API check failed.' }
    Copy-Item -LiteralPath $candidate -Destination $config -Force
} catch {
    Copy-Item -LiteralPath $backup -Destination $config -Force
    Invoke-Caddy reload $backup
    throw
}
Write-Host "H5_DEPLOY_OK $Revision $asset"
