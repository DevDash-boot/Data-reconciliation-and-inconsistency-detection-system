# PortOne 결제 조회와 Slack webhook 을 흉내 내는 로컬 모의 서버. 별도 창에서 실행하고 Ctrl+C 로 끈다.
#   powershell -ExecutionPolicy Bypass -File docs\manual-test\mock-server.ps1
# 날짜마다 결제 2건을 돌려준다: D<yyyyMMdd>-1 (100원), D<yyyyMMdd>-2 (200원)

param([int]$Port = 9999)

[Console]::OutputEncoding = [Text.Encoding]::UTF8
$listener = New-Object System.Net.HttpListener
$listener.Prefixes.Add("http://localhost:$Port/")
$listener.Start()
Write-Host "모의 서버 시작: http://localhost:$Port  (GET /payments, POST /slack)"

function Reply($ctx, [int]$code, [string]$text) {
    $bytes = [Text.Encoding]::UTF8.GetBytes($text)
    $ctx.Response.StatusCode = $code
    $ctx.Response.ContentType = 'application/json; charset=utf-8'
    $ctx.Response.ContentLength64 = $bytes.Length
    $ctx.Response.OutputStream.Write($bytes, 0, $bytes.Length)
    $ctx.Response.Close()
}

try {
    while ($listener.IsListening) {
        # GetContext 를 바로 부르면 Ctrl+C 가 먹지 않아 비동기로 기다린다
        $task = $listener.GetContextAsync()
        while (-not $task.AsyncWaitHandle.WaitOne(300)) { }
        $ctx = $task.GetAwaiter().GetResult()
        $req = $ctx.Request
        $path = $req.Url.AbsolutePath

        if ($req.HttpMethod -eq 'POST' -and $path -eq '/slack') {
            $reader = New-Object IO.StreamReader($req.InputStream, [Text.Encoding]::UTF8)
            Write-Host "[slack] $($reader.ReadToEnd())" -ForegroundColor Yellow
            Reply $ctx 200 'ok'
        }
        elseif ($req.HttpMethod -eq 'GET' -and $path -eq '/payments') {
            $query = $req.QueryString['requestBody'] | ConvertFrom-Json
            $from = ([DateTimeOffset]::Parse($query.filter.from)).Date
            $until = ([DateTimeOffset]::Parse($query.filter.until)).Date
            $items = @()
            for ($d = $from; $d -le $until; $d = $d.AddDays(1)) {
                foreach ($n in 1, 2) {
                    $id = 'D{0:yyyyMMdd}-{1}' -f $d, $n
                    $items += @{
                        id = $id; transactionId = "tx-$id"; status = 'PAID'
                        paidAt = ('{0:yyyy-MM-dd}T10:00:00+09:00' -f $d)
                        amount = @{ total = (100 * $n); cancelled = 0 }
                    }
                }
            }
            $page = if ($query.page.number -gt 0) { @() } else { $items }
            $auth = if ($req.Headers['Authorization']) { '있음' } else { '없음' }
            Write-Host "[portone] $($query.filter.from) ~ $($query.filter.until) : $(@($page).Count)건 (Authorization $auth)"
            Reply $ctx 200 (@{ items = @($page); page = @{ totalCount = $items.Count } } | ConvertTo-Json -Depth 5 -Compress)
        }
        else {
            Reply $ctx 404 '{}'
        }
    }
}
finally {
    $listener.Stop()
}
