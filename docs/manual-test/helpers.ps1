# 수동 테스트 도우미. 사용: . .\docs\manual-test\helpers.ps1   (맨 앞의 점과 공백까지 입력)
# 로컬에서 띄운 검증용 서버에만 사용한다.

[Console]::OutputEncoding = [Text.Encoding]::UTF8
$OutputEncoding = [Text.Encoding]::UTF8

$global:Base = if ($env:RECON_URL) { $env:RECON_URL.TrimEnd('/') } else { 'http://localhost:8099' }
$global:Work = 'data\manual'
New-Item -ItemType Directory -Force $global:Work | Out-Null

if (-not $env:ADMIN_USERNAME -or -not $env:ADMIN_PASSWORD) {
    Write-Host '먼저 $env:ADMIN_USERNAME, $env:ADMIN_PASSWORD 를 앱 창과 같은 값으로 지정하세요.' -ForegroundColor Red
}
$global:Auth = "$($env:ADMIN_USERNAME):$($env:ADMIN_PASSWORD)"
$global:Utf8 = New-Object Text.UTF8Encoding($false)

# 줄 목록을 UTF-8(BOM 없음, LF) 파일로 쓴다. 저장한 상대 경로를 돌려준다.
function New-TextFile([string]$Name, [string[]]$Lines) {
    $path = Join-Path $global:Work $Name
    $dir = Split-Path $path
    New-Item -ItemType Directory -Force $dir | Out-Null
    $full = Join-Path (Resolve-Path $dir) (Split-Path $path -Leaf)
    [IO.File]::WriteAllText($full, (($Lines -join "`n") + "`n"), $global:Utf8)
    return $path
}

# API 호출. 결과: Code(HTTP 상태), Text(본문), Json(해석한 본문)
function Invoke-Recon {
    param(
        [string]$Method = 'GET',
        [Parameter(Mandatory)][string]$Path,
        $Body,
        [string[]]$Form,
        [switch]$Anonymous,
        [string]$User
    )
    $out = [IO.Path]::GetTempFileName()
    $bodyFile = $null
    $a = @('-s', '-S', '-o', $out, '-w', '%{http_code}', '-X', $Method)
    if (-not $Anonymous) {
        $cred = if ($User) { $User } else { $global:Auth }
        $a += @('-u', $cred)
    }
    if ($null -ne $Body) {
        $bodyFile = [IO.Path]::GetTempFileName()
        [IO.File]::WriteAllText($bodyFile, ($Body | ConvertTo-Json -Depth 5 -Compress), $global:Utf8)
        $a += @('-H', 'Content-Type: application/json', '--data-binary', "@$bodyFile")
    }
    foreach ($f in $Form) { $a += @('-F', $f) }
    $a += "$($global:Base)$Path"
    $code = & curl.exe @a
    $text = [IO.File]::ReadAllText($out, [Text.Encoding]::UTF8)
    Remove-Item $out -Force
    if ($bodyFile) { Remove-Item $bodyFile -Force }
    $json = $null
    if ($text -match '^\s*[\{\[]') { $json = $text | ConvertFrom-Json }
    return [pscustomobject]@{ Code = [int]$code; Text = $text; Json = $json }
}

# CSV 업로드
function Send-Csv([string]$Type, [string]$File, [switch]$Force, [string]$MappingFile) {
    $form = @("type=$Type", "file=@$File")
    if ($Force) { $form += 'force=true' }
    if ($MappingFile) { $form += "mapping=<$MappingFile" }
    Invoke-Recon -Method POST -Path '/api/uploads' -Form $form
}

# 대조 실행. $More 로 strategy, mode, force, periodFrom, periodTo, graceMinutes 를 넘긴다
function New-ReconJob($PaymentBatchId, $OrderBatchId, [hashtable]$More = @{}) {
    $body = @{ paymentBatchId = $PaymentBatchId; orderBatchId = $OrderBatchId }
    foreach ($k in $More.Keys) { $body[$k] = $More[$k] }
    Invoke-Recon -Method POST -Path '/api/jobs' -Body $body
}

# 누락A/누락B/중복/값차이
function Get-Counts($Job) { "$($Job.missingInA)/$($Job.missingInB)/$($Job.duplicate)/$($Job.valueDiff)" }

# 기대값과 비교해 PASS / FAIL 을 찍는다
function Expect([string]$Name, $Actual, $Expected) {
    if ("$Actual" -ceq "$Expected") {
        Write-Host "PASS  $Name = $Actual" -ForegroundColor Green
    } else {
        Write-Host "FAIL  $Name : 기대 $Expected / 실제 $Actual" -ForegroundColor Red
    }
}

Write-Host "helpers 준비 완료: $($global:Base) (계정 $($env:ADMIN_USERNAME))"
