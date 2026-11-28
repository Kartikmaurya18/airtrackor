<#
.SYNOPSIS
  Phase 0 coverage check: polls adsb.fi around Mumbai for 5 minutes and prints what it sees.

.DESCRIPTION
  One request every 10 seconds (30 requests in total), far under adsb.fi's limit of 1 request per second.
  For each poll it prints the time (IST), aircraft count, how many positions are 15 s old or newer, the oldest
  position age and the provider-vs-local clock difference. Results are also saved as CSV in scripts/out/.

  Run it in the morning, evening and late night (HLD "Your next five actions", item 1) and compare.
  adsb.fi data is for personal, non-commercial use only.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File scripts\mumbai-check.ps1
  powershell -ExecutionPolicy Bypass -File scripts\mumbai-check.ps1 -Minutes 2 -IntervalSeconds 15
#>
param(
    [double]$Lat = 19.0896,
    [double]$Lon = 72.8656,
    [ValidateRange(1, 250)][int]$DistNm = 100,
    [ValidateRange(1, 60)][int]$Minutes = 5,
    [ValidateRange(2, 300)][int]$IntervalSeconds = 10
)

$ErrorActionPreference = 'Stop'
$url = "https://opendata.adsb.fi/api/v2/lat/$Lat/lon/$Lon/dist/$DistNm"
$ist = [System.TimeZoneInfo]::FindSystemTimeZoneById('India Standard Time')
$outDir = Join-Path $PSScriptRoot 'out'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$stamp = [System.TimeZoneInfo]::ConvertTimeFromUtc([DateTime]::UtcNow, $ist).ToString('yyyyMMdd-HHmm')
$csvPath = Join-Path $outDir "mumbai-$stamp.csv"

Write-Host "Polling $url every $IntervalSeconds s for $Minutes min. Data: adsb.fi (personal, non-commercial use)."
Write-Host ''
$rows = @()
$polls = [math]::Floor($Minutes * 60 / $IntervalSeconds)

for ($i = 1; $i -le $polls; $i++) {
    $started = Get-Date
    $nowIst = [System.TimeZoneInfo]::ConvertTimeFromUtc([DateTime]::UtcNow, $ist).ToString('HH:mm:ss')
    try {
        $resp = Invoke-RestMethod -Uri $url -TimeoutSec 15 -UserAgent 'aerotrack-prototype'
        $localEpoch = ([DateTimeOffset]::UtcNow).ToUnixTimeMilliseconds() / 1000.0
        # Wrap the whole expression: PowerShell 5.1 unrolls a one-element array returned from if/else.
        $list = @(if ($resp.aircraft) { $resp.aircraft } elseif ($resp.ac) { $resp.ac })
        $withPos = @($list | Where-Object { $_.lat -ne $null -and $_.seen_pos -ne $null })
        $fresh = @($withPos | Where-Object { $_.seen_pos -le 15 }).Count
        $oldest = if ($withPos.Count) { [math]::Round(($withPos | Measure-Object seen_pos -Maximum).Maximum, 1) } else { '' }
        # adsb.fi "now" was seen in seconds; treat very large values as milliseconds.
        $providerNow = [double]$resp.now
        if ($providerNow -gt 1e11) { $providerNow = $providerNow / 1000.0 }
        $skew = if ($providerNow) { [math]::Round($providerNow - $localEpoch, 1) } else { '' }
        $row = [pscustomobject]@{
            time_ist = $nowIst; aircraft = $list.Count; with_position = $withPos.Count
            fresh_le_15s = $fresh; oldest_pos_s = $oldest; clock_skew_s = $skew; error = ''
        }
    } catch {
        $row = [pscustomobject]@{
            time_ist = $nowIst; aircraft = ''; with_position = ''; fresh_le_15s = ''
            oldest_pos_s = ''; clock_skew_s = ''; error = $_.Exception.Message
        }
    }
    $rows += $row
    $line = '{0}  poll {1,2}/{2}  aircraft={3,-3} withPos={4,-3} fresh<=15s={5,-3} oldest={6}s skew={7}s {8}' -f `
        $row.time_ist, $i, $polls, $row.aircraft, $row.with_position, $row.fresh_le_15s, $row.oldest_pos_s, $row.clock_skew_s, $row.error
    Write-Host $line
    $elapsed = ((Get-Date) - $started).TotalSeconds
    if ($i -lt $polls -and $elapsed -lt $IntervalSeconds) { Start-Sleep -Seconds ($IntervalSeconds - $elapsed) }
}

$rows | Export-Csv -Path $csvPath -NoTypeInformation -Encoding UTF8
$ok = @($rows | Where-Object { $_.error -eq '' })
Write-Host ''
if ($ok.Count) {
    $avg = [math]::Round(($ok | Measure-Object aircraft -Average).Average, 1)
    $max = ($ok | Measure-Object aircraft -Maximum).Maximum
    Write-Host "Summary: $($ok.Count)/$($rows.Count) polls succeeded; aircraft per poll avg $avg, max $max."
}
Write-Host "Saved: $csvPath"
