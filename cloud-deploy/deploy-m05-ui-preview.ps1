& {
$ErrorActionPreference = 'Stop'
$root = 'C:\MomentsCloud'
$revision = '7e76ca7e62584bfab160470370da890714fe7625'
    $archiveName = "m05-campus-$($revision.Substring(0,7))"
    $archive = "$root\downloads\$archiveName.zip"
    $source = "$root\tools\$archiveName\exp_5-$revision"

    $principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Open Administrator PowerShell and run this script.'
    }

    New-Item -ItemType Directory -Force "$root\downloads","$root\tools","$root\previews","$root\logs" | Out-Null
    if (-not (Test-Path $source)) {
        if (-not (Test-Path $archive)) {
            $partial = "$archive.part"
            Write-Host 'Downloading the reviewed M05 preview branch.'
            $savedPreference = $ErrorActionPreference
            try {
                $ErrorActionPreference = 'Continue'
                & curl.exe -fsSL --connect-timeout 20 --speed-limit 1024 --speed-time 90 --max-time 3600 --continue-at - -o $partial "https://codeload.github.com/Frident114514/exp_5/zip/$revision"
                $downloadExit = $LASTEXITCODE
            } finally { $ErrorActionPreference = $savedPreference }
            if ($downloadExit -ne 0) { throw "Project download failed, curl exit $downloadExit. Partial file retained at $partial" }
            Move-Item -LiteralPath $partial -Destination $archive
        }
        Expand-Archive -LiteralPath $archive -DestinationPath "$root\tools\$archiveName" -Force
    }

    $node = Get-ChildItem "$root\tools\node" -Filter node.exe -File -Recurse | Select-Object -First 1
    if (-not $node) { throw 'Node.js was not found in C:\MomentsCloud\tools\node.' }
    $npm = Join-Path $node.DirectoryName 'npm.cmd'
    if (-not (Test-Path $npm)) { throw "npm.cmd was not found beside $($node.FullName)." }

    $sourceMarker = "$source\src\miniapp\src\components\PostcardLetter.vue"
    if (-not (Test-Path $sourceMarker) -or -not (Select-String -LiteralPath $sourceMarker -Pattern 'shenzhen-letter.jpg' -Quiet)) {
        throw "Downloaded source does not contain the new Pengcheng Letter UI. Remove the cached archive/source and retry."
    }
    $miniapp = "$source\src\miniapp"
    $h5 = "$miniapp\dist\build\h5"
    Write-Host 'Installing locked frontend dependencies.'
    Push-Location $miniapp
    try {
        $env:VITE_API_BASE_URL = '/api/v1'
        $env:VITE_MINIAPP_USE_MOCK = 'false'
        $env:Path = "$($node.DirectoryName);$env:Path"
        $savedPreference = $ErrorActionPreference
        try {
            $ErrorActionPreference = 'Continue'
            & $npm exec --yes --package=pnpm@11.25.0 -- pnpm install --frozen-lockfile
            $installExit = $LASTEXITCODE
        } finally { $ErrorActionPreference = $savedPreference }
        if ($installExit -ne 0) { throw "Dependency installation failed with exit $installExit." }

        Write-Host 'Building the new H5 under /ui-preview/.'
        try {
            $ErrorActionPreference = 'Continue'
            & $npm exec --yes --package=pnpm@11.25.0 -- pnpm exec uni build --base /ui-preview/
            $buildExit = $LASTEXITCODE
        } finally { $ErrorActionPreference = $savedPreference }
        if ($buildExit -ne 0) { throw "H5 build failed with exit $buildExit." }
    } finally { Pop-Location }
    if (-not (Test-Path "$h5\index.html")) { throw "Built H5 index not found at $h5." }


    # Promote the verified build to the root site used by Caddy, keeping a dated backup.
    $mainRoot = "$root\h5"
    $backupRoot = "$root\backups\h5-before-m05-" + (Get-Date -Format 'yyyyMMdd-HHmmss')
    New-Item -ItemType Directory -Force "$root\backups" | Out-Null
    if (Test-Path $mainRoot) { Copy-Item -LiteralPath $mainRoot -Destination $backupRoot -Recurse -Force }
    New-Item -ItemType Directory -Force $mainRoot | Out-Null
    & robocopy.exe $h5 $mainRoot /MIR /NFL /NDL /NJH /NJS /NP | Out-Null
    if ($LASTEXITCODE -gt 7) { throw "Root H5 replacement failed with robocopy exit $LASTEXITCODE." }

    $caddyfile = "$root\Caddyfile"
    $configText = Get-Content -LiteralPath $caddyfile -Raw
    $routeMarker = 'handle_path /ui-preview/*'
    if (-not $configText.Contains($routeMarker)) {
        $tunnelSite = [regex]::Match($configText, '(?m)^[ \t]*http://:18081[ \t]*\{[ \t]*\r?\n')
        if (-not $tunnelSite.Success) { throw 'Could not find the Caddy site used by Funnel on port 18081.' }
        $staticRoot = $h5.Replace('\','/')
        $route = @"
    handle_path /ui-preview/* {
        root * "$staticRoot"
        file_server
    }
    handle /static/campus/* {
        root * "$staticRoot"
        file_server
    }

"@
        $updated = $configText.Insert($tunnelSite.Index + $tunnelSite.Length, $route + [Environment]::NewLine)
        $backup = "$caddyfile.before-m05-preview-" + (Get-Date -Format 'yyyyMMdd-HHmmss')
        Copy-Item -LiteralPath $caddyfile -Destination $backup
    }
    $candidate = "$caddyfile.m05-candidate"
    if ($updated) { Set-Content -LiteralPath $candidate -Value $updated -Encoding Ascii }
    else { Copy-Item -LiteralPath $caddyfile -Destination $candidate -Force }

    $caddy = Get-ChildItem "$root\tools\caddy" -Filter caddy.exe -File -Recurse | Select-Object -First 1
    if (-not $caddy) { throw 'Caddy executable was not found.' }
    Write-Host 'Checking and reloading the Caddy route.'
    $savedPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        & $caddy.FullName adapt --config $candidate --adapter caddyfile 2>&1 | Out-Null
        $adaptExit = $LASTEXITCODE
        if ($adaptExit -eq 0) {
            & $caddy.FullName reload --config $candidate --adapter caddyfile 2>&1 | Out-Host
            $reloadExit = $LASTEXITCODE
        }
    } finally { $ErrorActionPreference = $savedPreference }
    if ($adaptExit -ne 0) { throw "Caddy config validation failed with exit $adaptExit." }
    if ($reloadExit -ne 0) { throw "Caddy reload failed with exit $reloadExit. Previous config remains active." }

    $local = Invoke-WebRequest -UseBasicParsing -TimeoutSec 12 'http://127.0.0.1:18081/ui-preview/'
    if ($local.StatusCode -ne 200 -or $local.RawContentLength -lt 100) {
        throw "Preview route returned HTTP $($local.StatusCode) and $($local.RawContentLength) bytes."
    }
    if ($local.Content -notmatch '/ui-preview/assets/[^"]+\.js') { throw 'Wrong H5 build served.' }
    $mainAsset = $Matches[0]
    $asset = Invoke-WebRequest -UseBasicParsing -TimeoutSec 12 "http://127.0.0.1:18081$mainAsset"
    if ($asset.Headers['Content-Type'] -notmatch 'javascript') { throw 'Preview JS is not served correctly.' }
    $rootPage = Invoke-WebRequest -UseBasicParsing -TimeoutSec 12 'http://127.0.0.1:18081/'
    if ($rootPage.Content -notmatch '/assets/index-[^" ]+\.js') { throw 'Root H5 site did not return an index asset.' }
    $rootAsset = $Matches[0]
    $builtIndex = Get-Content -LiteralPath "$mainRoot\index.html" -Raw
    if ($builtIndex -notmatch [regex]::Escape($rootAsset)) { throw "Root H5 route is not serving the promoted build. Expected $rootAsset." }
    $api = Invoke-RestMethod -TimeoutSec 12 'http://127.0.0.1:18081/api/v1/posts?page=1&pageSize=1'
    if ($api.code -ne 'OK') { throw 'Existing cloud API did not return OK.' }
    Copy-Item -LiteralPath $candidate -Destination $caddyfile -Force
    Write-Host "PREVIEW_OK $($local.StatusCode) $($local.RawContentLength) bytes"
    Write-Host 'Phone preview: https://iz6zu9k0toofjez.tail68f89b.ts.net/ui-preview/'
    Write-Host 'The preview and the current site use the same /api/v1 cloud backend and database.'
}



