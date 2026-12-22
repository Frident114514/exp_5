param(
    [string]$Revision = 'b98fbe4',
    [string]$Cloud = 'C:\MomentsCloud'
)

$ErrorActionPreference = 'Stop'
$principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Open Administrator PowerShell on the cloud server.'
}

$node = Get-ChildItem (Join-Path $Cloud 'tools\node') -Filter 'node.exe' -File -Recurse | Select-Object -First 1
$caddy = Get-ChildItem (Join-Path $Cloud 'tools\caddy') -Filter 'caddy.exe' -File -Recurse | Select-Object -First 1
if (-not $node -or -not $caddy) { throw 'Node.js or Caddy was not found under C:\MomentsCloud\tools.' }
$npm = Join-Path $node.DirectoryName 'npm.cmd'
$short = $Revision.Substring(0, [Math]::Min(7, $Revision.Length))
$downloadDir = Join-Path $Cloud 'downloads'
$archive = Join-Path $downloadDir "exp_5-$short.zip"
$stage = Join-Path $Cloud "tools\h5-$short"
New-Item -ItemType Directory -Force $downloadDir, (Join-Path $Cloud 'tools') | Out-Null

if (-not (Test-Path $archive)) {
    $partial = "$archive.part"
    Write-Host "Downloading GitHub main revision $Revision"
    & curl.exe -fsSL --connect-timeout 20 --speed-limit 1024 --speed-time 90 --max-time 1800 --continue-at - -o $partial "https://codeload.github.com/Frident114514/exp_5/zip/$Revision"
    if ($LASTEXITCODE -ne 0) { throw "Source download failed with exit $LASTEXITCODE. Partial file kept at $partial" }
    Move-Item -LiteralPath $partial -Destination $archive -Force
}
if (-not (Test-Path $stage)) { Expand-Archive -LiteralPath $archive -DestinationPath $stage -Force }
$source = Get-ChildItem $stage -Directory | Where-Object { $_.Name -like "exp_5-*" } | Select-Object -First 1
if (-not $source) { throw "Extracted source directory was not found under $stage." }
$miniapp = Join-Path $source.FullName 'src\miniapp'
if (-not (Test-Path (Join-Path $miniapp 'package.json'))) { throw 'Miniapp package.json was not found.' }

$oldPath = $env:Path
try {
    $env:Path = "$($node.DirectoryName);$env:Path"
    $env:VITE_API_BASE_URL = '/api/v1'
    $env:VITE_MINIAPP_USE_MOCK = 'false'
    Push-Location $miniapp
    try {
        & $npm exec --yes --package=pnpm@11.25.0 -- pnpm install --frozen-lockfile
        if ($LASTEXITCODE -ne 0) { throw "Frontend dependency installation failed with exit $LASTEXITCODE." }
        & $npm exec --yes --package=pnpm@11.25.0 -- pnpm exec uni build --base /ui-preview/
        if ($LASTEXITCODE -ne 0) { throw "H5 build failed with exit $LASTEXITCODE." }
    } finally { Pop-Location }
} finally { $env:Path = $oldPath }

$built = Join-Path $miniapp 'dist\build\h5'
if (-not (Test-Path (Join-Path $built 'index.html'))) { throw 'Built H5 index.html was not found.' }
$mainRoot = Join-Path $Cloud 'h5'
$backup = Join-Path $Cloud ('backups\h5-before-' + $short + '-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force (Join-Path $Cloud 'backups'), $mainRoot | Out-Null
if (Test-Path $mainRoot) { Copy-Item -LiteralPath $mainRoot -Destination $backup -Recurse -Force }
& robocopy.exe $built $mainRoot /MIR /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -gt 7) { throw "H5 copy failed with robocopy exit $LASTEXITCODE." }

$caddyPath = Join-Path $Cloud 'Caddyfile'
$config = Get-Content -LiteralPath $caddyPath -Raw -Encoding UTF8
$previewRoot = $built.Replace('\', '/')
$routePattern = '(?m)(^[ \t]*handle_path[ \t]+/ui-preview/\*[ \t]*\{[ \t]*\r?\n[ \t]*root[ \t]+\*[ \t]+)[^\r\n]+'
if ([regex]::Match($config, $routePattern).Success) {
    $config = [regex]::Replace($config, $routePattern, ('$1"' + $previewRoot + '"'), 1)
    $candidate = "$caddyPath.h5-candidate"
    $config | Set-Content -LiteralPath $candidate -Encoding UTF8
    & $caddy.FullName validate --config $candidate --adapter caddyfile | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Caddy validation failed. Candidate retained at $candidate" }
    Move-Item -LiteralPath $candidate -Destination $caddyPath -Force
    & $caddy.FullName reload --config $caddyPath --adapter caddyfile
    if ($LASTEXITCODE -ne 0) { throw 'Caddy reload failed. Restore the Caddyfile backup.' }
}

$localRoot = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:18081/' -TimeoutSec 15
if (-not $localRoot.Content.Contains('index-')) { throw 'Local H5 root did not return an index asset.' }
Write-Host "H5_DEPLOY_OK REVISION=$Revision ROOT=$mainRoot"
Write-Host "H5_BACKUP=$backup"
