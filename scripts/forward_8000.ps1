$adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $adb)) {
    Write-Error "adb.exe not found at $adb"
    exit 1
}

& $adb reverse tcp:8000 tcp:8000
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

Write-Host "Port 127.0.0.1:8000 forwarded to phone:"
& $adb reverse --list
