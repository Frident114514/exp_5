param([string]$Cloud='C:\MomentsCloud',[switch]$Apply,[switch]$PreviewOnly)
$ErrorActionPreference='Stop'
if($Apply -and $PreviewOnly){throw 'Choose either -Apply or -PreviewOnly.'}
if(!(Test-Path -LiteralPath "$Cloud\Caddyfile")){throw 'Run this on the Moments cloud server.'}
$settings=Get-Content -LiteralPath "$Cloud\private\secrets.json" -Raw -Encoding UTF8|ConvertFrom-Json
$db=[regex]::Match([string]$settings.MOMENTS_DB_URL,'^jdbc:mysql://(127\.0\.0\.1|localhost):([0-9]+)/([A-Za-z0-9_]+)(?:\?.*)?$')
if(!$db.Success -or !$settings.MOMENTS_DB_USER -or !$settings.MOMENTS_DB_PASSWORD){throw 'Unexpected database settings.'}
$mysql=Get-ChildItem -LiteralPath "$Cloud\tools" -Filter mysql.exe -File -Recurse | Where-Object {Test-Path -LiteralPath (Join-Path $_.DirectoryName 'mysqldump.exe')} | Select-Object -First 1
if(!$mysql){throw 'mysql.exe not found under C:\MomentsCloud\tools.'}
$mysqlArgs=@('--protocol=TCP',"--host=$($db.Groups[1].Value)","--port=$($db.Groups[2].Value)","--user=$($settings.MOMENTS_DB_USER)",'--connect-timeout=8','--batch','--skip-column-names')
$env:MYSQL_PWD=[string]$settings.MOMENTS_DB_PASSWORD
function Invoke-MomentsSql([string]$Sql){
    $output=& $mysql.FullName @mysqlArgs "--execute=$Sql" $db.Groups[3].Value
    if($LASTEXITCODE -ne 0){throw 'Database query failed.'}
    return $output
}
try{
    $criteria="(u.nickname REGEXP '^M03压测u[0-9]+$' OR u.account REGEXP '^m03c[0-9]+u[12]$' OR u.account REGEXP '^load_[0-9]+$' OR u.account REGEXP '^m07w5_.*$')"
    $rows=Invoke-MomentsSql "SELECT p.id,u.account,u.nickname,DATE_FORMAT(p.created_at,'%Y-%m-%d %H:%i:%s') FROM posts p JOIN users u ON u.id=p.author_id WHERE p.status='ACTIVE' AND $criteria ORDER BY p.id"
    $posts=@()
    foreach($line in $rows){if($line){$v=$line -split [char]9,4;if($v.Count -eq 4){$posts += [pscustomobject]@{id=[long]$v[0];account=$v[1];nickname=$v[2];created=$v[3]}}}}
    Write-Host 'Pressure test posts to hide'
    if($posts.Count){$posts|Format-Table -AutoSize|Out-Host}else{Write-Host 'None'}
    Write-Host "Count: $($posts.Count). Matching dedicated pressure accounts only."

    $now=[DateTime]::UtcNow.AddHours(8)
    $weekStart=$now.Date.AddDays(-(([int]$now.DayOfWeek+6)%7))
    $rng=New-Object Random([int]$now.ToString('yyyyMMdd'))
    $numbers=New-Object 'System.Collections.Generic.List[int]'
    foreach($number in 11..99){$numbers.Add($number)}
    for($i=$numbers.Count-1;$i -gt 0;$i--){$j=$rng.Next($i+1);$tmp=$numbers[$i];$numbers[$i]=$numbers[$j];$numbers[$j]=$tmp}
    $terms=@('宿舍','图书馆','深大','食堂','校园','自习室','失物招领','校园活动','老师','菜品')
    $hotPlan=@()
    for($i=0;$i -lt $terms.Count;$i++){$hotPlan += [pscustomobject]@{term=$terms[$i];target=$numbers[$i]}}
    Write-Host 'Hot search targets for the current week. All differ and exceed 10.'
    $hotPlan|Format-Table -AutoSize|Out-Host

    $month=$now.Date.AddDays(1-$now.Day).ToString('yyyy-MM-dd')
    $dishRows=Invoke-MomentsSql "SELECT e.id,e.name,COUNT(r.user_id),AVG(r.score) FROM campus_entities e LEFT JOIN campus_entity_ratings r ON r.entity_id=e.id AND r.month_start='$month' WHERE e.type='DISH' AND e.status='APPROVED' GROUP BY e.id,e.name ORDER BY e.id"
    $ratingPlan=@()
    foreach($line in $dishRows){
        if(!$line){continue}
        $v=$line -split [char]9,4
        if($v.Count -ne 4){throw 'Unexpected dish rating summary.'}
        $count=[int]$v[2]
        if($count -eq 0 -or !$v[3]){continue}
        $average=[decimal]$v[3]
        if($average -eq 3){continue}
        $score=if($average -gt 3){4}else{2}
        $ratingPlan += [pscustomobject]@{id=[long]$v[0];name=$v[1];average=$average;realCount=$count;displayScore=$score;added=10}
    }
    Write-Host "Dish ranking display additions for $month. Exact 3.0 and unrated dishes are skipped."
    if($ratingPlan.Count){$ratingPlan|Format-Table -AutoSize|Out-Host}else{Write-Host 'No rated dishes above or below 3.0.'}

    if(!$Apply){Write-Host 'Preview only. Rerun with -Apply to hide these posts and write the local ranking display configuration.';return}

    $configDir=Join-Path $Cloud 'private'
    New-Item -ItemType Directory -Path $configDir -Force|Out-Null
    $config=Join-Path $configDir 'ranking-demo.properties'
    if(Test-Path -LiteralPath $config){Copy-Item -LiteralPath $config -Destination ($config+'.before-'+(Get-Date -Format 'yyyyMMdd-HHmmssfff'))}
    $lines=New-Object 'System.Collections.Generic.List[string]'
    $lines.Add('week='+$weekStart.ToString('yyyy-MM-dd'))
    $lines.Add('month='+$month)
    foreach($item in $hotPlan){$lines.Add('hot.'+$item.term+'='+$item.target)}
    foreach($item in $ratingPlan){$lines.Add('dish.'+$item.id+'='+$item.displayScore)}
    [IO.File]::WriteAllLines($config,$lines.ToArray(),(New-Object Text.UTF8Encoding($false)))

    $sql="START TRANSACTION; UPDATE posts p JOIN users u ON u.id=p.author_id SET p.status='DELETED',p.updated_at=UTC_TIMESTAMP(6) WHERE p.status='ACTIVE' AND $criteria; SELECT ROW_COUNT(); COMMIT;"
    $result=Invoke-MomentsSql $sql
    $changed=@($result|Where-Object{"$_" -match '^\d+$'}|Select-Object -Last 1)
    if($changed.Count -ne 1 -or [int]$changed[0] -ne $posts.Count){throw "Post count changed. Expected $($posts.Count). Check database state before rerunning."}
    Write-Host "PRESSURE_POSTS_HIDDEN $($changed[0])"
    Write-Host "RANKING_CONFIG_WRITTEN $config"
    Write-Host 'No synthetic user ratings or search records were inserted.'
} finally {Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue}
