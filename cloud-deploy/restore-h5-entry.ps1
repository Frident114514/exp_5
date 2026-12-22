param(
    [string]$CloudRoot = 'C:\MomentsCloud',
    [int]$Port = 18081
)
$ErrorActionPreference = 'Stop'

$config = Join-Path $CloudRoot 'Caddyfile'
$caddy = Get-ChildItem (Join-Path $CloudRoot 'tools\caddy') -Filter caddy.exe -File -Recurse |
    Select-Object -First 1
if (!$caddy) { throw 'Caddy executable not found.' }

$base = "http://127.0.0.1:$Port"
function Check-Services {
    $preview = Invoke-WebRequest -UseBasicParsing -Uri "$base/ui-preview/" -TimeoutSec 12
    if ($preview.Content -notmatch 'src="(/ui-preview/assets/[^"]+\.js)"') {
        throw 'H5 preview JavaScript entry not found.'
    }
    $js = Invoke-WebRequest -UseBasicParsing -Uri ($base + $Matches[1]) -TimeoutSec 12
    if ($js.Headers['Content-Type'] -notmatch 'javascript') { throw 'Invalid H5 JavaScript response.' }
    $admin = Invoke-WebRequest -UseBasicParsing -Uri "$base/admin/" -TimeoutSec 12
    if ($admin.Content -notmatch 'src="/admin/assets/[^"]+\.js"') { throw 'Admin entry not found.' }
    $api = Invoke-RestMethod -Uri "$base/api/v1/posts?page=1&pageSize=1" -TimeoutSec 12
    if ($api.code -ne 'OK') { throw 'Shared API did not return OK.' }
}

function Invoke-Caddy([string]$Verb, [string]$File) {
    $ErrorActionPreference = 'Continue'
    & $caddy.FullName $Verb --config $File --adapter caddyfile 2>&1 | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "Caddy $Verb failed with exit code $LASTEXITCODE." }
}

Check-Services
$original = Get-Content -LiteralPath $config -Raw
$site = [regex]::new("(?m)^http://:${Port}[ \t]*\{[ \t]*\r?\n")
if ($site.Matches($original).Count -ne 1) { throw 'Expected one Funnel site in the Caddyfile.' }
$redirect = '    redir / /ui-preview/ 302'
if ($original -notmatch '(?m)^[ \t]*redir[ \t]+/[ \t]+/ui-preview/[ \t]+302[ \t]*\r?$') {
    $next = $site.Replace($original, { param($match) $match.Value + $redirect + [Environment]::NewLine }, 1)
    $candidate = "$config.h5-entry"
    $backup = "$config.before-h5-entry-$(Get-Date -Format yyyyMMdd-HHmmssfff)"
    [IO.File]::WriteAllText($candidate, $next, [Text.UTF8Encoding]::new($false))
    Invoke-Caddy validate $candidate
    Copy-Item -LiteralPath $config -Destination $backup
    Invoke-Caddy reload $candidate
}
try {
    $root = Invoke-WebRequest -UseBasicParsing -Uri "$base/" -TimeoutSec 12
    if ($root.Content -notmatch 'src="/ui-preview/assets/[^"]+\.js"') {
        throw 'Root URL did not reach the H5 preview.'
    }
    Check-Services
    if ($candidate) { Copy-Item -LiteralPath $candidate -Destination $config -Force }
} catch {
    if ($backup) { Invoke-Caddy reload $backup }
    throw
}
Write-Host 'H5_ENTRY_OK'
