# Compiles the Universal MT5 Expert Advisor with MetaEditor on a Windows runner.
# Strategy: copy the sources into the terminal's own MQL5 tree so standard includes
# (<Trade/Trade.mqh>) resolve exactly as they do on a real VPS, then compile there.
# MetaEditor can exit silently on first launch while the terminal finalizes its
# installation, so lookup and compilation are retried and exit codes are surfaced.
$ErrorActionPreference = "Continue"

# 1. Locate MetaEditor (installed by mt5setup.exe in the previous step).
$roots = @("C:\Program Files\MetaTrader 5", "$env:ProgramFiles", "${env:ProgramFiles(x86)}", "$env:LOCALAPPDATA\MetaQuotes")
$editor = $null
for ($i = 0; $i -lt 24; $i++) {
    foreach ($root in $roots) {
        if (Test-Path $root) {
            $editor = Get-ChildItem -Path $root -Filter "metaeditor64.exe" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($editor) { break }
        }
    }
    if ($editor) { break }
    Write-Host "waiting for metaeditor64.exe (attempt $i)"
    Start-Sleep -Seconds 5
}
if (-not $editor) { Write-Error "MetaEditor not found after installation"; exit 1 }
Write-Host "Using MetaEditor: $($editor.FullName)"

# 2. Locate the MQL5 standard-library root (folder containing Include\Trade\Trade.mqh).
$mql5 = $null
$candidates = @(
    (Join-Path $editor.Directory.FullName "MQL5"),
    "C:\Program Files\MetaTrader 5\MQL5",
    "$env:ProgramFiles\MetaTrader 5\MQL5",
    "${env:ProgramFiles(x86)}\MetaTrader 5\MQL5"
)
foreach ($c in $candidates) {
    if (Test-Path (Join-Path $c "Include\Trade\Trade.mqh")) { $mql5 = $c; break }
}
if (-not $mql5) {
    $found = Get-ChildItem -Path @("$env:ProgramFiles", "${env:ProgramFiles(x86)}", "$env:LOCALAPPDATA\MetaQuotes") -Filter "Trade.mqh" -Recurse -ErrorAction SilentlyContinue |
        Where-Object { $_.FullName -like "*\Include\Trade\Trade.mqh" } | Select-Object -First 1
    if ($found) { $mql5 = $found.Directory.Parent.Parent.FullName }
}
if (-not $mql5) { Write-Error "MQL5 standard library (Include\Trade\Trade.mqh) not found"; exit 1 }
Write-Host "MQL5 root: $mql5"

# 3. Copy sources into MQL5\Experts\UniversalMT5 (matches ea/README.md installation).
$dest = Join-Path $mql5 "Experts\UniversalMT5"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
Copy-Item (Join-Path $env:GITHUB_WORKSPACE "ea\*") $dest -Force
$src = Join-Path $dest "UniversalMT5EA.mq5"
$log = Join-Path $env:GITHUB_WORKSPACE "ea\compile.log"
$ex5Dest = Join-Path $dest "UniversalMT5EA.ex5"
$ex5Out = Join-Path $env:GITHUB_WORKSPACE "ea\UniversalMT5EA.ex5"

# 4. Compile with retries. Note: MetaEditor returns 0 even on compile errors,
#    so success is judged by the produced .ex5 and the log contents.
for ($try = 1; $try -le 3; $try++) {
    if (Test-Path $log) { Remove-Item $log -Force }
    $proc = Start-Process -FilePath $editor.FullName `
        -ArgumentList "/compile:`"$src`"", "/log:`"$log`"" `
        -Wait -PassThru
    Write-Host "metaeditor exit code: $($proc.ExitCode) (attempt $try of 3)"
    if (Test-Path $log) { break }
    Start-Sleep -Seconds 5
}

if (Test-Path $log) {
    Write-Host "---- metaeditor log ----"
    Get-Content $log
} else {
    Write-Host "no compile.log was produced"
}

if (Test-Path $ex5Dest) { Copy-Item $ex5Dest $ex5Out -Force }
if (-not (Test-Path $ex5Out)) { Write-Error "EA compilation failed (no UniversalMT5EA.ex5)"; exit 1 }
Write-Host "EA compiled successfully: $ex5Out"
exit 0
