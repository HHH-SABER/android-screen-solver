param(
    [int]$Count = 3,
    [int]$Secs = 49,
    [int]$From = 1,
    [string]$Tag = "ld_pilot"
)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = "Continue"

$ADB = "E:\leidian\LDPlayer14\adb.exe"
$DEV = "127.0.0.1:5555"
$DIR = "D:\识屏答题软件\模拟考试"
$URL = "http://127.0.0.1:8899/exam.html?from=$From&count=$Count&secs=$Secs"
$RESULT = Join-Path $DIR "result_$Tag.jsonl"
$MARKS_PATH = Join-Path $DIR "marks.log"
$QS_PATH = Join-Path $DIR "questions.json"

# 雷电 1080x1920：浏览器封面「点击开始」按钮、Hanako 悬浮球中心
$START_BTN_X = 540
$START_BTN_Y = 1148
$BALL_X = 90
$BALL_Y = 418
$BROWSER = "com.android.browser"

function Log([string]$m) { Write-Output ((Get-Date).ToString("HH:mm:ss.fff") + " " + $m) }

function Get-StartCount {
    $o = & $ADB -s $DEV logcat -d -s "HanakoAutoProcessing:I" 2>&1
    return @($o | Where-Object { $_ -match "processFullScreen start" }).Count
}

function Get-LetterList {
    $o = & $ADB -s $DEV logcat -d -s "HanakoAutomationTrace:I" 2>&1
    return @($o | Where-Object { $_ -cmatch "apply SHOW_BUBBLE_LETTERS letters=([A-Z]+)" })
}

function LogTsToEpoch([string]$line) {
    if ($line -match "^(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d\d\d)") {
        $dt = [datetime]::new((Get-Date).Year, [int]$matches[1], [int]$matches[2], [int]$matches[3], [int]$matches[4], [int]$matches[5], [int]$matches[6])
        return ([DateTimeOffset]$dt).ToUnixTimeMilliseconds()
    }
    return $null
}

if (Test-Path -LiteralPath $RESULT) { Remove-Item -LiteralPath $RESULT -Force }
if (Test-Path -LiteralPath $MARKS_PATH) { Remove-Item -LiteralPath $MARKS_PATH -Force }

$proj = & $ADB -s $DEV shell dumpsys media_projection 2>&1 | Select-String -Pattern "fun.kirari.hanako"
if (-not $proj) { Log "ABORT: 录屏会话不在"; exit 2 }

& $ADB -s $DEV shell am force-stop $BROWSER | Out-Null
Start-Sleep -Milliseconds 900
& $ADB -s $DEV shell "am start -a android.intent.action.VIEW -d '$URL' -p $BROWSER" | Out-Null
Start-Sleep -Seconds 6
& $ADB -s $DEV shell input tap $START_BTN_X $START_BTN_Y | Out-Null
Start-Sleep -Seconds 3
& $ADB -s $DEV logcat -c | Out-Null

$qs = Get-Content $QS_PATH -Raw -Encoding UTF8 | ConvertFrom-Json
Log "start count=$Count secs=$Secs from=$From"

$total = 0; $correct = 0; $lastProcessed = -1
$deadline = (Get-Date).AddMinutes(($Count * $Secs) / 60 + 10)

while ($total -lt $Count -and (Get-Date) -lt $deadline) {
    $lines = Get-Content -LiteralPath $MARKS_PATH -Encoding UTF8 -ErrorAction SilentlyContinue | Where-Object { $_.Trim() }
    $objs = @(foreach ($ln in $lines) { try { $ln | ConvertFrom-Json } catch { } })
    $shows = @($objs | Where-Object { $_.ev -eq "show" })
    if ($shows.Count -eq 0) { Start-Sleep -Milliseconds 700; continue }
    $cur = $shows[-1]
    $q = [int]$cur.q
    if ($q -le $lastProcessed) { Start-Sleep -Milliseconds 500; continue }
    $tShow = [int64]$cur.recv
    $age = [DateTimeOffset]::Now.ToUnixTimeMilliseconds() - $tShow
    if ($age -lt 1200) { Start-Sleep -Milliseconds 500; continue }

    $prevStarts = Get-StartCount
    $started = $false
    $tStart = $null
    for ($k = 0; $k -lt 3 -and -not $started; $k++) {
        & $ADB -s $DEV shell input tap $BALL_X $BALL_Y | Out-Null
        Start-Sleep -Milliseconds 1300
        $nowStarts = Get-StartCount
        if ($nowStarts -gt $prevStarts) {
            $started = $true
            $sl = @(& $ADB -s $DEV logcat -d -s "HanakoAutoProcessing:I" 2>&1 | Where-Object { $_ -match "processFullScreen start" })
            $tStart = LogTsToEpoch ([string]$sl[-1])
        } else {
            Start-Sleep -Milliseconds 400
        }
    }

    $letters = ""
    $tEnd = $null
    $hits = @(Get-LetterList)
    $prevLetters = $hits.Count
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt 40) {
        $hits = @(Get-LetterList)
        if ($hits.Count -gt $prevLetters) {
            $line = [string]$hits[-1]
            if ($line -match "letters=([A-Z]+)") { $letters = $matches[1] }
            $tEnd = LogTsToEpoch $line
            break
        }
        Start-Sleep -Milliseconds 600
    }
    $sw.Stop()

    $key = ""
    $one = $qs | Where-Object { [int]$_.no -eq $q } | Select-Object -First 1
    if ($one) { $key = [string]$one.answer }

    $latShow = $null; $latProc = $null
    if ($null -ne $tEnd) { $latShow = $tEnd - $tShow }
    if (($null -ne $tEnd) -and ($null -ne $tStart)) { $latProc = $tEnd - $tStart }

    $ok = ($letters -ne "" -and $key -ne "" -and $letters.Contains($key))
    $total++
    if ($ok) { $correct++ }
    $lastProcessed = $q

    $rec = [ordered]@{
        i = $total; q = $q; key = $key; letters = $letters; ok = $ok
        t_show = $tShow; t_start = $tStart; t_end = $tEnd
        lat_show_ms = $latShow; lat_proc_ms = $latProc; started = $started
    }
    ($rec | ConvertTo-Json -Compress) | Add-Content -LiteralPath $RESULT -Encoding UTF8

    $ls = if ($null -ne $latShow) { [math]::Round(($latShow / 1000.0), 1) } else { "NA" }
    $lp = if ($null -ne $latProc) { [math]::Round(($latProc / 1000.0), 1) } else { "NA" }
    Log ("Q{0} key={1} got={2} ok={3} lat_show={4}s lat_proc={5}s" -f $q, $key, $letters, $ok, $ls, $lp)
}

$acc = if ($total -gt 0) { [math]::Round(100.0 * $correct / $total, 1) } else { 0 }
Log ("DONE total={0} correct={1} acc={2}%" -f $total, $correct, $acc)
