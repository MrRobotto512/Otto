# Copies the full drive recordings from the tablet into cardash\recordings (kept out of git), so the
# health checks can be replayed against them:   gradle testDebugUnitTest   ->  app\build\replay-report.txt
#
# Usage:  .\tools\pull-drives.ps1 <tablet serial as shown by "adb devices">
param([Parameter(Mandatory = $true)][string]$Serial)
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$dest = Join-Path (Split-Path $PSScriptRoot -Parent) "recordings"
New-Item -ItemType Directory -Force $dest | Out-Null
$names = & $adb -s $Serial shell "run-as com.cardash.app ls files/drives" | ForEach-Object { $_.Trim() } | Where-Object { $_ -like "*.csv" -and $_ -notlike "demo-*" }
$new = 0
foreach ($n in $names) {
    $to = Join-Path $dest $n
    if (Test-Path $to) { continue }
    $text = & $adb -s $Serial shell "run-as com.cardash.app cat files/drives/$n"
    [IO.File]::WriteAllLines($to, $text)
    $new++
}
"$new new drive(s) copied, $(@($names).Count) on the tablet, into $dest"
