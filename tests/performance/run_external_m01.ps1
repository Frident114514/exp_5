param(
    [Parameter(Mandatory)][string]$BaseUrl,
    [Parameter(Mandatory)][string]$UsersFile,
    [int[]]$BurstSizes=@(500,1000,2000,5000,10000),
    [int]$WarmupRate=500,
    [int]$WarmupSeconds=20,
    [string]$EvidenceDir=(Join-Path $PSScriptRoot ('../evidence/M01/external-'+(Get-Date -Format 'yyyy-MM-dd-HHmmss')))
)
$ErrorActionPreference='Stop'
New-Item -ItemType Directory -Force $EvidenceDir | Out-Null
$users=Get-Content -LiteralPath $UsersFile -Raw | ConvertFrom-Json
if($users.Count -lt ($BurstSizes | Measure-Object -Maximum).Maximum){throw 'Not enough test users'}
$probe=Invoke-RestMethod ($BaseUrl.TrimEnd('/')+'/users/me') -Headers @{Authorization="Bearer $($users[0].accessToken)"} -TimeoutSec 10
if($probe.code -ne 'OK' -or $probe.data.account -ne $users[0].account){throw 'Unexpected test identity or API'}
Add-Type -Path (Join-Path $PSScriptRoot 'M01Load.cs')
[Threading.ThreadPool]::SetMinThreads(128,128) | Out-Null
$results=[Collections.Generic.List[object]]::new()
function Measure-Stage($Name,$Rate,$Seconds,$Burst,$Preconnected){
    Write-Host "START $Name"
    $job=[M01Load.Runner]::Run($UsersFile,$BaseUrl.TrimEnd('/'),'me',$Rate,$Seconds,$Burst,$Preconnected,$Name,(Join-Path $EvidenceDir "$Name-client-traces.json"),$false)
    $raw=$job.GetAwaiter().GetResult()
    $raw | Set-Content -LiteralPath (Join-Path $EvidenceDir "$Name.json") -Encoding utf8
    $result=$raw | ConvertFrom-Json
    $results.Add($result)
    $result | Select-Object trial,scheduled,success,rejected503,transportErrors,invalid200,successP95Ms,releaseToCompletionP95Ms,clientWrittenResponseIntervalPeak,writeCompletedSpreadMs,pass | Format-List | Out-Host
    return [bool]$result.pass
}
try {
    if(!(Measure-Stage 'warmup' $WarmupRate $WarmupSeconds 0 $false)){throw 'Warmup failed'}
    foreach($size in $BurstSizes){
        if(!(Measure-Stage "preconnected-$size" 0 30 $size $true)){Write-Host "STOP escalating at $size";break}
        Start-Sleep -Seconds 10
    }
    Measure-Stage 'recovery-100rps' 100 10 0 $false | Out-Null
} finally {
    $results | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath (Join-Path $EvidenceDir 'summary.json') -Encoding utf8
    Write-Host "Evidence: $EvidenceDir"
}
