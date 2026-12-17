# Compiles the Universal MT5 Expert Advisor with MetaEditor on a Windows runner.
# MetaEditor sometimes exits silently on first launch while the terminal finalizes
# installation, so the compile is retried and the exit code is surfaced.
$ErrorActionPreference = "Continue"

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

$src = Join-Path $env:GITHUB_WORKSPACE "ea\UniversalMT5EA.mq5"
$inc = Join-Path $env:GITHUB_WORKSPACE "ea"
$log = Join-Path $env:GITHUB_WORKSPACE "ea\compile.log"
$ex5 = Join-Path $env:GITHUB_WORKSPACE "ea\UniversalMT5EA.ex5"

for ($try = 1; $try -le 3; $try++) {
    if (Test-Path $log) { Remove-Item $log -Force }
    $proc = Start-Process -FilePath $editor.FullName `
        -ArgumentList "/compile:`"$src`"", "/inc:`"$inc`"", "/log:`"$log`"" `
        -Wait -PassThru
    Write-Host "metaeditor exit code: $($proc.ExitCode) (attempt $try of 3)"
    if (Test-Path $ex5) { break }
    Start-Sleep -Seconds 5
}

if (Test-Path $log) {
    Write-Host "---- metaeditor log ----"
    Get-Content $log
} else {
    Write-Host "no compile.log was produced"
}

if (-not (Test-Path $ex5)) { Write-Error "EA compilation failed (no UniversalMT5EA.ex5)"; exit 1 }
Write-Host "EA compiled successfully: $ex5"
exit 0
