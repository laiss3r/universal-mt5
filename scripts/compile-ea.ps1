# Compiles the Universal MT5 Expert Advisor with MetaEditor on a Windows runner.
#
# Strategy:
#   1. Locate MetaEditor (installed by mt5setup.exe).
#   2. Locate the MQL5 root that contains Include\Trade\Trade.mqh (program tree or the
#      %APPDATA% data folder). On fresh installs the standard library may only appear
#      after the terminal runs once, so a short terminal warm-up is attempted first.
#   3. Copy sources into <mql5>\Experts\UniversalMT5 (matches ea/README.md) and compile
#      with /inc pointing at the MQL5 root so <Trade/Trade.mqh> resolves.
#   4. Success is judged by the produced .ex5 (MetaEditor exits 0 even on errors).
$ErrorActionPreference = "Continue"

function Find-TradeMqh {
    $roots = @(
        "$env:APPDATA\MetaQuotes",
        "$env:LOCALAPPDATA\MetaQuotes",
        "C:\Program Files\MetaTrader 5",
        "$env:ProgramFiles\MetaTrader 5",
        "${env:ProgramFiles(x86)}\MetaTrader 5"
    )
    if ($script:editor) { $roots = @($script:editor.Directory.FullName) + $roots }
    foreach ($root in $roots) {
        if (-not (Test-Path $root)) { continue }
        $hit = Get-ChildItem -Path $root -Filter "Trade.mqh" -Recurse -ErrorAction SilentlyContinue |
            Where-Object { $_.FullName -like "*\Include\Trade\Trade.mqh" } | Select-Object -First 1
        if ($hit) { return $hit }
    }
    return $null
}

# 1. Locate MetaEditor.
$editorRoots = @("C:\Program Files\MetaTrader 5", "$env:ProgramFiles", "${env:ProgramFiles(x86)}", "$env:LOCALAPPDATA\MetaQuotes", "$env:APPDATA\MetaQuotes")
$editor = $null
for ($i = 0; $i -lt 24; $i++) {
    foreach ($root in $editorRoots) {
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

# 2. Locate the standard library; warm up the terminal if needed.
$tradeMqh = Find-TradeMqh
if (-not $tradeMqh) {
    $terminals = @()
    if ($editor) { $terminals += Get-ChildItem -Path $editor.Directory.FullName -Filter "terminal64.exe" -ErrorAction SilentlyContinue }
    $terminals += Get-ChildItem -Path @("C:\Program Files\MetaTrader 5", "$env:ProgramFiles", "${env:ProgramFiles(x86)}") -Filter "terminal64.exe" -Recurse -ErrorAction SilentlyContinue
    $terminal = $terminals | Select-Object -First 1
    if ($terminal) {
        Write-Host "Standard library missing; warming up terminal: $($terminal.FullName)"
        $p = Start-Process -FilePath $terminal.FullName -PassThru
        Start-Sleep -Seconds 60
        try { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } catch { }
        Stop-Process -Name "terminal64" -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 5
        $tradeMqh = Find-TradeMqh
    }
}
if (-not $tradeMqh) {
    Write-Host "---- diagnostics ----"
    foreach ($root in @("C:\Program Files\MetaTrader 5", "$env:APPDATA\MetaQuotes", "$env:LOCALAPPDATA\MetaQuotes")) {
        if (Test-Path $root) { Write-Host "listing $root"; Get-ChildItem $root | Select-Object -First 20 Name | Format-Table | Out-String | Write-Host }
    }
    Write-Error "MQL5 standard library (Include\Trade\Trade.mqh) not found"
    exit 1
}
$mql5 = $tradeMqh.Directory.Parent.Parent.FullName
Write-Host "MQL5 root: $mql5"

# 3. Copy sources into the tree and compile.
$dest = Join-Path $mql5 "Experts\UniversalMT5"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
Copy-Item (Join-Path $env:GITHUB_WORKSPACE "ea\*") $dest -Force
$src = Join-Path $dest "UniversalMT5EA.mq5"
$log = Join-Path $env:GITHUB_WORKSPACE "ea\compile.log"
$ex5Dest = Join-Path $dest "UniversalMT5EA.ex5"
$ex5Out = Join-Path $env:GITHUB_WORKSPACE "ea\UniversalMT5EA.ex5"

for ($try = 1; $try -le 3; $try++) {
    if (Test-Path $log) { Remove-Item $log -Force }
    $proc = Start-Process -FilePath $editor.FullName `
        -ArgumentList "/compile:`"$src`"", "/inc:`"$mql5`"", "/log:`"$log`"" `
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
